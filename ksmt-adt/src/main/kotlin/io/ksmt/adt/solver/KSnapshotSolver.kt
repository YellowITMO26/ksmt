package io.ksmt.adt.solver

import io.ksmt.KContext
import io.ksmt.adt.contract.KAdtDeadline
import io.ksmt.adt.contract.KAdtUnknownReason
import io.ksmt.adt.encoding.Formula
import io.ksmt.adt.encoding.KAdtEncodingStrategy
import io.ksmt.adt.encoding.KBinaryEnumStrategy
import io.ksmt.adt.encoding.KGroundEufAdtStrategy
import io.ksmt.adt.encoding.KPassThroughStrategy
import io.ksmt.adt.encoding.KStructuralAdtStrategy
import io.ksmt.adt.execution.KAdtExecutor
import io.ksmt.adt.execution.KAdtOutcome
import io.ksmt.adt.ir.KFiniteAdtProblem
import io.ksmt.adt.transform.KAdtFormulaAnalyzer
import io.ksmt.solver.KAdtSolverOptions
import io.ksmt.solver.KModel
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration
import io.ksmt.solver.KSolverStatus
import io.ksmt.sort.adt.KAdtSort
import kotlin.time.Duration

/** Finite specializations first; the first applicable strategy within its encoding budget decides. */
internal fun adtStrategies(options: KAdtSolverOptions): List<KAdtEncodingStrategy> = listOf(
    KBinaryEnumStrategy(),
    KStructuralAdtStrategy(),
    KGroundEufAdtStrategy(options.maxAdtValues.toInt()),
    KPassThroughStrategy()
)

internal class KSnapshotSolver<C : KSolverConfiguration>(
    private val base: KSolver<C>,
    private val ctx: KContext,
    private val options: KAdtSolverOptions,
    private val strategies: List<KAdtEncodingStrategy>
) : KSolver<C> {
    private val executor = KAdtExecutor(options.maxRefinements)
    private val assertions = arrayListOf<Formula>()
    private val tracked = arrayListOf<Formula>()
    private val scopes = arrayListOf<Pair<Int, Int>>()
    private var last: KAdtOutcome? = null
    private var closed = false
    @Volatile private var interrupted = false

    private fun checkOpen() = check(!closed) { "ADT solver is closed" }

    private fun invalidate() {
        checkOpen()
        (last as? KAdtOutcome.Sat)?.model?.close()
        last = null
    }

    override fun configure(configurator: C.() -> Unit) {
        invalidate()
        base.configure(configurator)
    }

    override fun assert(expr: Formula) = add(assertions, expr)
    override fun assertAndTrack(expr: Formula) = add(tracked, expr)

    private fun add(target: MutableList<Formula>, expr: Formula) {
        ctx.ensureContextMatch(expr)
        invalidate()
        target += expr
    }

    override fun push() {
        checkOpen()
        invalidate()
        scopes += assertions.size to tracked.size
    }

    override fun pop(n: UInt) {
        checkOpen()
        require(n <= scopes.size.toUInt())
        invalidate()
        repeat(n.toInt()) {
            val (a, t) = scopes.removeAt(scopes.lastIndex)
            assertions.subList(a, assertions.size).clear()
            tracked.subList(t, tracked.size).clear()
        }
    }

    override fun check(timeout: Duration) = checkWithAssumptions(emptyList(), timeout)

    override fun checkWithAssumptions(assumptions: List<Formula>, timeout: Duration): KSolverStatus {
        invalidate()
        interrupted = false
        val deadline = KAdtDeadline(timeout, options.totalBudget)
        val result = stopped(deadline) ?: solve(assumptions, deadline)
        last = stopped(deadline) ?: result
        return when (last) {
            is KAdtOutcome.Sat -> KSolverStatus.SAT
            is KAdtOutcome.Unsat -> KSolverStatus.UNSAT
            else -> KSolverStatus.UNKNOWN
        }
    }

    private fun stopped(deadline: KAdtDeadline) = when {
        interrupted -> KAdtOutcome.Unknown(KAdtUnknownReason.INTERRUPTED)
        deadline.isExpired() -> KAdtOutcome.Unknown(KAdtUnknownReason.TIMEOUT)
        else -> null
    }

    private fun solve(assumptions: List<Formula>, deadline: KAdtDeadline): KAdtOutcome {
        val problem = KFiniteAdtProblem.normalize(ctx, assertions, tracked, assumptions)
            ?: return solveNonGround(assumptions, deadline)
        if (problem.terms.count { it.sort is KAdtSort }.toUInt() > options.maxAdtValues) {
            return KAdtOutcome.Unknown(KAdtUnknownReason.REFINEMENT_BUDGET)
        }
        var result: KAdtOutcome = KAdtOutcome.NotApplicable
        for (strategy in strategies) {
            stopped(deadline)?.let { return it }
            val outcome = executor.executeScoped(problem, strategy, base, deadline) { interrupted }
            when {
                outcome === KAdtOutcome.NotApplicable -> continue
                isEncodingLimit(outcome) -> result = outcome
                else -> return outcome
            }
        }
        return result
    }

    private fun isEncodingLimit(outcome: KAdtOutcome): Boolean =
        outcome is KAdtOutcome.Unknown && outcome.reason == KAdtUnknownReason.ENCODING_BUDGET

    private fun solveNonGround(assumptions: List<Formula>, deadline: KAdtDeadline): KAdtOutcome {
        if (KAdtFormulaAnalyzer(ctx).analyze(assertions + tracked + assumptions).isNotEmpty()) {
            return KAdtOutcome.NotApplicable
        }
        val problem = KFiniteAdtProblem.core(ctx, assertions, tracked, assumptions)
        return executor.executeScoped(problem, KPassThroughStrategy(), base, deadline) { interrupted }
    }

    override fun model(): KModel =
        (last as? KAdtOutcome.Sat)?.model ?: error("Model is available only after a validated SAT result")

    override fun unsatCore(): List<Formula> =
        (last as? KAdtOutcome.Unsat)?.core?.map { it.formula }
            ?: error("Unsat core is available only after UNSAT")

    override fun reasonOfUnknown(): String = when (val outcome = last) {
        is KAdtOutcome.Unknown -> outcome.reason
        KAdtOutcome.NotApplicable -> KAdtUnknownReason.NOT_APPLICABLE
        else -> error("Unknown reason is available only after an UNKNOWN result")
    }

    override fun interrupt() {
        interrupted = true
        base.interrupt()
    }

    override fun close() {
        if (closed) return
        (last as? KAdtOutcome.Sat)?.model?.close()
        last = null
        closed = true
        assertions.clear()
        tracked.clear()
        scopes.clear()
        base.close()
    }
}
