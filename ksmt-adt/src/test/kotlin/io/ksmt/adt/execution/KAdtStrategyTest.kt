package io.ksmt.adt.execution

import io.ksmt.KContext
import io.ksmt.adt.encoding.KAdtEncodingResult
import io.ksmt.adt.encoding.KBinaryEnumStrategy
import io.ksmt.adt.ir.KFiniteAdtProblem
import io.ksmt.adt.ir.KRootRole
import io.ksmt.decl.KDecl
import io.ksmt.expr.KExpr
import io.ksmt.expr.KUninterpretedSortValue
import io.ksmt.solver.KModel
import io.ksmt.solver.model.KFuncInterp
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.KSort
import io.ksmt.sort.KUninterpretedSort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class KAdtStrategyTest {
    @Test
    fun strategiesShareSnapshotsAndRestoreOriginalRoots() {
        KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY).use { ctx ->
            val color = ctx.mkAdtDefinition("Color") {
                addConstructor("red")
                addConstructor("green")
                addConstructor("blue")
            }.selfSort
            val x = ctx.mkConst("x", color)
            val equalities = color.constructors.map { ctx.mkEq(x, ctx.mkAdtConstructorApp(it, emptyList())) }
            val background = listOf(ctx.mkNot(equalities.first()))
            val tracked = listOf(equalities.last())
            val sat = requireNotNull(KFiniteAdtProblem.normalize(ctx, background, tracked))
            val unsat = requireNotNull(KFiniteAdtProblem.normalize(ctx, background, tracked, listOf(equalities[1])))
            val excluded = requireNotNull(KFiniteAdtProblem.normalize(ctx, equalities.map { ctx.mkNot(it) }))
            val executor = KAdtTestExecutor { KZ3Solver(ctx) }
            for (strategy in listOf(KBinaryEnumStrategy())) {
                val model = assertIs<KAdtOutcome.Sat>(executor.execute(sat, strategy)).model
                model.use { assertEquals(ctx.trueExpr, it.eval(tracked.single(), isComplete = false)) }
                val core = assertIs<KAdtOutcome.Unsat>(executor.execute(unsat, strategy)).core
                assertEquals(unsat.roots.filter { it.role != KRootRole.ASSERTION }.toSet(), core.toSet())
                assertIs<KAdtOutcome.Unsat>(executor.execute(excluded, strategy))
                val plan = assertIs<KAdtEncodingResult.Encoded>(strategy.encode(sat) { false })
                // An indecisive backend model cannot be decoded into a public model.
                assertNull(plan.decode(IdentityModel()))
            }
        }
    }
}

private class IdentityModel : KModel {
    override val declarations: Set<KDecl<*>> = emptySet()
    override val uninterpretedSorts: Set<KUninterpretedSort> = emptySet()
    override fun <T : KSort> eval(expr: KExpr<T>, isComplete: Boolean): KExpr<T> = expr
    override fun <T : KSort> interpretation(decl: KDecl<T>): KFuncInterp<T>? = null
    override fun uninterpretedSortUniverse(sort: KUninterpretedSort): Set<KUninterpretedSortValue>? = emptySet()
    override fun detach(): KModel = this
    override fun close() = Unit
}
