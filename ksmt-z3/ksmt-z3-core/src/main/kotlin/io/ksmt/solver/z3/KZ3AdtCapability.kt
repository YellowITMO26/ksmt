package io.ksmt.solver.z3

import io.ksmt.solver.KAdtCapability
import io.ksmt.solver.KAdtFeature
import io.ksmt.solver.KAdtSupportKind

val KZ3AdtCapability: KAdtCapability = KAdtCapability(
    solver = KZ3Solver::class,
    supportKind = KAdtSupportKind.Native,
    supportedFeatures = KAdtFeature.values().toSet(),
    notes = "native datatypes"
)
