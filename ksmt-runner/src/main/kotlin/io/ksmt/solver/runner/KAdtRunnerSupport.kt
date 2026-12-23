package io.ksmt.solver.runner

import io.ksmt.KContext
import io.ksmt.adt.transform.KAdtFormulaAnalyzer
import io.ksmt.expr.KExpr
import io.ksmt.runner.generated.adtCapability
import io.ksmt.runner.generated.models.SolverConfiguration
import io.ksmt.solver.KAdtFeatureReason
import io.ksmt.solver.KAdtSupportKind
import io.ksmt.solver.KTheory
import io.ksmt.solver.KSolverUnsupportedFeatureException
import io.ksmt.sort.KBoolSort

internal class KAdtRunnerSupport(
    ctx: KContext,
    private val spec: KSolverRunnerSpec
) {
    private val formulaAnalyzer = KAdtFormulaAnalyzer(ctx)
    private val capability = spec.customSolverInfo?.adtCapability ?: spec.solverType.adtCapability

    fun preflight(exprs: List<KExpr<KBoolSort>>) {
        val features = formulaAnalyzer.analyze(exprs)
        if (features.isEmpty()) return
        val capability = capability ?: throw KSolverUnsupportedFeatureException(
            "Custom solver has no declared ADT capability",
            features.first(),
            KAdtFeatureReason.CapabilityNotProvided
        )
        capability.requireSupported(features)
    }

    fun prepareConfiguration(config: SolverConfiguration): SolverConfiguration {
        if (capability?.supportKind != KAdtSupportKind.Refined) return config
        return config.copy(
            theories = config.theories?.copy(
                theories = config.theories?.theories?.filterNot { it == KTheory.DT.name }
            )
        )
    }
}
