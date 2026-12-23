package io.ksmt.adt.solver

import io.ksmt.KContext
import io.ksmt.adt.cegar.mkEnumDefinition
import io.ksmt.adt.contract.KAdtUnknownReason
import io.ksmt.expr.KExpr
import io.ksmt.solver.KAdtSolverOptions
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.KSolverUnsupportedFeatureException
import io.ksmt.solver.bitwuzla.KBitwuzlaSolver
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KBvSort
import io.ksmt.sort.adt.KAdtSort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds

class KAdtRefinementRegressionTest {
    @Test
    fun testFunctionOverSingletonSortIsCongruent() = forEachBackend { solver ->
        val (x, y) = singletonValues()
        val nat = mkNat()
        val g = mkFuncDecl("g", nat, listOf(x.sort))
        val isZero = nat.constructors.first().tester
        solver.assert(mkAdtTesterApp(isZero, g.apply(listOf(x))))
        solver.assert(mkNot(mkAdtTesterApp(isZero, g.apply(listOf(y)))))
        assertEquals(KSolverStatus.UNSAT, solver.check())
    }

    @Test
    fun testPredicateOverSingletonSortIsCongruent() = forEachBackend { solver ->
        val (x, y) = singletonValues()
        val nat = mkConst("n", mkNat())
        val p = mkFuncDecl("p", boolSort, listOf(x.sort))
        val isZero = mkAdtTesterApp(nat.sort.constructors.first().tester, nat)
        solver.assert(mkAnd(p.apply(listOf(x)), mkNot(p.apply(listOf(y))), isZero))
        assertEquals(KSolverStatus.UNSAT, solver.check())
    }

    @Test
    fun testForeignSelectorIsCongruent() = forEachBackend { solver ->
        val nat = mkNat()
        val (zero, succ) = nat.constructors
        val pred = mkAdtSelectorDecl<KAdtSort>(nat, 1, 0)
        val values = listOf("x", "y").map { mkConst(it, nat) }
        val preds = values.map { mkAdtSelectorApp(pred, mkAdtSelectorApp(pred, mkAdtSelectorApp(pred, it))) }
        values.forEach { value ->
            val first = mkAdtSelectorApp(pred, value)
            solver.assert(mkAdtTesterApp(succ.tester, value))
            solver.assert(mkAdtTesterApp(succ.tester, first))
            solver.assert(mkAdtTesterApp(zero.tester, mkAdtSelectorApp(pred, first)))
        }
        solver.assert(mkAdtTesterApp(zero.tester, preds.first()))
        solver.assert(mkAdtTesterApp(succ.tester, preds.last()))
        assertEquals(KSolverStatus.UNSAT, solver.check())
    }

    @Test
    fun testFunctionDistinguishesDifferentValues() = forEachBackend { solver ->
        val nat = mkNat()
        val (zero, succ) = nat.constructors
        val x = mkConst("x", nat)
        val y = mkConst("y", nat)
        val g = mkFuncDecl("g", nat, listOf(nat))
        val formulas = listOf(
            mkAdtTesterApp(zero.tester, x),
            mkAdtTesterApp(succ.tester, y),
            mkAdtTesterApp(zero.tester, g.apply(listOf(x))),
            mkAdtTesterApp(succ.tester, g.apply(listOf(y)))
        )
        formulas.forEach { solver.assert(it) }
        assertEquals(KSolverStatus.SAT, solver.check())
        val model = solver.model().detach()
        formulas.forEach { assertEquals(trueExpr, model.eval(it, isComplete = true)) }
    }

    @Test
    fun testQuantifierWithoutAdtIsPassedToBackend() = forEachBackend { solver ->
        val b = mkConst("b", mkBvSort(8u))
        solver.assert(mkUniversalQuantifier(mkEq(b, b), listOf(b.decl)))
        assertEquals(KSolverStatus.SAT, solver.check())
    }

    @Test
    fun testQuantifiedFormulaUnsatCore() = forEachBackend(quantifierBackends) { solver ->
        val c = checkMinimum(solver)
        val notZero = mkNot(mkEq(c, mkBv(0, 8u)))
        assertEquals(KSolverStatus.UNSAT, solver.checkWithAssumptions(listOf(notZero)))
        assertEquals(listOf(notZero), solver.unsatCore())
    }

    @Test
    fun testQuantifiedFormulaModel() {
        val z3 = listOf<(KContext) -> KSolver<*>>({ adapter(it, KZ3Solver(it)) })
        val bitwuzla = listOf<(KContext) -> KSolver<*>>({ adapter(it, KBitwuzlaSolver(it)) })
        forEachBackend(z3) { solver ->
            val minimum = checkMinimum(solver)
            assertEquals(mkBv(0, 8u), solver.model().eval(minimum, isComplete = true))
        }
        forEachBackend(bitwuzla) { solver ->
            val minimum = checkMinimum(solver)
            assertFailsWith<KSolverUnsupportedFeatureException> { solver.model().eval(minimum, isComplete = true) }
        }
    }

    @Test
    fun testQuantifierOverAdtIsNotApplicable() = forEachBackend { solver ->
        val x = mkConst("x", mkNat())
        solver.assert(mkUniversalQuantifier(mkEq(x, x), listOf(x.decl)))
        assertEquals(KSolverStatus.UNKNOWN, solver.check())
        assertEquals(KAdtUnknownReason.NOT_APPLICABLE, solver.reasonOfUnknown())
    }

    @Test
    fun testDeepBooleanStructure() = forEachBackend { solver ->
        val color = mkEnumDefinition("DeepColor").selfSort
        val c = mkConst("c", color)
        val red = mkAdtConstructorApp(color.constructors.first(), emptyList())
        var negations: KExpr<KBoolSort> = mkEq(c, red)
        repeat(DEPTH) { negations = mkNot(negations) }
        var conjunction: KExpr<KBoolSort> = mkNot(negations)
        repeat(DEPTH) { conjunction = mkAnd(conjunction, mkConst("b$it", boolSort)) }
        solver.assert(negations)
        assertEquals(KSolverStatus.SAT, solver.check())
        assertEquals(red, solver.model().eval(c))
        solver.assert(conjunction)
        assertEquals(KSolverStatus.UNSAT, solver.check())
    }

    private fun KContext.checkMinimum(solver: KSolver<*>): KExpr<KBvSort> {
        val b = mkConst("b", mkBvSort(8u))
        val c = mkConst("c", mkBvSort(8u))
        solver.assert(mkUniversalQuantifier(mkBvUnsignedLessOrEqualExpr(c, b), listOf(b.decl)))
        assertEquals(KSolverStatus.SAT, solver.check())
        return c
    }

    private fun KContext.mkNat(): KAdtSort = mkAdtDefinition("Nat") {
        addConstructor("zero")
        addConstructor("succ", "pred" to selfSort)
    }.selfSort

    private fun KContext.singletonValues(): List<KExpr<KAdtSort>> {
        val unit = mkAdtDefinition("Unit") { addConstructor("unit") }.selfSort
        val inner = mkAdtDefinition("Inner") { addConstructor("inner", "value" to unit) }.selfSort
        val box = mkAdtDefinition("Box") { addConstructor("box", "content" to inner) }.selfSort
        return listOf(mkConst("x", box), mkConst("y", box))
    }

    private val quantifierBackends = listOf<(KContext) -> KSolver<*>>(
        { adapter(it, KZ3Solver(it)) },
        { adapter(it, KBitwuzlaSolver(it)) }
    )

    private val allBackends = quantifierBackends + { ctx: KContext -> adapter(ctx, KYicesSolver(ctx)) }

    private fun forEachBackend(
        backends: List<(KContext) -> KSolver<*>> = allBackends,
        body: KContext.(KSolver<*>) -> Unit
    ) {
        backends.forEach { create ->
            KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY).use { ctx ->
                create(ctx).use { ctx.body(it) }
            }
        }
    }

    private fun <C : KSolverConfiguration> adapter(ctx: KContext, base: KSolver<C>): KSolver<C> =
        KAdtRefinementAdapter(base, ctx, KAdtSolverOptions(totalBudget = 30.seconds))

    private companion object {
        const val DEPTH = 5000
    }
}
