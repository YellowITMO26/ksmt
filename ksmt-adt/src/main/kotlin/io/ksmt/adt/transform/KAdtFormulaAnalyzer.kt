package io.ksmt.adt.transform

import io.ksmt.KContext
import io.ksmt.expr.KApp
import io.ksmt.expr.KConst
import io.ksmt.expr.KExistentialQuantifier
import io.ksmt.expr.KExpr
import io.ksmt.expr.KUniversalQuantifier
import io.ksmt.expr.transformer.KNonRecursiveTransformer
import io.ksmt.solver.KAdtFeature
import io.ksmt.sort.KSort

class KAdtFormulaAnalyzer(private val ctx: KContext) {
    private val analyzer = KAdtAnalyzer()

    fun analyze(expr: KExpr<*>): Set<KAdtFeature> = analyze(listOf(expr))

    fun analyze(exprs: Iterable<KExpr<*>>): Set<KAdtFeature> {
        val collector = Collector(ctx)
        exprs.forEach { collector.apply(it) }
        val features = analyzer.analyzeSorts(collector.sorts).features.toMutableSet()
        if (collector.quantified && features.isNotEmpty()) features += KAdtFeature.Quantified
        return features
    }

    private class Collector(ctx: KContext) : KNonRecursiveTransformer(ctx) {
        val sorts = linkedSetOf<KSort>()
        var quantified = false

        override fun <T : KSort, A : KSort> transformApp(expr: KApp<T, A>): KExpr<T> {
            register(expr.sort, expr.decl.sort, expr.decl.argSorts)
            return super.transformApp(expr)
        }

        override fun <T : KSort> transform(expr: KConst<T>): KExpr<T> {
            register(expr.sort, expr.decl.sort, expr.decl.argSorts)
            return super.transform(expr)
        }

        override fun transform(expr: KUniversalQuantifier): KExpr<io.ksmt.sort.KBoolSort> {
            quantified = true
            expr.bounds.forEach {
                sorts += it.sort
                sorts += it.argSorts
            }
            return super.transform(expr)
        }

        override fun transform(expr: KExistentialQuantifier): KExpr<io.ksmt.sort.KBoolSort> {
            quantified = true
            expr.bounds.forEach {
                sorts += it.sort
                sorts += it.argSorts
            }
            return super.transform(expr)
        }

        private fun register(vararg sorts: KSort) {
            this.sorts += sorts
        }

        private fun register(resultSort: KSort, declarationSort: KSort, argumentSorts: List<KSort>) {
            register(resultSort, declarationSort)
            sorts += argumentSorts
        }
    }
}
