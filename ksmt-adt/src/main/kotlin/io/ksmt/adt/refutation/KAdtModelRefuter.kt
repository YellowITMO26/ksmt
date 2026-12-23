package io.ksmt.adt.refutation

import io.ksmt.adt.cegar.KAdtLemma
import io.ksmt.expr.KExpr
import io.ksmt.solver.KModel
import io.ksmt.sort.KBoolSort

internal sealed interface KAdtVerdict {
    object Satisfied : KAdtVerdict
    class Violated(val formula: KExpr<KBoolSort>) : KAdtVerdict
    class Unreconstructed(val reason: String) : KAdtVerdict
    object Undecided : KAdtVerdict
    object Unavailable : KAdtVerdict
}

internal class KAdtCandidate(
    val model: KModel,
    val formulas: List<KExpr<KBoolSort>>,
    val verdict: KAdtVerdict
)

/**
 * Independent method of excluding a candidate backend model.
 *
 * Lemmas are asserted unconditionally, so each one must be valid in the ADT theory
 * and must not depend on the formulas of the problem.
 * An empty result means no objections, `null` means that the model can't be accepted as is.
 */
internal fun interface KAdtModelRefuter {
    fun refute(candidate: KAdtCandidate): List<KAdtLemma>?
}

/** Builds a model of the formulas when the candidate itself can't be exported. */
internal fun interface KAdtModelRepair {
    fun repair(model: KModel, formulas: List<KExpr<KBoolSort>>, cancelled: () -> Boolean): KModel?
}
