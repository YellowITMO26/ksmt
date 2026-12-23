package io.ksmt.solver.bitwuzla

import io.ksmt.solver.KAdtCapability
import io.ksmt.solver.KAdtFeature
import io.ksmt.solver.KAdtPortableFeatures
import io.ksmt.solver.KAdtSupportKind

val KBitwuzlaAdtCapability: KAdtCapability = KAdtCapability(
    solver = KBitwuzlaSolver::class,
    supportKind = KAdtSupportKind.Refined,
    supportedFeatures = KAdtPortableFeatures + setOf(
        KAdtFeature.FieldFp
    ),
    notes = "refined ADT; floating-point fields supported, no Int/Real or array fields " +
            "(bitwuzla has no functions with arrays in range); " +
            "uninterpreted sorts are emulated with BV32; " +
            "explicit values are Int-indexed, so more than 2^32 distinct " +
            "domain values cannot be expressed in the ground QF fragment"
)
