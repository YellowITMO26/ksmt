package io.ksmt.adt.execution

import io.ksmt.KContext
import io.ksmt.adt.cegar.KAdtLemma
import io.ksmt.adt.cegar.KAdtLemmaKind
import io.ksmt.adt.contract.KAdtDeadline
import io.ksmt.adt.contract.KAdtModelValidation
import io.ksmt.adt.contract.KAdtModelValidator
import io.ksmt.adt.contract.KAdtUnknownReason
import io.ksmt.adt.encoding.KAdtEncodingResult
import io.ksmt.adt.encoding.KAdtEncodingStrategy
import io.ksmt.adt.ir.KFiniteAdtProblem
import io.ksmt.decl.KDecl
import io.ksmt.expr.KExpr
import io.ksmt.expr.KUninterpretedSortValue
import io.ksmt.solver.KModel
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.model.KFuncInterp
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KSort
import io.ksmt.sort.KUninterpretedSort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class KAdtRefinementLoopTest {
    @Test
    fun refinementBudgetProducesUnknown() {
        withContext { ctx ->
            val problem = enumProblem(ctx)
            val refining = KAdtModelValidator { _, _, _, _ ->
                KAdtModelValidation.Refine(listOf(boolLemma(ctx, "refinement")))
            }
            val executor = KAdtTestExecutor(maxRefinements = 0u) { FakeSolver(KSolverStatus.SAT) }
            val outcome = assertIs<KAdtOutcome.Unknown>(executor.execute(problem, groundStrategy(refining)))
            assertEquals(KAdtUnknownReason.REFINEMENT_BUDGET, outcome.reason)
        }
    }

    @Test
    fun deadlineIsSharedAcrossIterations() {
        withContext { ctx ->
            val problem = enumProblem(ctx)
            val base = FakeSolver(KSolverStatus.SAT, KSolverStatus.SAT, KSolverStatus.SAT)
            var iteration = 0
            val validator = KAdtModelValidator { model, _, _, _ ->
                iteration++
                if (iteration < 3) {
                    KAdtModelValidation.Refine(listOf(boolLemma(ctx, "deadline-$iteration")))
                } else {
                    KAdtModelValidation.Valid(model)
                }
            }
            val executor = KAdtTestExecutor(maxRefinements = 3u) { base }
            assertIs<KAdtOutcome.Sat>(
                executor.execute(problem, groundStrategy(validator), 2.seconds, 1.seconds)
            )
            assertEquals(3, base.timeouts.size)
            assertTrue(base.timeouts.all { it <= 1.seconds })
            assertTrue(base.timeouts[1] <= base.timeouts[0])
            assertTrue(base.timeouts[2] <= base.timeouts[1])
        }
    }

    @Test
    fun backendUnknownUsesStableReason() {
        withContext { ctx ->
            val problem = enumProblem(ctx)
            val base = FakeSolver(KSolverStatus.UNKNOWN)
            val validator = KAdtModelValidator { _, _, _, _ -> error("validation must not run") }
            val executor = KAdtTestExecutor { base }
            val outcome = assertIs<KAdtOutcome.Unknown>(executor.execute(problem, groundStrategy(validator)))
            assertEquals(KAdtUnknownReason.BACKEND_UNKNOWN, outcome.reason)
        }
    }

    @Test
    fun interruptDuringRefinementIsRecoverable() {
        withContext { ctx ->
            val problem = enumProblem(ctx)
            val base = FakeSolver(KSolverStatus.SAT, KSolverStatus.SAT)
            var interrupted = false
            var calls = 0
            val validator = KAdtModelValidator { model, _, _, _ ->
                calls++
                if (calls == 1) {
                    interrupted = true
                    KAdtModelValidation.Refine(listOf(boolLemma(ctx, "interrupt")))
                } else {
                    KAdtModelValidation.Valid(model)
                }
            }
            val executor = KAdtExecutor()
            val deadline = KAdtDeadline(Duration.INFINITE, Duration.INFINITE)
            val strategy = groundStrategy(validator)
            val first = assertIs<KAdtOutcome.Unknown>(
                executor.executeScoped(problem, strategy, base, deadline) { interrupted }
            )
            assertEquals(KAdtUnknownReason.INTERRUPTED, first.reason)
            interrupted = false
            val second = executor.executeScoped(problem, strategy, base, deadline) { interrupted }
            assertIs<KAdtOutcome.Sat>(second, (second as? KAdtOutcome.Unknown)?.reason ?: "")
            assertEquals(2, calls)
        }
    }

    private fun groundStrategy(validator: KAdtModelValidator) = KAdtEncodingStrategy { problem, _ ->
        KAdtEncodingResult.Ground(
            emptyList(),
            problem.roots.associate { it.id to it.formula },
            validator
        )
    }

    private fun enumProblem(ctx: KContext): KFiniteAdtProblem {
        val sort = ctx.mkAdtDefinition("LoopColor") {
            addConstructor("red")
            addConstructor("green")
        }.selfSort
        val x = ctx.mkConst("x", sort)
        val red = ctx.mkAdtConstructorApp(sort.constructors.first(), emptyList())
        return requireNotNull(KFiniteAdtProblem.normalize(ctx, listOf(ctx.mkNot(ctx.mkEq(x, red)))))
    }

    private fun boolLemma(ctx: KContext, name: String): KAdtLemma {
        val expr = ctx.mkFreshConst(name, ctx.boolSort)
        return KAdtLemma(expr, expr, KAdtLemmaKind.Exhaustiveness)
    }

    private fun withContext(body: (KContext) -> Unit) {
        KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY).use(body)
    }
}

private class FakeModel : KModel {
    override val declarations: Set<KDecl<*>> = emptySet()
    override val uninterpretedSorts: Set<KUninterpretedSort> = emptySet()
    override fun <T : KSort> eval(expr: KExpr<T>, isComplete: Boolean): KExpr<T> = expr
    override fun <T : KSort> interpretation(decl: KDecl<T>): KFuncInterp<T>? = null
    override fun uninterpretedSortUniverse(sort: KUninterpretedSort): Set<KUninterpretedSortValue>? = emptySet()
    override fun detach(): KModel = this
    override fun close() = Unit
}

private class FakeSolver(vararg results: KSolverStatus) : KSolver<KSolverConfiguration> {
    private val results = ArrayDeque(results.toList())
    val assertions = arrayListOf<KExpr<KBoolSort>>()
    val timeouts = arrayListOf<Duration>()

    override fun configure(configurator: KSolverConfiguration.() -> Unit) = Unit
    override fun assert(expr: KExpr<KBoolSort>) { assertions += expr }
    override fun assertAndTrack(expr: KExpr<KBoolSort>) { assertions += expr }
    override fun push() = Unit
    override fun pop(n: UInt) = Unit
    override fun check(timeout: Duration): KSolverStatus {
        timeouts += timeout
        return results.removeFirst()
    }
    override fun checkWithAssumptions(
        assumptions: List<KExpr<KBoolSort>>,
        timeout: Duration
    ): KSolverStatus = check(timeout)
    override fun model(): KModel = FakeModel()
    override fun unsatCore(): List<KExpr<KBoolSort>> = emptyList()
    override fun reasonOfUnknown(): String = "fake:unknown"
    override fun interrupt() = Unit
    override fun close() = Unit
}
