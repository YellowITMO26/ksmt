package io.ksmt.test.adt

import io.ksmt.KContext
import io.ksmt.adt.solver.KAdtRefinementAdapter
import io.ksmt.expr.KExpr
import io.ksmt.solver.KAdtCapability
import io.ksmt.solver.KAdtFeature
import io.ksmt.solver.KAdtSupportKind
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.runner.KSolverRunnerManager
import io.ksmt.solver.yices.KYicesAdtCapability
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.yices.KYicesSolverConfiguration
import io.ksmt.solver.yices.KYicesSolverUniversalConfiguration
import io.ksmt.sort.KFp32Sort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.symfpu.solver.KSymFpuSolver
import io.ksmt.utils.mkConst
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class AdtSymFpuTest {
    class YicesWithFpAndAdt(ctx: KContext) :
        KSolver<KYicesSolverConfiguration> by KAdtRefinementAdapter(KSymFpuSolver(KYicesSolver(ctx), ctx), ctx)

    @Test
    fun testFpFieldsDirect() = KContext().use { ctx ->
        YicesWithFpAndAdt(ctx).use { ctx.checkFpFields(it) }
    }

    @Test
    fun testFpFieldsWithRunner() = KSolverRunnerManager(workerPoolSize = 1).use { manager ->
        val capability = KAdtCapability(
            solver = YicesWithFpAndAdt::class,
            supportKind = KAdtSupportKind.Native,
            supportedFeatures = KYicesAdtCapability.supportedFeatures + KAdtFeature.FieldFp
        )
        manager.registerSolver(YicesWithFpAndAdt::class, KYicesSolverUniversalConfiguration::class, capability)
        KContext().use { ctx ->
            manager.createSolver(ctx, YicesWithFpAndAdt::class).use { ctx.checkFpFields(it) }
        }
    }

    private fun KContext.checkFpFields(solver: KSolver<*>) {
        checkFpFields(solver, mkAdtDefinition("FpBox") {
            addConstructor("box", "value" to fp32Sort)
        }.selfSort, constructorIdx = 0)
        checkFpFields(solver, mkAdtDefinition("FpList") {
            addConstructor("nil")
            addConstructor("cons", "head" to fp32Sort, "tail" to selfSort)
        }.selfSort, constructorIdx = 1)
    }

    private fun KContext.checkFpFields(solver: KSolver<*>, sort: KAdtSort, constructorIdx: Int) {
        val x = sort.mkConst("x")
        val y = sort.mkConst("y")
        val selector = mkAdtSelectorDecl<KFp32Sort>(sort, constructorIdx, 0)
        val xValue = mkAdtSelectorApp(selector, x)
        val yValue = mkAdtSelectorApp(selector, y)
        val tester = sort.constructors[constructorIdx].tester
        val satisfiable = listOf(
            mkAdtTesterApp(tester, x),
            mkAdtTesterApp(tester, y),
            mkFpLessExpr(xValue, yValue),
            mkFpLessExpr(mkFp32(1.5f), xValue)
        )

        solver.push()
        satisfiable.forEach { solver.assert(it) }
        assertEquals(KSolverStatus.SAT, solver.check(10.seconds), "$sort")
        val model = solver.model().detach()
        satisfiable.forEach { assertEquals<KExpr<*>>(trueExpr, model.eval(it, isComplete = true), "$it") }

        solver.assert(mkEq(x, y))
        assertEquals(KSolverStatus.UNSAT, solver.check(10.seconds), "$sort")
        solver.pop()
    }
}
