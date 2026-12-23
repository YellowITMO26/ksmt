package io.ksmt.adt.model

import io.ksmt.KContext
import io.ksmt.adt.contract.KAdtEncodingLimit
import io.ksmt.decl.KAdtSelectorDecl
import io.ksmt.decl.KDecl
import io.ksmt.expr.KDistinctExpr
import io.ksmt.expr.KExpr
import io.ksmt.expr.KUninterpretedSortValue
import io.ksmt.expr.transformer.KNonRecursiveTransformer
import io.ksmt.solver.model.KFuncInterp
import io.ksmt.solver.model.KModelImpl
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KSort
import io.ksmt.sort.KUninterpretedSort
import io.ksmt.sort.adt.KAdtSort

private const val MAX_DISTINCT_PAIRS = 100_000L

internal class KAdtPublicModel(
    ctx: KContext,
    interpretations: List<KFuncInterp<*>>,
    universes: Map<KUninterpretedSort, Set<KUninterpretedSortValue>> = emptyMap(),
    hiddenSorts: Set<KUninterpretedSort> = emptySet()
) : KModelImpl(
    ctx,
    interpretations.associateBy { it.decl },
    universes.filterKeys { it !in hiddenSorts }
), KAdtSelectorModel {
    private val selectors = interpretations.filter { it.decl is KAdtSelectorDecl<*> }

    override val declarations: Set<KDecl<*>> = super.declarations - selectors.map { it.decl }.toSet()

    override fun selectorInterpretations(): List<KFuncInterp<*>> = selectors

    private val expand = object : KNonRecursiveTransformer(ctx) {
        override fun <T : KSort> transform(expr: KDistinctExpr<T>): KExpr<KBoolSort> =
            transformExprAfterTransformed(expr, expr.args) { args ->
                val sort = args.firstOrNull()?.sort
                if (sort !is KAdtSort || sort.constructors.all { it.argSorts.isEmpty() }) {
                    return@transformExprAfterTransformed ctx.mkDistinct(args)
                }
                val pairs = args.size.toLong() * (args.size - 1) / 2
                if (pairs > MAX_DISTINCT_PAIRS) throw KAdtEncodingLimit()
                ctx.mkAnd(args.indices.flatMap { i ->
                    (0 until i).map { j -> ctx.mkNot(ctx.mkEq(args[i], args[j])) }
                })
            }
    }

    override fun <T : KSort> eval(expr: KExpr<T>, isComplete: Boolean): KExpr<T> =
        super.eval(expand.apply(expr), isComplete)
}
