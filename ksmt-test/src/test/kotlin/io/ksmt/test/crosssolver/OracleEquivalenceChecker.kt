package io.ksmt.test.crosssolver

import io.ksmt.KContext
import io.ksmt.expr.KExpr
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.KSolverUnsupportedFeatureException
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KSort
import kotlin.test.assertTrue
import kotlin.time.Duration

/**
 * How the oracle compares two expressions.
 *
 * [mayBeEqual] must be satisfiable for equivalent expressions,
 * [differ] must be unsatisfiable for equivalent expressions.
 * */
interface EquivalenceEncoding {
    fun <T : KSort> KContext.mayBeEqual(expected: KExpr<T>, actual: KExpr<T>): KExpr<KBoolSort>
    fun <T : KSort> KContext.differ(expected: KExpr<T>, actual: KExpr<T>): KExpr<KBoolSort>

    /**
     * Compare expressions with plain (dis)equality.
     * */
    object Plain : EquivalenceEncoding {
        override fun <T : KSort> KContext.mayBeEqual(expected: KExpr<T>, actual: KExpr<T>): KExpr<KBoolSort> =
            expected eq actual

        override fun <T : KSort> KContext.differ(expected: KExpr<T>, actual: KExpr<T>): KExpr<KBoolSort> =
            expected neq actual
    }
}

/**
 * Checks, with the help of an [oracle] solver, that processed expressions are equivalent to the originals.
 * Results are accumulated in [stats]; call [CrossSolverStats.assertNoFailures] to fail the test.
 * */
class OracleEquivalenceChecker(
    private val ctx: KContext,
    private val oracle: KSolver<*>,
    private val checkTimeout: Duration,
    private val encoding: EquivalenceEncoding = EquivalenceEncoding.Plain
) {
    val stats = CrossSolverStats()

    /**
     * Run [process] on each sample and check the result against the sample.
     * Unsupported features are ignored, other exceptions are reported as failures.
     * */
    inline fun runSamples(samples: List<KExpr<KSort>>, process: (KExpr<KSort>) -> KExpr<KSort>) {
        for (expr in samples) {
            stats.start()
            try {
                val processed = process(expr)
                checkEquivalent(expr, processed)
            } catch (ex: KSolverUnsupportedFeatureException) {
                stats.ignore(ex)
            } catch (@Suppress("TooGenericExceptionCaught") ex: Throwable) {
                stats.fail(ex)
            }
        }
    }

    fun <T : KSort> checkEquivalent(expected: KExpr<T>, actual: KExpr<T>) {
        if (expected == actual) {
            stats.passedFast()
            return
        }

        val satIsPossiblePassed = scoped {
            oracle.assert(with(encoding) { ctx.mayBeEqual(expected, actual) })
            checkSatAndReport(expected, actual, KSolverStatus.SAT, "SAT is possible")
        }

        val expressionEqualityPassed = scoped {
            oracle.assert(with(encoding) { ctx.differ(expected, actual) })

            checkSatAndReport(expected, actual, KSolverStatus.UNSAT, "Expressions equal") {
                val model = oracle.model()
                val actualValue = model.eval(actual, isComplete = false)
                val expectedValue = model.eval(expected, isComplete = false)

                if (expectedValue == actualValue) {
                    stats.ignore(expected, actual, "Expressions equal: check incorrect")
                    return@scoped false
                }
            }
        }

        if (satIsPossiblePassed && expressionEqualityPassed) {
            stats.passed()
        }
    }

    private inline fun checkSatAndReport(
        expected: KExpr<*>,
        actual: KExpr<*>,
        expectedStatus: KSolverStatus,
        prefix: String,
        onFailure: () -> Unit = {}
    ): Boolean = when (oracle.check(checkTimeout)) {
        expectedStatus -> true
        KSolverStatus.UNKNOWN -> {
            stats.ignore(expected, actual, "$prefix: ${oracle.reasonOfUnknown()}")
            false
        }

        else -> {
            onFailure()
            stats.fail(expected, actual, prefix)
            false
        }
    }

    private inline fun <T> scoped(block: () -> T): T {
        oracle.push()
        try {
            return block()
        } finally {
            oracle.pop()
        }
    }
}

class CrossSolverStats {
    data class TestCase(
        val id: Int,
        val message: String,
        val expected: KExpr<*>?,
        val actual: KExpr<*>?
    )

    var total: Int = 0
        private set
    var passed: Int = 0
        private set
    var passedFast: Int = 0
        private set
    var testId: Int = 0
        private set

    private val ignoredCases = mutableListOf<TestCase>()
    private val failedCases = mutableListOf<TestCase>()

    val ignored: List<TestCase> get() = ignoredCases
    val failed: List<TestCase> get() = failedCases

    fun start() {
        testId = total++
    }

    fun passed() {
        passed++
    }

    fun passedFast() {
        passedFast++
        passed()
    }

    fun ignore(expected: KExpr<*>, actual: KExpr<*>, message: String) {
        System.err.println("IGNORED $testId: $message")
        ignoredCases += TestCase(testId, message, expected, actual)
    }

    fun fail(expected: KExpr<*>, actual: KExpr<*>, message: String) {
        System.err.println("FAILED $testId: $message")
        failedCases += TestCase(testId, message, expected, actual)
    }

    fun fail(ex: Throwable) {
        System.err.println("FAILED $testId: $ex")
        failedCases += TestCase(testId, message = "$ex", expected = null, actual = null)
    }

    fun ignore(ex: Throwable) {
        System.err.println("IGNORED $testId: $ex")
        ignoredCases += TestCase(testId, message = "$ex", expected = null, actual = null)
    }

    /**
     * Print a summary and fail if any sample failed, or if any sample was ignored unless [allowIgnored] is set.
     * */
    fun assertNoFailures(allowIgnored: Boolean = true) {
        val summary = listOf(
            "total=$total",
            "failed=${failed.size}",
            "ignored=${ignored.size}",
            "passed=$passed",
            "passedFast=$passedFast"
        )
        System.err.println("STATS: $summary")

        assertTrue(failed.isEmpty(), "Some tests failed: ${failed.map { it.id to it.message }}")
        assertTrue(allowIgnored || ignored.isEmpty(), "Unexpected ignored samples: $ignored")
    }
}
