package io.ksmt.adt.encoding

import io.ksmt.adt.contract.KAdtModelValidation
import io.ksmt.adt.contract.KAdtModelValidator
import io.ksmt.adt.ir.KFiniteAdtProblem
import io.ksmt.adt.model.KUnsupportedModel
import io.ksmt.solver.KModel
import io.ksmt.solver.KSolverUnsupportedFeatureException
import io.ksmt.sort.adt.KAdtSort

/** Problems without ADT terms are solved by the backend as is. */
internal class KPassThroughStrategy : KAdtEncodingStrategy {
    override fun encode(problem: KFiniteAdtProblem, cancelled: () -> Boolean): KAdtEncodingResult {
        if (problem.terms.any { it.sort is KAdtSort }) return KAdtEncodingResult.NotApplicable
        return KAdtEncodingResult.Ground(
            emptyList(),
            problem.roots.associate { it.id to it.formula },
            KAdtModelValidator { model, _, _, _ -> KAdtModelValidation.Valid(detach(model)) }
        )
    }

    private fun detach(model: KModel): KModel = try {
        model.detach()
    } catch (ex: KSolverUnsupportedFeatureException) {
        KUnsupportedModel(ex)
    }
}
