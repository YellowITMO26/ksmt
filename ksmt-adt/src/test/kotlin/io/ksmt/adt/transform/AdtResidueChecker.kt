package io.ksmt.adt.transform

import io.ksmt.KContext
import io.ksmt.expr.KAdtConstructorApp
import io.ksmt.expr.KAdtSelectorApp
import io.ksmt.expr.KAdtTesterApp
import io.ksmt.expr.KAdtUpdateFieldApp
import io.ksmt.expr.KApp
import io.ksmt.expr.KExpr
import io.ksmt.expr.transformer.KExprVisitResult
import io.ksmt.expr.transformer.KNonRecursiveVisitor
import io.ksmt.sort.KSort

class AdtResidueChecker(
    private val sortRewriter: KAdtSortRewriter,
    ctx: KContext
) : KNonRecursiveVisitor<List<String>>(ctx) {

    fun findResidue(expr: KExpr<*>): List<String> = applyVisitor(expr.uncheckedCastToSort())

    override fun <T : KSort> defaultValue(expr: KExpr<T>): List<String> = emptyList()

    override fun mergeResults(left: List<String>, right: List<String>): List<String> = left + right

    override fun <T : KSort, A : KSort> visitApp(expr: KApp<T, A>): KExprVisitResult<List<String>> =
        visitExprAfterVisited(expr, expr.args.map { it.uncheckedCastToSort() }) { childrenResults ->
            val problems = childrenResults.flatten().toMutableList()

            if (sortRewriter.requiresLowering(expr.sort)) {
                problems += "ADT sort ${expr.sort} in $expr"
            }
            adtApplicationProblem(expr)?.let { problems += it }

            problems
        }

    private fun adtApplicationProblem(expr: KApp<*, *>): String? = when (expr) {
        is KAdtConstructorApp -> "ADT constructor application: $expr"
        is KAdtSelectorApp<*> -> "ADT selector application: $expr"
        is KAdtTesterApp -> "ADT tester application: $expr"
        is KAdtUpdateFieldApp<*> -> "ADT field update application: $expr"
        else -> null
    }

    @Suppress("UNCHECKED_CAST")
    private fun KExpr<*>.uncheckedCastToSort(): KExpr<KSort> = this as KExpr<KSort>
}
