package io.ksmt.adt.encoding

import io.ksmt.KContext
import io.ksmt.adt.contract.KAdtEncodingLimit
import io.ksmt.adt.ir.KFiniteAdtProblem
import io.ksmt.decl.KDecl
import io.ksmt.expr.KAdtConstructorApp
import io.ksmt.expr.KAdtSelectorApp
import io.ksmt.expr.KAdtTesterApp
import io.ksmt.expr.KAdtUpdateFieldApp
import io.ksmt.expr.KApp
import io.ksmt.expr.KBitVecValue
import io.ksmt.expr.KDistinctExpr
import io.ksmt.expr.KEqExpr
import io.ksmt.expr.KExpr
import io.ksmt.expr.KFunctionApp
import io.ksmt.expr.KIteExpr
import io.ksmt.solver.model.KFuncInterpEntryVarsFree
import io.ksmt.solver.model.KFuncInterpVarsFree
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KBvSort
import io.ksmt.sort.KSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.uncheckedCast

internal class KStructuralAdtStrategy : KAdtEncodingStrategy {
    override fun encode(problem: KFiniteAdtProblem, cancelled: () -> Boolean): KAdtEncodingResult {
        if (!FiniteSortAnalyzer().isFinite(problem.terms.map { it.sort })) return KAdtEncodingResult.NotApplicable
        return StructuralEncoding(problem.ctx, cancelled).encode(problem)
    }
}

internal sealed interface Record {
    class Leaf(val value: KExpr<*>) : Record
    class Sum(
        val sort: KAdtSort,
        val tag: KExpr<KBvSort>,
        val slots: List<List<Record>>
    ) : Record
}

private fun Record.scalar(): KExpr<*> = (this as Record.Leaf).value

/** Accepts non-recursive sorts over Bool, BV and ADT fields. */
private class FiniteSortAnalyzer {
    private val pendingSorts = linkedSetOf<KAdtSort>()

    fun isFinite(roots: List<KSort>): Boolean {
        val budget = EncodingBudget()
        budget.charge(roots.size.toLong())
        val queue = ArrayDeque(roots)
        val parents = hashMapOf<KSort, KAdtSort>()
        while (queue.isNotEmpty()) {
            val sort = queue.removeFirst()
            if (sort is KBoolSort || sort is KBvSort || sort in pendingSorts) continue
            if (sort !is KAdtSort || expandsParameters(sort, parents)) return false
            pendingSorts += sort
            budget.charge(sort.constructors.sumOf { 1L + it.argSorts.size })
            val fields = sort.constructors.flatMap { it.argSorts }
            fields.filterNot(pendingSorts::contains).forEach { parents.putIfAbsent(it, sort) }
            queue.addAll(fields)
        }
        var changed = true
        while (changed) {
            changed = pendingSorts.removeAll { sort ->
                sort.constructors.all { ctor -> ctor.argSorts.none { it in pendingSorts } }
            }
        }
        return pendingSorts.isEmpty()
    }

    // Permit permutations and nested unboxing, but stop D<T> -> D<Box<T>> before expanding its fields.
    private fun expandsParameters(sort: KAdtSort, parents: Map<KSort, KAdtSort>): Boolean {
        if (sort.args.isEmpty()) return false
        val ancestor = generateSequence(parents[sort]) { parents[it] }
            .firstOrNull { it.definition === sort.definition } ?: return false
        val available = mutableSetOf<KSort>()
        val pending = ArrayDeque(ancestor.args)
        while (pending.isNotEmpty()) {
            val argument = pending.removeFirst()
            if (available.add(argument) && argument is KAdtSort) pending.addAll(argument.args)
        }
        return !available.containsAll(sort.args)
    }
}

private class StructuralEncoding(
    private val ctx: KContext,
    private val cancelled: () -> Boolean
) {
    private val budget = EncodingBudget()
    private val constraints = arrayListOf<Formula>()
    private val records = hashMapOf<KExpr<*>, Record>()
    private val calls = linkedMapOf<KDecl<*>, MutableList<KApp<*, *>>>()
    private val observations = arrayListOf<KExpr<*>>()

    fun encode(problem: KFiniteAdtProblem): KAdtEncodingResult {
        for (term in problem.terms) {
            if (cancelled()) return KAdtEncodingResult.NotApplicable
            budget.charge(term.args.size.toLong())
            val result = fresh(term.sort)
            records[term] = result
            define(term, result, term.args.map(records::getValue))
        }
        return KAdtEncodingResult.Encoded(
            constraints,
            problem.roots.associate { root ->
                root.id to records.getValue(root.formula).scalar().uncheckedCast<KExpr<*>, Formula>()
            }
        ) { base ->
            val values: Observations = observations.associateWith { term ->
                base.eval<KSort>(term.uncheckedCast(), isComplete = true)
            }
            interpretations(values)?.let { KAdtModelParts(it) }
        }
    }

    private fun fresh(sort: KSort, depth: Int = 0): Record {
        if (depth > EncodingBudget.MAX_DEPTH) throw KAdtEncodingLimit()
        budget.charge(1L)
        if (sort !is KAdtSort) return Record.Leaf(ctx.mkFreshConst("field", sort).also(observations::add))
        val count = sort.constructors.size
        budget.charge(count.toLong() + sort.constructors.sumOf { it.argSorts.size.toLong() })
        val tag = ctx.mkFreshConst("tag", ctx.mkBvSort(enumTagWidth(count))).also(observations::add)
        enumTagRangeGuard(ctx, tag, count)?.let { constraints += it }
        val slots = sort.constructors.map { ctor ->
            ctor.argSorts.map { field -> fresh(field, depth + 1) }
        }
        return Record.Sum(sort, tag, slots)
    }

    private fun Record.Sum.active(i: Int) = ctx.mkEq(tag, ctx.mkBv(i, tag.sort.sizeBits))

    private fun same(a: List<Record>, b: List<Record>) = ctx.mkAnd(a.indices.map { equal(a[it], b[it]) })

    private fun equal(a: Record, b: Record): Formula {
        if (a is Record.Sum) return equalFields(a, b as Record.Sum)
        return ctx.mkEq<KSort>(a.scalar().uncheckedCast(), b.scalar().uncheckedCast())
    }

    private fun equalFields(a: Record.Sum, b: Record.Sum): Formula {
        budget.charge(a.slots.size.toLong() + a.slots.sumOf { it.size.toLong() })
        val fields = a.slots.indices.filter { a.slots[it].isNotEmpty() }.map {
            ctx.mkImplies(a.active(it), same(a.slots[it], b.slots[it]))
        }
        return ctx.mkAnd(fields + ctx.mkEq(a.tag, b.tag))
    }

    private fun define(term: KApp<*, *>, result: Record, args: List<Record>) {
        when (term) {
            is KAdtConstructorApp -> constraints += construct(result as Record.Sum, term.decl.constructorIndex, args)
            is KAdtTesterApp -> assign(result, (args.single() as Record.Sum).active(term.decl.constructorIndex))
            is KAdtUpdateFieldApp<*> -> update(term, result as Record.Sum, args)
            is KAdtSelectorApp<*> -> {
                val input = args.single() as Record.Sum
                val i = term.decl.constructorIndex
                constraints += ctx.mkImplies(input.active(i), equal(result, input.slots[i][term.decl.fieldIndex]))
                function(term, args, result)
            }
            is KFunctionApp<*> -> function(term, args, result)
            is KEqExpr<*> -> assign(result, equal(args.first(), args.last()))
            is KDistinctExpr<*> -> {
                budget.pairs(args.size)
                assign(result, ctx.mkAnd(args.indices.flatMap { i ->
                    (0 until i).map { j -> ctx.mkNot(equal(args[i], args[j])) }
                }))
            }
            is KIteExpr<*> -> constraints += ctx.mkIte(
                args.first().scalar().uncheckedCast(), equal(result, args[1]), equal(result, args[2])
            )
            else -> assign(result, term.decl.apply(args.map { it.scalar() }))
        }
    }

    private fun assign(result: Record, value: KExpr<*>) {
        constraints += equal(result, Record.Leaf(value))
    }

    private fun construct(result: Record.Sum, index: Int, args: List<Record>): Formula =
        ctx.mkAnd(result.active(index), same(result.slots[index], args))

    private fun update(term: KAdtUpdateFieldApp<*>, result: Record.Sum, args: List<Record>) {
        val source = args.first() as Record.Sum
        val i = term.decl.constructorIndex
        val fields = source.slots[i].toMutableList()
        fields[term.decl.fieldIndex] = args.last()
        constraints += ctx.mkIte(source.active(i), construct(result, i, fields), equal(result, source))
    }

    private fun function(term: KApp<*, *>, args: List<Record>, result: Record) {
        val previous = calls.getOrPut(term.decl) { arrayListOf() }
        budget.charge(previous.size.toLong() * (args.size + 1L))
        for (other in previous) {
            val congruent = same(args, other.args.map(records::getValue))
            constraints += ctx.mkImplies(congruent, equal(result, records.getValue(other)))
        }
        previous.add(term)
    }

    private fun interpretations(values: Observations): List<KFuncInterpVarsFree<KSort>>? = calls.map { (decl, terms) ->
        val table = linkedMapOf<List<KExpr<*>>, KExpr<KSort>>()
        for (term in terms) {
            val args = term.args.map { value(records.getValue(it), values) ?: return null }
            val output = value(records.getValue(term), values) ?: return null
            val previous = table.put(args, output.uncheckedCast())
            if (previous != null && previous != output) return null
        }
        val entries = if (decl.argSorts.isEmpty()) emptyList() else table.map { (args, output) ->
            KFuncInterpEntryVarsFree.create(args, output)
        }
        KFuncInterpVarsFree(decl.uncheckedCast(), entries, table.values.first())
    }

    private fun value(record: Record, values: Observations): KExpr<*>? {
        if (record !is Record.Sum) return values[record.scalar()]
        val tag = (values[record.tag] as? KBitVecValue<*>)?.stringValue?.toIntOrNull(2) ?: return null
        val ctor = record.sort.constructors.getOrNull(tag) ?: return null
        return ctx.mkAdtConstructorApp(ctor, record.slots[tag].map { value(it, values) ?: return null })
    }
}
