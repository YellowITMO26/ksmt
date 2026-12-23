package io.ksmt.adt.contract

import io.ksmt.adt.cegar.KAdtLemma
import io.ksmt.expr.KExpr
import io.ksmt.solver.KModel
import io.ksmt.sort.KBoolSort

internal sealed interface KAdtModelValidation {
    class Valid(val model: KModel) : KAdtModelValidation
    class Refine(val lemmas: List<KAdtLemma>) : KAdtModelValidation
    class Incomplete(val reason: String = KAdtUnknownReason.MODEL_INCOMPLETE) : KAdtModelValidation
}

internal fun interface KAdtModelValidator {
    fun validate(
        model: KModel,
        assertions: List<KExpr<KBoolSort>>,
        assumptions: List<KExpr<KBoolSort>>,
        cancelled: () -> Boolean
    ): KAdtModelValidation
}
