package io.ksmt.adt.refutation

import io.ksmt.KContext
import io.ksmt.adt.cegar.KAdtLemma
import io.ksmt.adt.cegar.KAdtLemmaKind
import io.ksmt.adt.transform.KAdtToCoreTransformer
import io.ksmt.decl.KAdtSelectorDecl
import io.ksmt.expr.KExpr
import io.ksmt.solver.KModel
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.uncheckedCast

/** Excludes a shortest cycle through every term of the formulas that contains itself in the candidate model. */
internal class KAdtCycleRefuter(
    private val ctx: KContext,
    private val transformer: KAdtToCoreTransformer,
    private val maxValues: Int
) : KAdtModelRefuter {
    override fun refute(candidate: KAdtCandidate): List<KAdtLemma> {
        val terms = AdtTermCollector.collect(ctx, candidate.formulas)
        return CycleSearch(ctx, transformer, candidate.model, maxValues).lemmas(terms)
    }
}

private class CycleSearch(
    private val ctx: KContext,
    private val transformer: KAdtToCoreTransformer,
    private val model: KModel,
    private val maxValues: Int
) {
    private class Node(val term: KExpr<KAdtSort>) {
        val formulaTerms = arrayListOf<KExpr<KAdtSort>>()
        val fields = arrayListOf<Field>()
    }

    private class Field(val selector: KAdtSelectorDecl<*>, val value: Node)

    private class Cycle(val start: KExpr<KAdtSort>, val path: List<Field>)

    private val nodes = linkedMapOf<Pair<KAdtSort, KExpr<*>>, Node>()
    private val structureLemmas = arrayListOf<KAdtLemma>()

    fun lemmas(terms: Collection<KExpr<KAdtSort>>): List<KAdtLemma> {
        buildGraph(terms)
        var remaining = maxValues
        val cycleLemmas = cycles().sortedBy { it.path.size }
            .takeWhile { cycle -> (remaining > 0).also { remaining -= cycle.path.size } }
            .mapNotNull(::acyclicity)
        return structureLemmas + cycleLemmas
    }

    private fun buildGraph(terms: Collection<KExpr<KAdtSort>>) {
        val pending = ArrayDeque<Node>()
        fun node(term: KExpr<KAdtSort>): Node {
            val value = model.eval(transformer.lower(term), isComplete = true)
            return nodes.getOrPut(term.sort to value) { Node(term).also { pending += it } }
        }
        terms.forEach { node(it).formulaTerms += it }
        var remaining = maxValues
        while (pending.isNotEmpty() && remaining-- > 0) {
            val node = pending.removeFirst()
            for (selector in activeSelectors(node.term)) {
                if (selector.sort !is KAdtSort) continue
                node.fields += Field(selector, node(select(selector, node.term)))
            }
        }
    }

    // Reconstruction may choose a constructor even when no tester holds, so the fields
    // of a value are examined only when the model determines its constructor.
    private fun activeSelectors(term: KExpr<KAdtSort>): List<KAdtSelectorDecl<*>> {
        val constructors = term.sort.constructors
        val testers = constructors.map { ctx.mkAdtTesterAppNoSimplify(it.tester, term) }
        val results = testers.map { model.eval(transformer.lower(it), isComplete = true) }
        val active = results.indices.filter { results[it] == ctx.trueExpr }
        if (active.size == 1) return constructors[active.single()].selectors
        if (active.size > 1) {
            structureLemmas += lemma(
                ctx.mkNot(ctx.mkAnd(testers[active[0]], testers[active[1]])), KAdtLemmaKind.TesterDisjointness
            )
        } else if (results.all { it == ctx.falseExpr }) {
            structureLemmas += lemma(ctx.mkOr(testers), KAdtLemmaKind.Exhaustiveness)
        }
        return emptyList()
    }

    private fun cycles(): List<Cycle> {
        val covered = hashSetOf<Node>()
        val (named, unnamed) = nodesReachingCycle().partition { it.formulaTerms.isNotEmpty() }
        return (named + unnamed).flatMap { node ->
            if (node.formulaTerms.isEmpty() && node in covered) return@flatMap emptyList()
            val path = shortestCycle(node) ?: return@flatMap emptyList()
            path.mapTo(covered) { it.value }
            node.formulaTerms.ifEmpty { listOf(node.term) }.map { Cycle(it, path) }
        }
    }

    private fun nodesReachingCycle(): Set<Node> {
        val result = nodes.values.toMutableSet()
        while (result.removeAll { node -> node.fields.none { it.value in result } }) {
            // Removing a node may make its parents acyclic.
        }
        return result
    }

    private fun shortestCycle(start: Node): List<Field>? {
        val incoming = hashMapOf<Node, Pair<Node, Field>>()
        val pending = ArrayDeque(listOf(start))
        while (pending.isNotEmpty() && start !in incoming) {
            val node = pending.removeFirst()
            for (field in node.fields) {
                if (field.value in incoming) continue
                incoming[field.value] = node to field
                pending += field.value
            }
        }
        val path = ArrayDeque<Field>()
        var node = start
        do {
            val (parent, field) = incoming[node] ?: return null
            path.addFirst(field)
            node = parent
        } while (node !== start)
        return path
    }

    private fun acyclicity(cycle: Cycle): KAdtLemma? {
        var term = cycle.start
        val guards = cycle.path.map { field ->
            val constructor = term.sort.constructors[field.selector.constructorIndex]
            ctx.mkAdtTesterAppNoSimplify(constructor.tester, term).also { term = select(field.selector, term) }
        }
        return lemma(ctx.mkNot(ctx.mkAnd(guards + ctx.mkEq(cycle.start, term))), KAdtLemmaKind.Acyclicity)
            .takeIf { model.eval(it.loweredExpr, isComplete = true) == ctx.falseExpr }
    }

    private fun select(selector: KAdtSelectorDecl<*>, term: KExpr<KAdtSort>): KExpr<KAdtSort> =
        ctx.mkAdtSelectorAppNoSimplify(selector, term).uncheckedCast()

    private fun lemma(expr: KExpr<KBoolSort>, kind: KAdtLemmaKind) = KAdtLemma(expr, transformer.lower(expr), kind)
}
