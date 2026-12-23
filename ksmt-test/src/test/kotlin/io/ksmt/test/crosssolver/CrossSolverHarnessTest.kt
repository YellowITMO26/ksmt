package io.ksmt.test.crosssolver

import io.ksmt.KContext
import io.ksmt.KContext.SimplificationMode.NO_SIMPLIFY
import io.ksmt.expr.KExpr
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.runner.KSolverRunnerManager
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.KSort
import io.ksmt.utils.uncheckedCast
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class CrossSolverHarnessTest {

    @ParameterizedTest(name = "{0}")
    @EnumSource(RoundTripSolver::class)
    fun roundTripIsEquivalentToOriginal(solver: RoundTripSolver): Unit = with(KContext(simplificationMode = NO_SIMPLIFY)) {
        oracleManager.createSolver(this, KZ3Solver::class).use { oracle ->
            solver.open(this).use { bridge ->
                val checker = OracleEquivalenceChecker(this, oracle, CHECK_TIMEOUT)
                checker.runSamples(sampleExpressions()) { bridge.roundTrip(it) }

                assertEquals(sampleExpressions().size, checker.stats.total)
                checker.stats.assertNoFailures(allowIgnored = false)
            }
        }
    }

    @Test
    fun nonEquivalentExpressionsAreReportedAsFailure(): Unit = with(KContext(simplificationMode = NO_SIMPLIFY)) {
        oracleManager.createSolver(this, KZ3Solver::class).use { oracle ->
            val checker = OracleEquivalenceChecker(this, oracle, CHECK_TIMEOUT)
            val x = mkConst("x", bv8Sort)
            val samples: List<KExpr<KSort>> = listOf(x).uncheckedCast()

            val y = mkConst("y", bv8Sort)

            // x and x + y can be equal (y = 0) but are not equivalent
            checker.runSamples(samples) { expr -> mkBvAddExpr(expr.uncheckedCast(), y).uncheckedCast() }

            assertEquals(1, checker.stats.failed.size)
            assertFailsWith<AssertionError> { checker.stats.assertNoFailures() }
        }
    }

    @Test
    fun modelCheckAcceptsSolverModel(): Unit = with(KContext()) {
        KZ3Solver(this).use { solver ->
            val x = mkConst("x", intSort)
            val assertions = listOf(x gt 3.expr, x lt 5.expr)
            solver.assert(assertions)
            assertEquals(KSolverStatus.SAT, solver.check(CHECK_TIMEOUT))

            assertModelSatisfies(solver.model(), assertions)
        }
    }

    @Test
    fun modelCheckRejectsModelViolatingAssertion(): Unit = with(KContext()) {
        KZ3Solver(this).use { solver ->
            val x = mkConst("x", intSort)
            solver.assert(x eq 1.expr)
            assertEquals(KSolverStatus.SAT, solver.check(CHECK_TIMEOUT))

            assertFailsWith<AssertionError> {
                assertModelSatisfies(solver.model(), listOf(x eq 2.expr))
            }
        }
    }

    private fun KContext.sampleExpressions(): List<KExpr<KSort>> {
        val x = mkConst("x", bv8Sort)
        val y = mkConst("y", bv8Sort)
        val c = mkConst("c", boolSort)
        val array = mkConst("a", mkArraySort(bv8Sort, bv8Sort))
        return listOf(
            mkBvAddExpr(x, y),
            mkIte(c, x, y),
            mkArraySelect(mkArrayStore(array, x, y), x),
            mkArrayStore(array, x, y),
            mkBvUnsignedLessExpr(x, y),
        ).uncheckedCast()
    }

    companion object {
        private val CHECK_TIMEOUT = 10.seconds

        private val oracleManager = KSolverRunnerManager(workerPoolSize = 2, hardTimeout = 1.minutes)

        @AfterAll
        @JvmStatic
        fun cleanup() {
            oracleManager.close()
        }
    }
}
