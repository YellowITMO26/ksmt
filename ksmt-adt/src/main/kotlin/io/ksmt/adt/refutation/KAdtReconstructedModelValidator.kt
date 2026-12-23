package io.ksmt.adt.refutation

import io.ksmt.KContext
import io.ksmt.adt.cegar.KAdtAxiomGenerator
import io.ksmt.adt.cegar.KAdtLemma
import io.ksmt.adt.contract.KAdtModelValidation
import io.ksmt.adt.contract.KAdtModelValidator
import io.ksmt.adt.model.KAdtGroundModelSnapshot
import io.ksmt.adt.model.KAdtGroundWitness
import io.ksmt.adt.model.KAdtModel
import io.ksmt.adt.transform.KAdtToCoreTransformer
import io.ksmt.decl.KDecl
import io.ksmt.expr.KExpr
import io.ksmt.solver.KAdtSolverOptions
import io.ksmt.solver.KModel
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KSort
import io.ksmt.utils.uncheckedCast

internal class KAdtReconstructedModelValidator(
    private val ctx: KContext,
    private val transformer: KAdtToCoreTransformer,
    private val maxValues: Int = KAdtSolverOptions.DEFAULT_MAX_ADT_VALUES.toInt()
) : KAdtModelValidator {
    private val generator = KAdtAxiomGenerator(ctx, transformer)

    private val refuters = listOf(
        KAdtAxiomRefuter(generator),
        KAdtCongruenceRefuter(generator, maxValues)
    )

    private val snapshot = KAdtModelRepair { model, formulas, _ ->
        KAdtGroundModelSnapshot(ctx, model, transformer, maxValues).capture(formulas)
    }
    private val witness = KAdtModelRepair { _, formulas, cancelled ->
        KAdtGroundWitness(ctx, maxValues, cancelled).find(formulas)
    }
    private val repairs = listOf(snapshot, witness)

    // Applied to the candidates that are neither refuted nor repaired.
    private val fallbackRefuters = listOf(KAdtCycleRefuter(ctx, transformer, maxValues))

    private var refinementHappened = false
    private var witnessTried = false

    override fun validate(
        model: KModel,
        assertions: List<KExpr<KBoolSort>>,
        assumptions: List<KExpr<KBoolSort>>,
        cancelled: () -> Boolean
    ): KAdtModelValidation {
        val formulas = assertions + assumptions
        val result = earlyWitness(model, formulas, cancelled) ?: validateCandidate(model, formulas, cancelled)
        refinementHappened = refinementHappened || result is KAdtModelValidation.Refine
        return result
    }

    private fun earlyWitness(
        model: KModel,
        formulas: List<KExpr<KBoolSort>>,
        cancelled: () -> Boolean
    ): KAdtModelValidation? {
        if (!refinementHappened || witnessTried) return null
        witnessTried = true
        return witness.repair(model, formulas, cancelled)?.let { KAdtModelValidation.Valid(it) }
    }

    private fun validateCandidate(
        model: KModel,
        formulas: List<KExpr<KBoolSort>>,
        cancelled: () -> Boolean
    ): KAdtModelValidation {
        val detached = attempt { model.detach() }
        val reconstructed = detached?.let { KAdtModel(ctx, it, transformer, maxValues) }
        val verdict = reconstructed?.let { attempt { judge(it, formulas) } } ?: KAdtVerdict.Unavailable
        val observed = detached?.takeUnless { verdict is KAdtVerdict.Unavailable } ?: model
        val candidate = KAdtCandidate(observed, formulas, verdict)

        val result = refineOrAccept(candidate, reconstructed)
            ?: repair(model, candidate, cancelled)
            ?: refine(fallbackRefuters.map { attempt { it.refute(candidate) } })
            ?: incomplete(verdict)
        if (reconstructed != null && (result as? KAdtModelValidation.Valid)?.model !== reconstructed) {
            reconstructed.close()
        }
        return result
    }

    private fun incomplete(verdict: KAdtVerdict): KAdtModelValidation =
        if (verdict is KAdtVerdict.Unreconstructed) {
            KAdtModelValidation.Incomplete(verdict.reason)
        } else {
            KAdtModelValidation.Incomplete()
        }

    private fun judge(model: KAdtModel, formulas: List<KExpr<KBoolSort>>): KAdtVerdict {
        for (formula in formulas) {
            when (model.tryEval(formula, isComplete = false)) {
                ctx.trueExpr -> continue
                ctx.falseExpr -> return KAdtVerdict.Violated(formula)
                null -> return KAdtVerdict.Unreconstructed(model.reconstructionFailureReason)
                else -> return KAdtVerdict.Undecided
            }
        }
        return KAdtVerdict.Satisfied
    }

    private fun refineOrAccept(candidate: KAdtCandidate, reconstructed: KAdtModel?): KAdtModelValidation? {
        val refutations = refuters.map { attempt { it.refute(candidate) } }
        refine(refutations)?.let { return it }
        if (candidate.verdict !is KAdtVerdict.Satisfied || null in refutations) return null
        return reconstructed?.takeIf(::isExportable)?.let { KAdtModelValidation.Valid(it) }
    }

    private fun refine(refutations: List<List<KAdtLemma>?>): KAdtModelValidation? =
        refutations.flatMap { it.orEmpty() }.takeIf { it.isNotEmpty() }?.let { KAdtModelValidation.Refine(it) }

    private fun repair(
        model: KModel,
        candidate: KAdtCandidate,
        cancelled: () -> Boolean
    ): KAdtModelValidation? = when (candidate.verdict) {
        is KAdtVerdict.Satisfied, is KAdtVerdict.Unavailable ->
            repairs.firstNotNullOfOrNull { attempt { it.repair(model, candidate.formulas, cancelled) } }
                ?.let { KAdtModelValidation.Valid(it) }
        else -> null
    }

    private fun isExportable(model: KModel): Boolean = attempt {
        model.declarations.all { decl ->
            model.interpretation(decl.uncheckedCast<KDecl<*>, KDecl<KSort>>()) != null
        }
    } ?: false

    // Backend models may fail on internal functions; such a candidate is handled as unavailable.
    private inline fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (_: RuntimeException) {
        null
    }
}
