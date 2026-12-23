package io.ksmt.solver.yices

import io.ksmt.solver.KAdtCapability
import io.ksmt.solver.KAdtFeature
import io.ksmt.solver.KAdtPortableFeatures
import io.ksmt.solver.KAdtSupportKind

val KYicesAdtCapability: KAdtCapability = KAdtCapability(
    solver = KYicesSolver::class,
    supportKind = KAdtSupportKind.Refined,
    supportedFeatures = KAdtPortableFeatures + setOf(
        KAdtFeature.FieldInt,
        KAdtFeature.FieldReal,
        KAdtFeature.FieldArray
    ),
    notes = "refined ADT; portable fragment F0 and bounded recursive fragment F1, " +
            "plus Int, Real and array fields (Yices core theories); floating-point fields require ksmt-symfpu"
)
