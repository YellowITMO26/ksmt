package io.ksmt.adt.transform
import io.ksmt.KContext
import io.ksmt.decl.KDecl
import io.ksmt.expr.KAdtConstructorApp
import io.ksmt.expr.KAdtSelectorApp
import io.ksmt.expr.KAdtTesterApp
import io.ksmt.expr.KAdtUpdateFieldApp
import io.ksmt.expr.KApp
import io.ksmt.expr.KExistentialQuantifier
import io.ksmt.expr.KExpr
import io.ksmt.expr.KFunctionApp
import io.ksmt.expr.KUniversalQuantifier
import io.ksmt.expr.transformer.KNonRecursiveTransformer
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KSort
import io.ksmt.sort.KUninterpretedSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.uncheckedCast
class KAdtToCoreTransformer @JvmOverloads constructor(
    override val ctx: KContext,
    val declLowering: KAdtDeclLowering = KAdtDeclLowering(ctx)
) : KNonRecursiveTransformer(ctx) {
    val loweredSorts: Map<KAdtSort, KUninterpretedSort>
        get() = declLowering.loweredSorts
    fun infoOf(loweredDecl: KDecl<*>): KAdtLoweredDeclInfo? = declLowering.infoOf(loweredDecl)
    fun requiresLowering(decl: KDecl<*>): Boolean = declLowering.requiresLowering(decl)
    fun <T : KSort> lower(expr: KExpr<T>): KExpr<T> = apply(expr)
    fun lower(exprs: List<KExpr<KBoolSort>>): List<KExpr<KBoolSort>> = exprs.map { lower(it) }
    override fun <T : KSort, A : KSort> transformApp(expr: KApp<T, A>): KExpr<T> {
        if (!declLowering.requiresLowering(expr.decl)) {
            return transformExpr(expr)
        }
        val loweredDecl = declLowering.lower(expr.decl)
        return transformAppAfterArgsTransformed(expr) { args ->
            loweredDecl.apply(args).uncheckedCast()
        }
    }
    override fun <T : KSort> transform(expr: KFunctionApp<T>): KExpr<T> {
        if (!declLowering.requiresLowering(expr.decl)) {
            return super.transform(expr)
        }
        val loweredDecl = declLowering.lower(expr.decl)
        return transformExprAfterTransformedDefault(expr, expr.args, ::transformApp) { args ->
            loweredDecl.apply(args).uncheckedCast()
        }
    }
    override fun transform(expr: KAdtConstructorApp): KExpr<KAdtSort> = lowerAdtApplication(expr)
    override fun <T : KSort> transform(expr: KAdtSelectorApp<T>): KExpr<T> = lowerAdtApplication(expr)
    override fun transform(expr: KAdtTesterApp): KExpr<KBoolSort> = lowerAdtApplication(expr)
    override fun <T : KSort> transform(expr: KAdtUpdateFieldApp<T>): KExpr<KAdtSort> = lowerAdtApplication(expr)
    override fun transform(expr: KExistentialQuantifier): KExpr<KBoolSort> =
        transformExprAfterTransformedDefault(expr, expr.body, ::transformExpr) { body ->
            mkExistentialQuantifier(body, expr.bounds.map { declLowering.lower(it) })
        }
    override fun transform(expr: KUniversalQuantifier): KExpr<KBoolSort> =
        transformExprAfterTransformedDefault(expr, expr.body, ::transformExpr) { body ->
            mkUniversalQuantifier(body, expr.bounds.map { declLowering.lower(it) })
        }
    private fun <T : KSort> lowerAdtApplication(expr: KApp<T, *>): KExpr<T> {
        check(declLowering.requiresLowering(expr.decl)) { "ADT application is not lowered: $expr" }
        return transformApp(expr)
    }
}
