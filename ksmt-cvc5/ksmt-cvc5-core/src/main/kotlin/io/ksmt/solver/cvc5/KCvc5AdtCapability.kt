package io.ksmt.solver.cvc5

import io.ksmt.solver.KAdtCapability
import io.ksmt.solver.KAdtFeature
import io.ksmt.solver.KAdtSupportKind

val KCvc5AdtCapability: KAdtCapability = KAdtCapability(
    solver = KCvc5Solver::class,
    supportKind = KAdtSupportKind.Native,
    supportedFeatures = KAdtFeature.values().toSet(),
    notes = "native datatypes; parametric datatypes declared outside of KSMT are limited"
)
