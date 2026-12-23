package io.ksmt.adt.refutation

import io.ksmt.KContext
import io.ksmt.expr.KApp
import io.ksmt.expr.KExpr
import io.ksmt.expr.transformer.KNonRecursiveTransformer
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.uncheckedCast

internal class AdtTermCollector private constructor(ctx: KContext) : KNonRecursiveTransformer(ctx) {
    private val terms = linkedSetOf<KExpr<KAdtSort>>()

    override fun <T : KSort, A : KSort> transformApp(expr: KApp<T, A>): KExpr<T> {
        if (expr.sort is KAdtSort) {
            terms += expr.uncheckedCast<KExpr<*>, KExpr<KAdtSort>>()
        }
        return super.transformApp(expr)
    }

    companion object {
        fun collect(ctx: KContext, formulas: List<KExpr<KBoolSort>>): Set<KExpr<KAdtSort>> {
            val collector = AdtTermCollector(ctx)
            formulas.forEach { collector.apply(it) }
            return collector.terms
        }
    }
}
