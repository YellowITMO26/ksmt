package io.ksmt.solver

class KSolverUnsupportedFeatureException(
    message: String,
    val feature: KAdtFeature? = null,
    val reason: KAdtFeatureReason? = null
) : KSolverException(message)
