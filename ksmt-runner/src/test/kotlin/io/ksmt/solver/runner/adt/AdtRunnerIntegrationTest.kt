package io.ksmt.solver.runner.adt

import io.ksmt.KContext
import io.ksmt.adt.solver.KAdtRefinementAdapter
import io.ksmt.decl.KAdtSelectorDecl
import io.ksmt.expr.KAdtConstructorApp
import io.ksmt.expr.KExpr
import io.ksmt.runner.generated.createInstance
import io.ksmt.runner.generated.models.SolverType
import io.ksmt.solver.KAdtSolverOptions
import io.ksmt.solver.KModel
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.KSolverUniversalConfigurationBuilder
import io.ksmt.solver.KSolverUnsupportedFeatureException
import io.ksmt.solver.KTheory
import io.ksmt.solver.model.KModelImpl
import io.ksmt.solver.portfolio.KPortfolioSolverManager
import io.ksmt.solver.runner.KSolverRunnerManager
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KBvSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.mkConst
import io.ksmt.utils.uncheckedCast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class AdtRunnerIntegrationTest {
    private fun context() = KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY)

    private fun enumSort(ctx: KContext): KAdtSort = ctx.mkAdtDefinition("RunnerEnum") {
        addConstructor("red")
        addConstructor("green")
        addConstructor("blue")
    }.selfSort

    private fun pairSort(ctx: KContext): KAdtSort = ctx.mkAdtDefinition("RunnerPair") {
        addConstructor("pair", "fst" to ctx.mkBvSort(8u), "snd" to ctx.boolSort)
    }.selfSort

    private fun listSort(ctx: KContext): KAdtSort = ctx.mkAdtDefinition("RunnerList") {
        addConstructor("nil")
        addConstructor("cons", "head" to ctx.mkBvSort(8u), "tail" to selfSort)
    }.selfSort

    private fun fpAdtSort(ctx: KContext): KAdtSort = ctx.mkAdtDefinition("RunnerFpBox") {
        addConstructor("box", "value" to ctx.mkFpSort(5u, 11u))
    }.selfSort

    private fun fpValue(ctx: KContext): KExpr<*> = ctx.mkFpSort(5u, 11u).mkConst("fpValue")

    private fun ctor(
        ctx: KContext,
        sort: KAdtSort,
        index: Int,
        args: List<KExpr<*>> = emptyList()
    ): KAdtConstructorApp = ctxConstructor(ctx, sort, index, args)

    private fun ctxConstructor(
        ctx: KContext,
        sort: KAdtSort,
        index: Int,
        args: List<KExpr<*>>
    ): KAdtConstructorApp {
        val constructor = sort.constructors[index]
        return ctx.mkAdtConstructorAppNoSimplify(constructor, args)
    }

    @Test
    fun yicesAdtModelAndUnsatCoreThroughRunner() {
        KSolverRunnerManager(workerPoolSize = 2).use { manager ->
            context().use { ctx ->
                manager.createSolver(ctx, KYicesSolver::class).use { solver ->
                    val sort = enumSort(ctx)
                    val color = sort.mkConst("color")
                    val red = ctor(ctx, sort, 0)
                    val green = ctor(ctx, sort, 1)
                    val blue = ctor(ctx, sort, 2)

                    solver.assert(ctx.mkNot(ctx.mkEq(color, red)))
                    solver.assert(ctx.mkNot(ctx.mkEq(color, green)))
                    assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                    val model = solver.model()
                    assertEquals(blue, model.eval(color, true))
                    assertEquals(blue, model.detach().eval(color, true))
                }
            }
        }
    }


    @Test
    fun yicesProductUnsatCoreContainsOnlyOriginalFormulas() {
        KSolverRunnerManager(workerPoolSize = 2).use { manager ->
            context().use { ctx ->
                manager.createSolver(ctx, KYicesSolver::class).use { solver ->
                    val sort = pairSort(ctx)
                    val pair = sort.mkConst("pair")
                    val constructor = sort.constructors.single()
                    val value = ctor(
                        ctx, sort, 0,
                        listOf(ctx.mkBv(1, 8u), ctx.trueExpr)
                    )
                    val one = ctx.mkBv(1, 8u)
                    val fstSelector: KAdtSelectorDecl<KBvSort> = constructor.selectors[0].uncheckedCast()
                    val sndSelector: KAdtSelectorDecl<KBoolSort> = constructor.selectors[1].uncheckedCast()
                    val formulas = listOf(
                        ctx.mkAdtTesterApp(constructor.tester, pair),
                        ctx.mkEq(ctx.mkAdtSelectorApp(fstSelector, pair), one),
                        ctx.mkEq(ctx.mkAdtSelectorApp(sndSelector, pair), ctx.trueExpr),
                        ctx.mkNot(ctx.mkEq(pair, value))
                    )
                    formulas.forEach { solver.assertAndTrack(it) }
                    assertEquals(KSolverStatus.UNSAT, solver.check(10.seconds))
                    val core = solver.unsatCore()
                    assertTrue(core.isNotEmpty())
                    assertTrue(core.all { it in formulas })
                }
            }
        }
    }

    @Test
    fun yicesPushPopRepeatedCheckTimeoutAndInterrupt() {
        KSolverRunnerManager(workerPoolSize = 2).use { manager ->
            context().use { ctx ->
                manager.createSolver(ctx, KYicesSolver::class).use { solver ->
                    val sort = listSort(ctx)
                    val xs = sort.mkConst("xs")
                    val nil = ctor(ctx, sort, 0)
                    val tail = ctor(ctx, sort, 1, listOf(ctx.mkBv(2, 8u), nil))
                    val value = ctor(ctx, sort, 1, listOf(ctx.mkBv(1, 8u), tail))
                    solver.assert(ctx.mkEq(xs, value))
                    assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                    assertEquals(value, solver.model().eval(xs, true))

                    solver.push()
                    solver.assert(ctx.mkNot(ctx.mkEq(xs, value)))
                    assertEquals(KSolverStatus.UNSAT, solver.check(10.seconds))
                    solver.pop()
                    assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                    assertEquals(value, solver.model().eval(xs, true))

                    assertEquals(KSolverStatus.UNKNOWN, solver.check(Duration.ZERO))
                    assertTrue("adt:timeout" in solver.reasonOfUnknown())
                    solver.interrupt()
                    assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                }
            }
        }
    }

    @Test
    fun adtOptionsReachWorker() {
        KSolverRunnerManager(workerPoolSize = 2).use { manager ->
            context().use { ctx ->
                val sort = enumSort(ctx)
                val color = sort.mkConst("color")
                val red = ctor(ctx, sort, 0)
                val formula = ctx.mkEq(color, red)

                manager.createSolver(ctx, KYicesSolver::class).use { solver ->
                    solver.assert(formula)
                    assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                }

                manager.createSolver(
                    ctx, KYicesSolver::class,
                    KAdtSolverOptions(maxAdtValues = 0u)
                ).use { solver ->
                    solver.assert(formula)
                    assertEquals(KSolverStatus.UNKNOWN, solver.check(10.seconds))
                    assertEquals("adt:refinement-budget", solver.reasonOfUnknown())
                }
            }
        }
    }

    @Test
    fun yicesDatatypeTheoryConfigurationIsAccepted() {
        KSolverRunnerManager(workerPoolSize = 2).use { manager ->
            context().use { ctx ->
                manager.createSolver(ctx, KYicesSolver::class).use { solver ->
                    solver.configure {
                        optimizeForTheories(setOf(KTheory.DT))
                    }
                    val sort = enumSort(ctx)
                    val color = sort.mkConst("color")
                    solver.assert(ctx.mkEq(color, ctor(ctx, sort, 0)))
                    assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                }
            }
        }
    }

    @Test
    fun unsupportedRefinedFeatureFailsBeforeCheck() {
        KSolverRunnerManager(workerPoolSize = 2).use { manager ->
            context().use { ctx ->
                manager.createSolver(ctx, KYicesSolver::class).use { solver ->
                    val sort = fpAdtSort(ctx)
                    val box = sort.mkConst("box")
                    val value = ctor(ctx, sort, 0, listOf(fpValue(ctx)))
                    assertFailsWith<KSolverUnsupportedFeatureException> {
                        solver.assert(ctx.mkEq(box, value))
                    }
                }
            }
        }
    }

    @Test
    fun generatedFactoryCreatesRefinedYicesSolver() {
        context().use { ctx ->
            val solver = SolverType.Yices.createInstance(ctx, KAdtSolverOptions.Default)
            assertIs<KAdtRefinementAdapter<*>>(solver)
            solver.close()
        }
    }

    @Test
    fun portfolioKeepsUnsupportedSolverActiveAndNativeSolverWorks() {
        KPortfolioSolverManager(
            listOf(KYicesSolver::class, KZ3Solver::class),
            portfolioPoolSize = 1
        ).use { manager ->
            context().use { ctx ->
                manager.createPortfolioSolver(ctx).use { portfolio ->
                    val sort = fpAdtSort(ctx)
                    val box = sort.mkConst("box")
                    val value = ctor(ctx, sort, 0, listOf(fpValue(ctx)))
                    portfolio.assert(ctx.mkEq(box, value))
                    assertEquals(KSolverStatus.SAT, portfolio.check(10.seconds))
                    assertTrue(portfolio.solverPortfolioStats().all { it.isActive })
                }
            }
        }

        KPortfolioSolverManager(
            listOf(KYicesSolver::class),
            portfolioPoolSize = 1
        ).use { manager ->
            context().use { ctx ->
                manager.createPortfolioSolver(ctx).use { portfolio ->
                    val sort = fpAdtSort(ctx)
                    val box = sort.mkConst("box")
                    val value = ctor(ctx, sort, 0, listOf(fpValue(ctx)))
                    assertFailsWith<KSolverUnsupportedFeatureException> {
                        portfolio.assert(ctx.mkEq(box, value))
                    }
                    assertTrue(portfolio.solverPortfolioStats().all { it.isActive })
                }
            }
        }
    }

    @Test
    fun customSolverWithoutAdtCapabilityRejectsAdt() {
        KSolverRunnerManager(workerPoolSize = 1).use { manager ->
            manager.registerSolver(AdtCustomSolverStub::class, AdtCustomConfigBuilder::class)
            context().use { ctx ->
                manager.createSolver(ctx, AdtCustomSolverStub::class).use { solver ->
                    val sort = enumSort(ctx)
                    val color = sort.mkConst("color")
                    assertFailsWith<KSolverUnsupportedFeatureException> {
                        solver.assert(ctx.mkEq(color, ctor(ctx, sort, 0)))
                    }
                }
            }
        }
    }

    class AdtCustomConfigBuilder(
        val builder: KSolverUniversalConfigurationBuilder
    ) : KSolverConfiguration {
        override fun optimizeForTheories(theories: Set<KTheory>?, quantifiersAllowed: Boolean) = Unit
        override fun setBoolParameter(param: String, value: Boolean) = Unit
        override fun setIntParameter(param: String, value: Int) = Unit
        override fun setStringParameter(param: String, value: String) = Unit
        override fun setDoubleParameter(param: String, value: Double) = Unit
    }

    class AdtCustomSolverStub(private val ctx: KContext) : KSolver<KSolverConfiguration> {
        override fun check(timeout: Duration): KSolverStatus = KSolverStatus.UNKNOWN
        override fun checkWithAssumptions(
            assumptions: List<KExpr<KBoolSort>>,
            timeout: Duration
        ): KSolverStatus = KSolverStatus.UNKNOWN
        override fun model(): KModel = KModelImpl(ctx, emptyMap(), emptyMap())
        override fun unsatCore(): List<KExpr<KBoolSort>> = emptyList()
        override fun reasonOfUnknown(): String = "ADT CUSTOM STUB"
        override fun configure(configurator: KSolverConfiguration.() -> Unit) = Unit
        override fun assert(expr: KExpr<KBoolSort>) = Unit
        override fun assertAndTrack(expr: KExpr<KBoolSort>) = Unit
        override fun push() = Unit
        override fun pop(n: UInt) = Unit
        override fun interrupt() = Unit
        override fun close() = Unit
    }
}
