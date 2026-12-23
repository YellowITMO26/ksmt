package io.ksmt.solver

enum class KAdtFeature {
    Constructor,
    Tester,
    Selector,
    UpdateField,
    Equality,
    Recursive,
    MutualRecursive,
    Parametric,
    FieldBool,
    FieldBv,
    FieldInt,
    FieldReal,
    FieldFp,
    FieldArray,
    FieldUninterpreted,
    Quantified
}

enum class KAdtFeatureReason {
    UnsupportedByBackend,
    RefinementRequired,
    BudgetExceeded,
    CapabilityNotProvided
}

val KAdtPortableFeatures: Set<KAdtFeature> = setOf(
    KAdtFeature.Constructor,
    KAdtFeature.Tester,
    KAdtFeature.Selector,
    KAdtFeature.UpdateField,
    KAdtFeature.Equality,
    KAdtFeature.Recursive,
    KAdtFeature.MutualRecursive,
    KAdtFeature.Parametric,
    KAdtFeature.FieldBool,
    KAdtFeature.FieldBv,
    KAdtFeature.FieldUninterpreted
)
