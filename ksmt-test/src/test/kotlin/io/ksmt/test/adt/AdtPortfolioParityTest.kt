package io.ksmt.test.adt

import io.ksmt.KContext
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.KSolverUnsupportedFeatureException
import io.ksmt.solver.portfolio.KPortfolioSolverManager
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.utils.mkConst
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class AdtPortfolioParityTest {
    private fun context(): KContext =
        KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY)

    @Test
    fun portfolioKeepsUnsupportedSolverActiveAndNativeSolverWorks() {
        KPortfolioSolverManager(
            listOf(KYicesSolver::class, KZ3Solver::class),
            portfolioPoolSize = 1
        ).use { manager ->
            context().use { ctx ->
                manager.createPortfolioSolver(ctx).use { portfolio ->
                    val sort = ctx.mkAdtDefinition("PortfolioFpBox") {
                        addConstructor("box", "value" to ctx.mkFpSort(5u, 11u))
                    }.selfSort

                    val box = sort.mkConst("box")
                    val value = ctx.mkAdtConstructorApp(
                        sort.constructors.single(),
                        listOf(ctx.mkFpSort(5u, 11u).mkConst("fpValue"))
                    )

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
                    val sort = ctx.mkAdtDefinition("PortfolioOnlyYicesBox") {
                        addConstructor("box", "value" to ctx.mkFpSort(5u, 11u))
                    }.selfSort

                    val box = sort.mkConst("box")
                    val value = ctx.mkAdtConstructorApp(
                        sort.constructors.single(),
                        listOf(ctx.mkFpSort(5u, 11u).mkConst("fpValue"))
                    )

                    assertFailsWith<KSolverUnsupportedFeatureException> {
                        portfolio.assert(ctx.mkEq(box, value))
                    }
                    assertTrue(portfolio.solverPortfolioStats().all { it.isActive })
                }
            }
        }
    }
}
