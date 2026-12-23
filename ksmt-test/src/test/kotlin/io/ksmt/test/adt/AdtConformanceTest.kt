package io.ksmt.test.adt

import io.ksmt.KContext
import io.ksmt.solver.KAdtSolverOptions
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.runner.KSolverRunnerManager
import java.io.File
import kotlin.reflect.KClass

abstract class AdtConformanceTest {
    abstract val solverClass: KClass<out KSolver<*>>

    private val solverColumn: String by lazy {
        when (solverClass.simpleName) {
            "KZ3Solver" -> "Z3"
            "KCvc5Solver" -> "cvc5"
            "KYicesSolver" -> "Yices2"
            "KBitwuzlaSolver" -> "Bitwuzla"
            else -> error("Unsupported solver class: ${solverClass.simpleName}")
        }
    }

    private val goldenRows: Map<String, Map<String, String>> by lazy {
        val lines = File("testData/adt/golden.csv").readLines()
        val header = lines.first().split(',').map { it.trim() }
        lines.drop(1)
            .filter { it.isNotBlank() }
            .associate { line ->
                val values = line.split(',').map { it.trim() }
                values[0] to header.drop(1).zip(values.drop(1)).toMap()
            }
    }

    protected fun expectedStatus(case: String): KSolverStatus =
        when (val status = goldenRows.getValue(case).getValue(solverColumn)) {
            "SAT" -> KSolverStatus.SAT
            "UNSAT" -> KSolverStatus.UNSAT
            "UNKNOWN" -> KSolverStatus.UNKNOWN
            else -> error("Unexpected golden status: $status for case $case")
        }

    protected fun expectUnsupported(case: String): Boolean =
        goldenRows.getValue(case).getValue(solverColumn) == "UNSUPPORTED"

    protected fun context(): KContext =
        KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY)

    @Suppress("UNCHECKED_CAST")
    protected fun withSolver(
        ctx: KContext,
        options: KAdtSolverOptions = KAdtSolverOptions.Default,
        body: (KSolver<KSolverConfiguration>) -> Unit
    ) {
        KSolverRunnerManager(workerPoolSize = 1).use { manager ->
            val solver = manager.createSolver(
                ctx,
                solverClass as KClass<out KSolver<KSolverConfiguration>>,
                options
            )
            solver.use(body)
        }
    }
}
