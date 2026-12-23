package io.ksmt.adt.execution

import io.ksmt.adt.contract.KAdtDeadline
import io.ksmt.adt.encoding.KAdtEncodingStrategy
import io.ksmt.adt.ir.KFiniteAdtProblem
import io.ksmt.solver.KAdtSolverOptions
import io.ksmt.solver.KSolver
import kotlin.time.Duration

internal class KAdtTestExecutor(
    maxRefinements: UInt = KAdtSolverOptions.DEFAULT_MAX_REFINEMENTS,
    private val freshSolver: () -> KSolver<*>
) {
    private val executor = KAdtExecutor(maxRefinements)

    fun execute(
        problem: KFiniteAdtProblem,
        strategy: KAdtEncodingStrategy,
        timeout: Duration = Duration.INFINITE,
        totalBudget: Duration = Duration.INFINITE
    ): KAdtOutcome = freshSolver().use { solver ->
        executor.executeScoped(problem, strategy, solver, KAdtDeadline(timeout, totalBudget)) { false }
    }
}
