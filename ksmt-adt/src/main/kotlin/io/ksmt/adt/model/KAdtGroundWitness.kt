package io.ksmt.adt.model

import io.ksmt.KContext
import io.ksmt.decl.KDecl
import io.ksmt.expr.KAdtConstructorApp
import io.ksmt.expr.KAdtSelectorApp
import io.ksmt.expr.KAdtTesterApp
import io.ksmt.expr.KAndExpr
import io.ksmt.expr.KApp
import io.ksmt.expr.KConst
import io.ksmt.expr.KEqExpr
import io.ksmt.expr.KExpr
import io.ksmt.expr.KIteExpr
import io.ksmt.expr.KNotExpr
import io.ksmt.solver.KModel
import io.ksmt.solver.model.KFuncInterp
import io.ksmt.solver.model.KFuncInterpEntryVarsFree
import io.ksmt.solver.model.KFuncInterpVarsFree
import io.ksmt.solver.model.KModelImpl
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.sort.sortClosure
import io.ksmt.utils.uncheckedCast

internal class KAdtGroundWitness(
    private val ctx: KContext,
    private val budget: Int,
    private val cancelled: () -> Boolean = { false }
) {
    private val selectors = arrayListOf<KAdtSelectorApp<*>>()
    private val constants = linkedSetOf<KDecl<KAdtSort>>()
    private val visited = hashSetOf<KExpr<*>>()
    private val values = linkedMapOf<KAdtSort, MutableList<KExpr<KAdtSort>>>()

    fun find(formulas: List<KExpr<KBoolSort>>): KModel? {
        if (!formulas.all(::collect) || constants.isEmpty()) return null
        constants.flatMap { it.sort.sortClosure() }.filterIsInstance<KAdtSort>().forEach {
            values[it] = arrayListOf()
        }
        while (remaining > 0 && !cancelled() && grow()) {
            remaining--
            val domains = constants.map { values.getValue(it.sort) }
            if (domains.any { it.isEmpty() }) continue
            search(formulas, domains)?.let { return it }
        }
        return null
    }

    private var remaining = budget

    private fun search(formulas: List<KExpr<KBoolSort>>, domains: List<List<KExpr<KAdtSort>>>): KModel? {
        val variables = constants.toList()
        val indices = IntArray(domains.size)
        val assignments = linkedMapOf<KDecl<*>, KFuncInterpVarsFree<KAdtSort>>()
        var level = 0
        while (level >= 0 && remaining-- > 0 && !cancelled()) {
            val decl = variables[level]
            val value = domains[level].getOrNull(indices[level]++)
            if (value == null) {
                indices[level] = 0
                level--
                assignments.remove(decl)
                continue
            }
            assignments[decl] = KFuncInterpVarsFree(decl, emptyList(), value)
            val model = KModelImpl(ctx, assignments.toMap(), emptyMap())
            if (level == variables.lastIndex) {
                if (formulas.all { !cancelled() && model.eval(it, false) == ctx.trueExpr }) return model
                completeSelectors(assignments, formulas)?.let { return it }
            } else if (formulas.none { model.eval(it, false) == ctx.falseExpr }) {
                level++
            }
        }
        return null
    }

    // Only build trees from previously productive fields. Failure never implies UNSAT.
    private fun grow(): Boolean {
        var changed = false
        for ((sort, pool) in values) {
            for (ctor in sort.constructors) {
                val args = ctor.argSorts.mapNotNull { values[it]?.lastOrNull() }
                if (args.size != ctor.argSorts.size) continue
                val tree = ctx.mkAdtConstructorApp(ctor, args)
                if (tree !in pool) {
                    pool.add(tree)
                    changed = true
                }
            }
        }
        return changed
    }

    private fun collect(expr: KExpr<*>): Boolean {
        if (!visited.add(expr)) return true
        if (visited.size > budget || cancelled()) return false
        if (expr is KConst<*> && expr.sort is KAdtSort) {
            constants.add(expr.decl.uncheckedCast())
            return true
        }
        if (!supported(expr) || expr !is KApp<*, *> || !expr.args.all(::collect)) return false
        if (expr is KAdtSelectorApp<*>) selectors.add(expr)
        return true
    }

    private fun supported(expr: KExpr<*>): Boolean =
        expr is KAndExpr || expr is KNotExpr || expr is KEqExpr<*> || expr is KIteExpr<*> ||
            expr is KAdtConstructorApp || expr is KAdtTesterApp || expr is KAdtSelectorApp<*>

    private fun completeSelectors(
        assignments: Map<KDecl<*>, KFuncInterpVarsFree<KAdtSort>>,
        formulas: List<KExpr<KBoolSort>>
    ): KModel? {
        if (selectors.isEmpty() || cancelled()) return null
        val indices = IntArray(selectors.size)
        val sizes = IntArray(selectors.size)
        while (remaining-- > 0 && !cancelled()) {
            sizes.fill(0)
            val model = selectorModel(assignments, indices, sizes)
            if (model != null && formulas.all { !cancelled() && model.eval(it, false) == ctx.trueExpr }) return model
            val next = indices.indices.lastOrNull { indices[it] + 1 < sizes[it] } ?: return null
            indices[next]++
            indices.fill(0, next + 1)
        }
        return null
    }

    private fun selectorModel(
        assignments: Map<KDecl<*>, KFuncInterpVarsFree<KAdtSort>>,
        indices: IntArray,
        sizes: IntArray
    ): KModel? {
        val entries = linkedMapOf<KDecl<*>, MutableMap<KAdtConstructorApp, KExpr<KAdtSort>>>()
        val tables = linkedMapOf<KDecl<*>, KFuncInterp<*>>()
        var model = KModelImpl(ctx, assignments, emptyMap())
        for ((index, selector) in selectors.withIndex()) {
            if (cancelled()) return null
            val arg = model.eval(selector.args.single(), false) as? KAdtConstructorApp ?: return null
            val decl = selector.decl
            if (arg.decl.constructorIndex == decl.constructorIndex) continue
            val args = entries.getOrPut(decl) { linkedMapOf() }
            if (arg !in args) {
                val domain = values[selector.sort] ?: return null
                sizes[index] = domain.size
                args[arg] = domain.getOrNull(domain.lastIndex - indices[index]) ?: return null
                tables[decl] = KFuncInterpVarsFree<KAdtSort>(
                    decl.uncheckedCast(),
                    args.map { (key, value) -> KFuncInterpEntryVarsFree.create(listOf(key), value) },
                    null
                )
                model = KModelImpl(ctx, assignments + tables, emptyMap())
            }
        }
        if (tables.isEmpty()) return null
        return object : KModelImpl(ctx, assignments + tables, emptyMap()), KAdtSelectorModel {
            override val declarations = assignments.keys.toSet()
            override fun selectorInterpretations() = tables.values.toList()
        }
    }
}
