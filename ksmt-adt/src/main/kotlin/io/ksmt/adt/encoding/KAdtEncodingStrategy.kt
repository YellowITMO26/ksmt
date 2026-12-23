package io.ksmt.adt.encoding

import io.ksmt.adt.contract.KAdtModelValidator
import io.ksmt.adt.ir.KFiniteAdtProblem
import io.ksmt.expr.KExpr
import io.ksmt.expr.KUninterpretedSortValue
import io.ksmt.solver.KModel
import io.ksmt.solver.model.KFuncInterp
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KUninterpretedSort

internal typealias Formula = KExpr<KBoolSort>
internal typealias Observations = Map<KExpr<*>, KExpr<*>>

/**
 * Translates a problem to the backend theories, or returns [KAdtEncodingResult.NotApplicable]
 * to let the next strategy try. When cancelled, any result may be returned: it is discarded.
 */
internal fun interface KAdtEncodingStrategy {
    fun encode(problem: KFiniteAdtProblem, cancelled: () -> Boolean): KAdtEncodingResult
}

internal sealed interface KAdtEncodingResult {
    object NotApplicable : KAdtEncodingResult

    sealed interface Plan : KAdtEncodingResult {
        val constraints: List<Formula>
        val roots: Map<Int, Formula>
    }

    class Encoded(
        override val constraints: List<Formula>,
        override val roots: Map<Int, Formula>,
        val decode: (KModel) -> KAdtModelParts?
    ) : Plan

    class Ground(
        override val constraints: List<Formula>,
        override val roots: Map<Int, Formula>,
        val validator: KAdtModelValidator
    ) : Plan
}

internal class KAdtModelParts(
    val interpretations: List<KFuncInterp<*>>,
    val universes: Map<KUninterpretedSort, Set<KUninterpretedSortValue>> = emptyMap()
)
