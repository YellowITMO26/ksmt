package io.ksmt.adt.model

import io.ksmt.KContext
import io.ksmt.adt.transform.KAdtToCoreTransformer
import io.ksmt.decl.KDecl
import io.ksmt.expr.KApp
import io.ksmt.expr.KAdtConstructorApp
import io.ksmt.expr.KAdtSelectorApp
import io.ksmt.expr.KAdtTesterApp
import io.ksmt.expr.KAndExpr
import io.ksmt.expr.KIteExpr
import io.ksmt.expr.KNotExpr
import io.ksmt.expr.KOrExpr
import io.ksmt.expr.KEqExpr
import io.ksmt.expr.KExpr
import io.ksmt.expr.KFalse
import io.ksmt.expr.KTrue
import io.ksmt.solver.KModel
import io.ksmt.solver.model.KFuncInterp
import io.ksmt.solver.model.KModelImpl
import io.ksmt.sort.KBoolSort

internal class KAdtGroundModelSnapshot(
    private val ctx: KContext,
    private val base: KModel,
    private val transformer: KAdtToCoreTransformer,
    maxValues: Int
) {
    private val observed = KAdtModel(ctx, base, transformer, maxValues)
    private val interpretations = hashMapOf<KDecl<*>, KFuncInterp<*>>()
    private val visited = hashSetOf<KExpr<*>>()

    fun capture(formulas: List<KExpr<KBoolSort>>): KModel? {
        if (!formulas.all(::collect)) return null
        val hiddenSorts = transformer.loweredSorts.values.toSet()
        val universes = base.uninterpretedSorts.filter { it !in hiddenSorts }.mapNotNull { sort ->
            base.uninterpretedSortUniverse(sort)?.let { sort to it }
        }.toMap()
        val model = KAdtPublicModel(
            ctx,
            interpretations.values.toList() + observed.selectorInterpretations(),
            universes,
            hiddenSorts
        )
        return model.takeIf { snapshot -> formulas.all { snapshot.eval(it, true) == ctx.trueExpr } }
    }

    private fun collect(formula: KExpr<*>): Boolean {
        val pending = arrayListOf(formula)
        while (pending.isNotEmpty()) {
            val expr = pending.removeAt(pending.lastIndex)
            if (!visited.add(expr)) continue
            if (expr !is KApp<*, *> || !capture(expr)) return false
            pending.addAll(expr.args)
        }
        return true
    }

    private fun capture(expr: KApp<*, *>): Boolean = when (expr) {
        is KTrue, is KFalse, is KAndExpr, is KOrExpr, is KNotExpr, is KIteExpr<*>, is KEqExpr<*>,
        is KAdtTesterApp, is KAdtConstructorApp -> true
        is KAdtSelectorApp<*> -> isConstructorTree(observed.eval(expr, true))
        else -> captureInterpretation(expr.decl)
    }

    private fun captureInterpretation(decl: KDecl<*>): Boolean {
        val interp = observed.interpretation(decl) ?: return false
        interpretations[decl] = interp
        return true
    }

    private fun isConstructorTree(expr: KExpr<*>): Boolean =
        expr is KAdtConstructorApp && expr.args.all(::isConstructorTree)
}
