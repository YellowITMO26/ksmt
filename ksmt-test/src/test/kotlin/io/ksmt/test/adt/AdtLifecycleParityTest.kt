package io.ksmt.test.adt

import io.ksmt.KContext
import io.ksmt.solver.KAdtSolverOptions
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.bitwuzla.KBitwuzlaSolver
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.mkConst
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

abstract class AdtLifecycleParityTest : AdtConformanceTest() {
    @Test
    fun testPushPopAndRepeatedCheck() {
        context().use { ctx ->
            withSolver(ctx) { solver ->
                val sort = ctx.mkAdtDefinition("LifecycleList") {
                    addConstructor("nil")
                    addConstructor("cons", "head" to ctx.mkBvSort(8u), "tail" to selfSort)
                }.selfSort

                val xs = sort.mkConst("xs")
                val nil = ctx.mkAdtConstructorApp(sort.constructors[0], emptyList())
                val tail = ctx.mkAdtConstructorApp(
                    sort.constructors[1],
                    listOf(ctx.mkBv(2, 8u), nil)
                )
                val value = ctx.mkAdtConstructorApp(
                    sort.constructors[1],
                    listOf(ctx.mkBv(1, 8u), tail)
                )

                solver.assert(ctx.mkEq(xs, value))
                assertEquals(expectedStatus("push-pop-repeated"), solver.check(10.seconds))
                assertEquals(value, solver.model().eval(xs, true))

                solver.push()
                solver.assert(ctx.mkNot(ctx.mkEq(xs, value)))
                assertEquals(KSolverStatus.UNSAT, solver.check(10.seconds))
                solver.pop()

                assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                assertEquals(value, solver.model().eval(xs, true))
            }
        }
    }

    @Test
    fun testUnknownRecovery() {
        context().use { ctx ->
            withSolver(ctx) { solver ->
                val sort = ctx.mkAdtDefinition("LifecycleRecoveryEnum") {
                    addConstructor("red")
                    addConstructor("green")
                    addConstructor("blue")
                }.selfSort

                val color = sort.mkConst("color")
                val red = ctx.mkAdtConstructorApp(sort.constructors[0], emptyList())
                solver.assert(ctx.mkEq(color, red))

                assertEquals(expectedStatus("unknown-recovery"), solver.check(Duration.ZERO))
                assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                assertEquals(red, solver.model().eval(color, true))
            }
        }
    }

    @Test
    fun testOptionsApplication() {
        context().use { ctx ->
            val sort = ctx.mkAdtDefinition("LifecycleOptionsEnum") {
                addConstructor("red")
                addConstructor("green")
            }.selfSort
            val color = sort.mkConst("color")
            val red = ctx.mkAdtConstructorApp(sort.constructors[0], emptyList())
            val formula = ctx.mkEq(color, red)

            withSolver(ctx, KAdtSolverOptions(maxAdtValues = 0u)) { solver ->
                solver.assert(formula)
                val status = solver.check(10.seconds)
                assertEquals(expectedStatus("budget-exhaustion"), status)
                if (status == KSolverStatus.UNKNOWN) {
                    assertTrue("adt:refinement-budget" in solver.reasonOfUnknown())
                }
            }

            withSolver(ctx, KAdtSolverOptions.Default) { solver ->
                solver.assert(formula)
                assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
            }
        }
    }

    @Test
    fun testTotalBudgetApplication() {
        context().use { ctx ->
            val sort = ctx.mkAdtDefinition("LifecycleBudgetEnum") {
                addConstructor("red")
                addConstructor("green")
            }.selfSort
            val color = sort.mkConst("color")
            val red = ctx.mkAdtConstructorApp(sort.constructors[0], emptyList())
            val formula = ctx.mkEq(color, red)

            withSolver(ctx, KAdtSolverOptions(totalBudget = Duration.ZERO)) { solver ->
                solver.assert(formula)
                val status = solver.check(10.seconds)
                if (status == KSolverStatus.UNKNOWN) {
                    assertTrue("adt:timeout" in solver.reasonOfUnknown())
                } else {
                    assertEquals(KSolverStatus.SAT, status)
                }
            }
        }
    }

    @Test
    fun testMaxRefinementsApplication() {
        context().use { ctx ->
            val sort = ctx.mkAdtDefinition("LifecycleRefinementsList") {
                addConstructor("nil")
                addConstructor("cons", "head" to ctx.mkBvSort(8u), "tail" to selfSort)
            }.selfSort
            val xs = sort.mkConst("xs")
            val cons = ctx.mkAdtConstructorApp(
                sort.constructors[1],
                listOf(ctx.mkBv(1, 8u), xs)
            )
            val formula = ctx.mkEq(xs, cons)

            withSolver(ctx, KAdtSolverOptions(maxRefinements = 0u)) { solver ->
                solver.assert(formula)
                val status = solver.check(10.seconds)
                assertEquals(expectedStatus("max-refinements-budget"), status)
                if (status == KSolverStatus.UNKNOWN) {
                    assertTrue(solver.reasonOfUnknown().startsWith("adt:"))
                }
            }
        }
    }
}

class Z3AdtLifecycleParityTest : AdtLifecycleParityTest() {
    override val solverClass: KClass<out KSolver<*>> = KZ3Solver::class
}

class Cvc5AdtLifecycleParityTest : AdtLifecycleParityTest() {
    override val solverClass: KClass<out KSolver<*>> = KCvc5Solver::class
}

class Yices2AdtLifecycleParityTest : AdtLifecycleParityTest() {
    override val solverClass: KClass<out KSolver<*>> = KYicesSolver::class
}

class BitwuzlaAdtLifecycleParityTest : AdtLifecycleParityTest() {
    override val solverClass: KClass<out KSolver<*>> = KBitwuzlaSolver::class
}
