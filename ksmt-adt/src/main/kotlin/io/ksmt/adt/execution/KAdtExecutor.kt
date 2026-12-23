package io.ksmt.adt.execution

import io.ksmt.adt.contract.KAdtDeadline
import io.ksmt.adt.contract.KAdtEncodingLimit
import io.ksmt.adt.contract.KAdtModelValidation
import io.ksmt.adt.contract.KAdtUnknownReason
import io.ksmt.adt.encoding.Formula
import io.ksmt.adt.encoding.KAdtEncodingResult
import io.ksmt.adt.encoding.KAdtEncodingStrategy
import io.ksmt.adt.ir.KAdtRoot
import io.ksmt.adt.ir.KFiniteAdtProblem
import io.ksmt.adt.ir.KRootRole
import io.ksmt.adt.model.KAdtPublicModel
import io.ksmt.solver.KAdtSolverOptions
import io.ksmt.solver.KModel
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverStatus
import kotlin.time.Duration

internal sealed interface KAdtOutcome {
    object NotApplicable : KAdtOutcome
    class Sat(val model: KModel) : KAdtOutcome
    class Unsat(val core: List<KAdtRoot>) : KAdtOutcome
    class Unknown(val reason: String) : KAdtOutcome
}

internal class KAdtExecutor(
    private val maxRefinements: UInt = KAdtSolverOptions.DEFAULT_MAX_REFINEMENTS
) {
    fun executeScoped(
        problem: KFiniteAdtProblem,
        strategy: KAdtEncodingStrategy,
        solver: KSolver<*>,
        deadline: KAdtDeadline,
        interrupted: () -> Boolean
    ): KAdtOutcome = Execution(problem, solver, deadline, interrupted).run(strategy)

    private inner class Execution(
        private val problem: KFiniteAdtProblem,
        private val solver: KSolver<*>,
        private val deadline: KAdtDeadline,
        private val interrupted: () -> Boolean
    ) {
        private val markers = linkedMapOf<Formula, KAdtRoot>()

        fun run(strategy: KAdtEncodingStrategy): KAdtOutcome {
            val encoded = guarded({ return it }) { strategy.encode(problem) { stopped() != null } }
            stopped()?.let { return it }
            val plan = encoded as? KAdtEncodingResult.Plan ?: return KAdtOutcome.NotApplicable
            solver.push()
            return try {
                guarded({ it }) { execute(plan) }
            } finally {
                solver.pop()
            }
        }

        private inline fun <T> guarded(onFailure: (KAdtOutcome.Unknown) -> T, block: () -> T): T = try {
            block()
        } catch (_: KAdtEncodingLimit) {
            onFailure(KAdtOutcome.Unknown(KAdtUnknownReason.ENCODING_BUDGET))
        } catch (_: RuntimeException) {
            onFailure(KAdtOutcome.Unknown(KAdtUnknownReason.INTERNAL_ERROR))
        }

        private fun stopped(): KAdtOutcome.Unknown? = when {
            interrupted() -> KAdtOutcome.Unknown(KAdtUnknownReason.INTERRUPTED)
            deadline.isExpired() -> KAdtOutcome.Unknown(KAdtUnknownReason.TIMEOUT)
            else -> null
        }

        private fun execute(plan: KAdtEncodingResult.Plan): KAdtOutcome {
            solver.assert(plan.constraints)
            stopped()?.let { return it }
            solver.assert(problem.roots.map { markedRoot(it, plan.roots.getValue(it.id)) })
            stopped()?.let { return it }
            check()?.let { return it }
            return when (plan) {
                is KAdtEncodingResult.Ground -> refine(plan, solver.model())
                is KAdtEncodingResult.Encoded -> solver.model().use { materialize(plan, it) }
            }
        }

        private fun markedRoot(root: KAdtRoot, translated: Formula): Formula {
            if (root.role == KRootRole.ASSERTION) return translated
            val marker = problem.ctx.mkFreshConst("root", problem.ctx.boolSort)
            markers[marker] = root
            return problem.ctx.mkImplies(marker, translated)
        }

        /** Returns null when the backend has a candidate model. */
        private fun check(): KAdtOutcome? {
            val budget = deadline.backendBudget()
            if (budget <= Duration.ZERO) return KAdtOutcome.Unknown(KAdtUnknownReason.TIMEOUT)
            val started = System.nanoTime()
            val status = solver.checkWithAssumptions(markers.keys.toList(), budget)
            stopped()?.let { return it }
            return when (status) {
                KSolverStatus.SAT -> null
                KSolverStatus.UNSAT -> KAdtOutcome.Unsat(solver.unsatCore().mapNotNull { markers[it] })
                KSolverStatus.UNKNOWN -> {
                    val timeout = System.nanoTime() - started >= budget.inWholeNanoseconds
                    KAdtOutcome.Unknown(if (timeout) KAdtUnknownReason.TIMEOUT else KAdtUnknownReason.BACKEND_UNKNOWN)
                }
            }
        }

        private fun refine(plan: KAdtEncodingResult.Ground, initial: KModel): KAdtOutcome {
            val seen = hashSetOf<Formula>()
            var candidate = initial
            var refinements = 0u
            while (true) {
                val lemmas = when (val validation = validate(plan, candidate)) {
                    is KAdtModelValidation.Valid -> return KAdtOutcome.Sat(validation.model)
                    is KAdtModelValidation.Incomplete -> return KAdtOutcome.Unknown(validation.reason)
                    is KAdtModelValidation.Refine -> validation.lemmas.map { it.loweredExpr }.filter(seen::add)
                }
                if (lemmas.isEmpty()) return KAdtOutcome.Unknown(KAdtUnknownReason.MODEL_INCOMPLETE)
                if (refinements++ >= maxRefinements) return KAdtOutcome.Unknown(KAdtUnknownReason.REFINEMENT_BUDGET)
                solver.assert(lemmas)
                stopped()?.let { return it }
                check()?.let { return it }
                candidate = solver.model()
            }
        }

        private fun validate(plan: KAdtEncodingResult.Ground, candidate: KModel): KAdtModelValidation {
            var accepted: KModel? = null
            try {
                val (assumptions, assertions) = problem.roots.partition { it.role == KRootRole.ASSUMPTION }
                val validation = plan.validator.validate(
                    candidate, assertions.map { it.formula }, assumptions.map { it.formula }
                ) { stopped() != null }
                accepted = (validation as? KAdtModelValidation.Valid)?.model
                return validation
            } finally {
                if (accepted !== candidate) candidate.close()
            }
        }

        private fun materialize(plan: KAdtEncodingResult.Encoded, base: KModel): KAdtOutcome {
            val parts = plan.decode(base) ?: return KAdtOutcome.Unknown(KAdtUnknownReason.MODEL_INCOMPLETE)
            val model = KAdtPublicModel(problem.ctx, parts.interpretations, parts.universes)
            for (root in problem.roots) {
                stopped()?.let { return it }
                if (model.eval(root.formula, isComplete = false) != problem.ctx.trueExpr) {
                    return KAdtOutcome.Unknown(KAdtUnknownReason.MODEL_INCOMPLETE)
                }
            }
            return KAdtOutcome.Sat(model)
        }
    }
}
