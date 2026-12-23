package io.ksmt.adt.model

import io.ksmt.KContext
import io.ksmt.adt.cegar.mkEnumDefinition
import io.ksmt.adt.contract.KAdtModelValidation
import io.ksmt.adt.refutation.KAdtReconstructedModelValidator
import io.ksmt.adt.transform.KAdtToCoreTransformer
import io.ksmt.decl.KDecl
import io.ksmt.expr.KExpr
import io.ksmt.expr.KUninterpretedSortValue
import io.ksmt.solver.KModel
import io.ksmt.solver.model.KFuncInterp
import io.ksmt.sort.KSort
import io.ksmt.sort.KUninterpretedSort
import kotlin.test.Test
import kotlin.test.assertTrue

class KAdtModelValidatorTest {
    @Test fun validRefineAndIncompleteOutcomes() {
        KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY).use { ctx ->
            val transformer = KAdtToCoreTransformer(ctx)
            val validator = KAdtReconstructedModelValidator(ctx, transformer)
            assertTrue(validator.validate(FakeModel(null), emptyList(), emptyList()) { false } is KAdtModelValidation.Valid)

            val sort = ctx.mkEnumDefinition("OutcomeColor").selfSort
            val color = ctx.mkConst("color", sort)
            val red = ctx.mkAdtConstructorApp(sort.constructors[0], emptyList())
            val formula = ctx.mkNot(ctx.mkEq(color, red))
            assertTrue(validator.validate(FakeModel(false), listOf(formula), emptyList()) { false } is KAdtModelValidation.Refine)
            // After a refinement round the validator may confirm a finite witness;
            // an undecided model is Incomplete on a fresh validator.
            val freshValidator = KAdtReconstructedModelValidator(ctx, transformer)
            assertTrue(freshValidator.validate(FakeModel(null), listOf(formula), emptyList()) { false } is KAdtModelValidation.Incomplete)
        }
    }
}

private class FakeModel(private val boolResult: Boolean?) : KModel {
    override val declarations: Set<KDecl<*>> = emptySet()
    override val uninterpretedSorts: Set<KUninterpretedSort> = emptySet()
    override fun <T : KSort> eval(expr: KExpr<T>, isComplete: Boolean): KExpr<T> {
        val result = boolResult ?: return expr
        if (expr.sort != expr.ctx.boolSort) return expr
        if (!result && expr is io.ksmt.expr.KFunctionApp<*> && expr.decl.name.contains("is-")) {
            return (if (expr.decl.name.endsWith("is-red")) expr.ctx.trueExpr else expr.ctx.falseExpr) as KExpr<T>
        }
        return (if (result) expr.ctx.trueExpr else expr.ctx.falseExpr) as KExpr<T>
    }
    override fun <T : KSort> interpretation(decl: KDecl<T>): KFuncInterp<T>? = null
    override fun uninterpretedSortUniverse(sort: KUninterpretedSort): Set<KUninterpretedSortValue>? = emptySet()
    override fun detach(): KModel = this
    override fun close() = Unit
}
