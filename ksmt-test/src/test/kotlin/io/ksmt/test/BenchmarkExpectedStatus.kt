package io.ksmt.test

import io.ksmt.solver.KSolverStatus
import kotlin.test.fail

/**
 * Expected status written in an SMT-LIB benchmark, or null if the benchmark has none.
 * The first `; EXPECT: <status>` comment (cvc5 regression style) is preferred over `(set-info :status <status>)`.
 * If that comment expects something other than a status (e.g. an error), the benchmark has no expected status.
 * */
fun benchmarkExpectedStatus(benchmark: String): KSolverStatus? {
    val status = EXPECT_COMMENT.find(benchmark) ?: STATUS_INFO.find(benchmark) ?: return null
    return parseStatus(status.groupValues[1])
}

/**
 * Status a solver must answer on a benchmark with the [benchmarkStatus] written in it.
 * Z3 ([z3Status]) is a cross-check: a definite answer that contradicts the benchmark fails.
 * */
fun crossCheckWithZ3(benchmarkStatus: KSolverStatus, z3Status: KSolverStatus): KSolverStatus {
    if (z3Status != KSolverStatus.UNKNOWN && z3Status != benchmarkStatus) {
        fail("Z3 answered $z3Status, but the benchmark expects $benchmarkStatus")
    }
    return benchmarkStatus
}

/**
 * Status a solver must answer on a sequence benchmark.
 * The expected status of an [outOfBoundsSemantics] benchmark relies on how cvc5 interprets underspecified
 * applications, so it applies only to solvers that [solverFollowsCvc5]; other solvers must match Z3.
 * */
fun seqBenchmarkExpectedStatus(
    benchmarkStatus: KSolverStatus,
    z3Status: KSolverStatus,
    outOfBoundsSemantics: Boolean,
    solverFollowsCvc5: Boolean,
): KSolverStatus = when {
    !outOfBoundsSemantics -> crossCheckWithZ3(benchmarkStatus, z3Status)
    solverFollowsCvc5 -> benchmarkStatus
    else -> z3Status
}

private fun parseStatus(status: String): KSolverStatus? = when (status) {
    "sat" -> KSolverStatus.SAT
    "unsat" -> KSolverStatus.UNSAT
    "unknown" -> KSolverStatus.UNKNOWN
    else -> null
}

private val EXPECT_COMMENT = Regex("""^\s*;\s*EXPECT:\s*(\S+)""", RegexOption.MULTILINE)
private val STATUS_INFO = Regex("""\(\s*set-info\s+:status\s+(\w+)\s*\)""")
