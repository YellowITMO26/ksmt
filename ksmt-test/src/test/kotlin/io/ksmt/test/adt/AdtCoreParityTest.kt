package io.ksmt.test.adt

import io.ksmt.KContext
import io.ksmt.decl.KAdtSelectorDecl
import io.ksmt.expr.KExpr
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.bitwuzla.KBitwuzlaSolver
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.runner.KSolverRunnerManager
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KBvSort
import io.ksmt.utils.mkConst
import io.ksmt.utils.uncheckedCast
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

abstract class AdtCoreParityTest : AdtConformanceTest() {
    @Test
    fun testUnsatCoreContainsOnlyOriginalFormulas() {
        context().use { ctx ->
            withSolver(ctx) { solver ->
                val sort = ctx.mkAdtDefinition("CorePair") {
                    addConstructor("pair", "fst" to ctx.mkBvSort(8u), "snd" to ctx.boolSort)
                }.selfSort

                val pair = sort.mkConst("pair")
                val constructor = sort.constructors.single()
                val value = ctx.mkAdtConstructorApp(
                    constructor,
                    listOf(ctx.mkBv(1, 8u), ctx.trueExpr)
                )
                val fstSelector: KAdtSelectorDecl<KBvSort> = constructor.selectors[0].uncheckedCast()
                val sndSelector: KAdtSelectorDecl<KBoolSort> = constructor.selectors[1].uncheckedCast()

                val trackedFormulas = listOf(
                    ctx.mkAdtTesterApp(constructor.tester, pair),
                    ctx.mkEq(ctx.mkAdtSelectorApp(fstSelector, pair), ctx.mkBv(1, 8u)),
                    ctx.mkEq(ctx.mkAdtSelectorApp(sndSelector, pair), ctx.trueExpr)
                )
                val assumption = ctx.mkNot(ctx.mkEq(pair, value))

                trackedFormulas.forEach { solver.assertAndTrack(it) }
                assertEquals(expectedStatus("unsat-core"), solver.checkWithAssumptions(listOf(assumption), 10.seconds))

                val core = solver.unsatCore()
                assertTrue(core.isNotEmpty())
                assertTrue(core.all { it in trackedFormulas || it == assumption })
            }
        }
    }

    @Test
    fun testCoreIsUnsatOverOriginalTerms() {
        context().use { ctx ->
            withSolver(ctx) { solver ->
                val sort = ctx.mkAdtDefinition("CoreOriginalPair") {
                    addConstructor("pair", "fst" to ctx.mkBvSort(8u), "snd" to ctx.boolSort)
                }.selfSort

                val pair = sort.mkConst("pair")
                val constructor = sort.constructors.single()
                val value = ctx.mkAdtConstructorApp(
                    constructor,
                    listOf(ctx.mkBv(1, 8u), ctx.trueExpr)
                )
                val fstSelector: KAdtSelectorDecl<KBvSort> = constructor.selectors[0].uncheckedCast()
                val sndSelector: KAdtSelectorDecl<KBoolSort> = constructor.selectors[1].uncheckedCast()

                val formulas = listOf(
                    ctx.mkAdtTesterApp(constructor.tester, pair),
                    ctx.mkEq(ctx.mkAdtSelectorApp(fstSelector, pair), ctx.mkBv(1, 8u)),
                    ctx.mkEq(ctx.mkAdtSelectorApp(sndSelector, pair), ctx.trueExpr),
                    ctx.mkNot(ctx.mkEq(pair, value))
                )

                formulas.forEach { solver.assertAndTrack(it) }
                assertEquals(KSolverStatus.UNSAT, solver.check(10.seconds))

                val core = solver.unsatCore()
                KSolverRunnerManager(workerPoolSize = 1).use { manager ->
                    manager.createSolver(ctx, KZ3Solver::class).use { oracle ->
                        core.forEach { oracle.assert(it) }
                        assertEquals(KSolverStatus.UNSAT, oracle.check(10.seconds))
                    }
                }
            }
        }
    }

    @Test
    fun testCoreAfterPushPop() {
        context().use { ctx ->
            withSolver(ctx) { solver ->
                val sort = ctx.mkAdtDefinition("CorePushPopPair") {
                    addConstructor("pair", "fst" to ctx.mkBvSort(8u), "snd" to ctx.boolSort)
                }.selfSort

                val pair = sort.mkConst("pair")
                val constructor = sort.constructors.single()
                val value = ctx.mkAdtConstructorApp(
                    constructor,
                    listOf(ctx.mkBv(1, 8u), ctx.trueExpr)
                )
                val fstSelector: KAdtSelectorDecl<KBvSort> = constructor.selectors[0].uncheckedCast()
                val sndSelector: KAdtSelectorDecl<KBoolSort> = constructor.selectors[1].uncheckedCast()

                val formulas = listOf(
                    ctx.mkAdtTesterApp(constructor.tester, pair),
                    ctx.mkEq(ctx.mkAdtSelectorApp(fstSelector, pair), ctx.mkBv(1, 8u)),
                    ctx.mkEq(ctx.mkAdtSelectorApp(sndSelector, pair), ctx.trueExpr)
                )
                val assumption = ctx.mkNot(ctx.mkEq(pair, value))

                solver.push()
                formulas.forEach { solver.assertAndTrack(it) }
                assertEquals(expectedStatus("core-after-push-pop"), solver.checkWithAssumptions(listOf(assumption), 10.seconds))
                val core = solver.unsatCore()
                assertTrue(core.isNotEmpty())
                assertTrue(core.all { it in formulas || it == assumption })
                solver.pop()
            }
        }
    }
}

class Z3AdtCoreParityTest : AdtCoreParityTest() {
    override val solverClass: KClass<out KSolver<*>> = KZ3Solver::class
}

class Cvc5AdtCoreParityTest : AdtCoreParityTest() {
    override val solverClass: KClass<out KSolver<*>> = KCvc5Solver::class
}

class Yices2AdtCoreParityTest : AdtCoreParityTest() {
    override val solverClass: KClass<out KSolver<*>> = KYicesSolver::class
}

class BitwuzlaAdtCoreParityTest : AdtCoreParityTest() {
    override val solverClass: KClass<out KSolver<*>> = KBitwuzlaSolver::class
}
