package io.ksmt.solver.runner.adt

import io.ksmt.KContext
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.bitwuzla.KBitwuzlaSolver
import io.ksmt.solver.runner.KSolverRunnerManager
import io.ksmt.solver.yices.KYicesSolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class AdtSnapshotWorkerTest {
    @Test
    fun distinctAfterRpc() {
        KSolverRunnerManager(workerPoolSize = 1).use { manager ->
            KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY).use { ctx ->
                val sort = ctx.mkAdtDefinition("Three") {
                    addConstructor("first")
                    addConstructor("second")
                    addConstructor("third")
                }.selfSort
                val formula = ctx.mkDistinct(List(3) { ctx.mkFreshConst("x", sort) })
                manager.createSolver(ctx, KYicesSolver::class).use { solver ->
                    solver.assert(formula)
                    assertEquals(KSolverStatus.SAT, solver.check(5.seconds))
                    assertEquals(ctx.trueExpr, solver.model().detach().eval(formula))
                }
            }
        }
    }

    @Test
    fun snapshotCoreAndModelAcrossScopes() {
        KSolverRunnerManager(workerPoolSize = 1).use { manager ->
            KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY).use { ctx ->
                val nat = ctx.mkAdtDefinition("SnapshotNat") {
                    addConstructor("zero")
                    addConstructor("succ", "pred" to selfSort)
                }.selfSort
                val x = ctx.mkConst("x", nat)
                val zero = ctx.mkAdtConstructorApp(nat.constructors.first(), emptyList())
                val equal = ctx.mkEq(x, zero)
                val opposite = ctx.mkNot(equal)
                val factories = listOf(
                    { manager.createSolver(ctx, KYicesSolver::class) },
                    { manager.createSolver(ctx, KBitwuzlaSolver::class) }
                )
                for (create in factories) {
                    create().use { solver ->
                        solver.assertAndTrack(equal)
                        assertEquals(KSolverStatus.UNKNOWN, solver.check(Duration.ZERO))
                        assertEquals(KSolverStatus.SAT, solver.check(5.seconds))
                        assertEquals(zero, solver.model().detach().eval(x))
                        solver.push()
                        assertEquals(KSolverStatus.UNSAT, solver.checkWithAssumptions(listOf(opposite), 5.seconds))
                        assertEquals(setOf(equal, opposite), solver.unsatCore().toSet())
                        assertEquals(KSolverStatus.SAT, solver.check(5.seconds))
                        solver.assert(opposite)
                        assertEquals(KSolverStatus.UNSAT, solver.check(5.seconds))
                        solver.pop()
                        assertEquals(KSolverStatus.SAT, solver.check(5.seconds))
                        assertEquals(zero, solver.model().detach().eval(x))
                    }
                }
            }
        }
    }
}
