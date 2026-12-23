package io.ksmt.adt.model

import io.ksmt.KContext
import io.ksmt.adt.transform.KAdtToCoreTransformer
import io.ksmt.expr.KAdtConstructorApp
import io.ksmt.expr.KAdtSelectorApp
import io.ksmt.expr.KAdtTesterApp
import io.ksmt.expr.KAdtUpdateFieldApp
import io.ksmt.expr.KApp
import io.ksmt.expr.KExpr
import io.ksmt.expr.KConst
import io.ksmt.expr.KFunctionApp
import io.ksmt.solver.model.KModelEvaluator
import io.ksmt.solver.KModel
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.uncheckedCast

internal class KAdtModelEvaluator(
    ctx: KContext,
    private val adtModel: KAdtModel,
    private val transformer: KAdtToCoreTransformer,
    private val baseModel: KModel,
    private val reconstructor: KAdtModelReconstructor,
    private val isComplete: Boolean
) : KModelEvaluator(ctx, adtModel, isComplete) {
    /** Set when any reconstruction attempt failed during the current evaluation. */
    var failed: Boolean = false
        private set

    fun reset() {
        if (failed) resetCache()
        failed = false
    }

    fun <T : KSort> eval(expr: KExpr<T>): KExpr<T> = apply(expr)

    private fun <T : KSort> fail(expr: KExpr<T>): KExpr<T> {
        failed = true
        return expr
    }

    override fun <T : KSort, A : KSort> transformApp(expr: KApp<T, A>): KExpr<T> {
        if (failed) return expr
        if (expr.sort is KAdtSort) return evalAdt(expr)
        return super.transformApp(expr)
    }

    override fun <T : KSort> transform(expr: KFunctionApp<T>): KExpr<T> {
        if (failed) return expr
        if (expr.sort is KAdtSort) return evalAdt(expr)
        return super.transform(expr)
    }

    override fun <T : KSort> transform(expr: KConst<T>): KExpr<T> {
        if (failed) return expr
        if (expr.sort is KAdtSort) return evalAdt(expr)
        return super.transform(expr)
    }

    override fun transform(expr: KAdtConstructorApp): KExpr<KAdtSort> =
        transformExprAfterTransformed(expr, expr.args) { args ->
            if (failed) expr else ctx.mkAdtConstructorAppNoSimplify(expr.decl, args)
        }

    override fun <T : KSort> transform(expr: KAdtSelectorApp<T>): KExpr<T> =
        transformExprAfterTransformed(expr, expr.value) { value -> if (failed) expr else evalSelector(expr, value) }

    private fun <T : KSort> evalSelector(expr: KAdtSelectorApp<T>, value: KExpr<KAdtSort>): KExpr<T> {
        if (value is KAdtConstructorApp && value.decl.constructorIndex == expr.decl.constructorIndex) {
            return value.args[expr.decl.fieldIndex].uncheckedCast()
        }
        val result = evalLowered(expr)
        if (!failed && value is KAdtConstructorApp) adtModel.recordSelector(expr.decl, value, result)
        return result
    }

    override fun transform(expr: KAdtTesterApp): KExpr<KBoolSort> =
        transformExprAfterTransformed(expr, expr.value) { value ->
            when {
                failed -> expr
                value is KAdtConstructorApp -> ctx.mkBool(value.decl.constructorIndex == expr.decl.constructorIndex)
                else -> evalLowered(expr)
            }
        }

    override fun <T : KSort> transform(expr: KAdtUpdateFieldApp<T>): KExpr<KAdtSort> =
        transformExprAfterTransformed(expr, expr.value, expr.fieldValue) { value, field ->
            when {
                failed -> expr
                value !is KAdtConstructorApp -> evalAdt(expr)
                value.decl.constructorIndex != expr.decl.constructorIndex -> value
                else -> {
                    val args = value.args.toMutableList().also { it[expr.decl.fieldIndex] = field.uncheckedCast() }
                    ctx.mkAdtConstructorAppNoSimplify(value.decl, args)
                }
            }
        }

    private fun <T : KSort> evalAdt(expr: KExpr<T>): KExpr<T> {
        val lowered = transformer.lower(expr)
        val value = baseModel.eval(lowered, isComplete)
        return reconstructor.reconstruct(expr.sort, value) ?: fail(expr)
    }

    private fun <T : KSort> evalLowered(expr: KExpr<T>): KExpr<T> {
        val value = baseModel.eval(transformer.lower(expr), isComplete)
        return reconstructor.reconstruct(expr.sort, value) ?: fail(expr)
    }
}
