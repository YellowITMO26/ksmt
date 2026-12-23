package io.ksmt.solver.runner

import io.ksmt.runner.generated.models.SolverType
import io.ksmt.solver.KAdtSolverOptions

internal data class KSolverRunnerSpec(
    val solverType: SolverType,
    val customSolverInfo: KSolverRunnerManager.CustomSolverInfo? = null,
    val adtOptions: KAdtSolverOptions = KAdtSolverOptions.Default
)
