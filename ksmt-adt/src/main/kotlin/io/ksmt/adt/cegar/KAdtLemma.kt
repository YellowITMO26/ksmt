package io.ksmt.adt.cegar

import io.ksmt.expr.KExpr
import io.ksmt.sort.KBoolSort

internal enum class KAdtLemmaKind {
    Exhaustiveness,
    ConstructorSplit,
    TesterDisjointness,
    GroundConstructor,
    Injectivity,
    ConstructorClash,
    UpdateField,
    Acyclicity
}

internal data class KAdtLemma(
    val expr: KExpr<KBoolSort>,
    val loweredExpr: KExpr<KBoolSort>,
    val kind: KAdtLemmaKind
)
