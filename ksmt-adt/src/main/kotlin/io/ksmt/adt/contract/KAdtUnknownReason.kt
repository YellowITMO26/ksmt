package io.ksmt.adt.contract

/** Stable reason strings reported by `KSolver.reasonOfUnknown` for ADT solving. */
object KAdtUnknownReason {
    const val TIMEOUT = "adt:timeout"
    const val REFINEMENT_BUDGET = "adt:refinement-budget"
    const val ENCODING_BUDGET = "adt:encoding-budget"
    const val MODEL_INCOMPLETE = "adt:model-incomplete"
    const val INTERNAL_ERROR = "adt:internal-error"
    const val BACKEND_UNKNOWN = "adt:backend-unknown"
    const val INTERRUPTED = "adt:interrupted"
    const val NOT_APPLICABLE = "adt:not-applicable"
}
