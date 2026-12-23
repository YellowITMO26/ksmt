package io.ksmt.test

import io.ksmt.solver.KSolverStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class BenchmarkExpectedStatusTest {

    @Test
    fun statusInfoIsTheExpectedStatus() {
        val benchmark = """
            (set-logic QF_SLIA)
            (set-info :status unsat)
            (declare-fun x () (Seq Int))
            (check-sat)
        """.trimIndent()

        assertEquals(KSolverStatus.UNSAT, benchmarkExpectedStatus(benchmark))
    }

    @Test
    fun expectCommentIsPreferredOverStatusInfo() {
        val benchmark = """
            ; COMMAND-LINE:
            ;EXPECT: sat
            (set-logic ALL)
            (set-info :status unsat)
            (check-sat)
        """.trimIndent()

        assertEquals(KSolverStatus.SAT, benchmarkExpectedStatus(benchmark))
    }

    @Test
    fun firstExpectCommentDecidesTheStatus() {
        val benchmark = """
            ; EXPECT: (error "Cannot get model")
            ; EXPECT: sat
            (set-info :status sat)
            (check-sat)
            (get-model)
        """.trimIndent()

        assertNull(benchmarkExpectedStatus(benchmark))
    }

    @Test
    fun z3ContradictingTheBenchmarkStatusFails() {
        val error = assertFailsWith<AssertionError> {
            crossCheckWithZ3(benchmarkStatus = KSolverStatus.UNSAT, z3Status = KSolverStatus.SAT)
        }
        assertEquals("Z3 answered SAT, but the benchmark expects UNSAT", error.message)
    }

    @Test
    fun z3UnknownKeepsTheBenchmarkStatus() {
        val status = crossCheckWithZ3(benchmarkStatus = KSolverStatus.UNSAT, z3Status = KSolverStatus.UNKNOWN)
        assertEquals(KSolverStatus.UNSAT, status)
    }

    @Test
    fun outOfBoundsBenchmarkExpectsZ3StatusFromNonCvc5Solvers() {
        val status = seqBenchmarkExpectedStatus(
            benchmarkStatus = KSolverStatus.UNSAT,
            z3Status = KSolverStatus.SAT,
            outOfBoundsSemantics = true,
            solverFollowsCvc5 = false,
        )
        assertEquals(KSolverStatus.SAT, status)
    }

    @Test
    fun outOfBoundsBenchmarkExpectsBenchmarkStatusFromCvc5() {
        val status = seqBenchmarkExpectedStatus(
            benchmarkStatus = KSolverStatus.UNSAT,
            z3Status = KSolverStatus.SAT,
            outOfBoundsSemantics = true,
            solverFollowsCvc5 = true,
        )
        assertEquals(KSolverStatus.UNSAT, status)
    }

    @Test
    fun ordinarySeqBenchmarkStillFailsWhenZ3Contradicts() {
        assertFailsWith<AssertionError> {
            seqBenchmarkExpectedStatus(
                benchmarkStatus = KSolverStatus.UNSAT,
                z3Status = KSolverStatus.SAT,
                outOfBoundsSemantics = false,
                solverFollowsCvc5 = true,
            )
        }
    }
}
