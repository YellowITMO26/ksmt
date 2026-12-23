package io.ksmt.adt.refutation

import io.ksmt.KContext
import io.ksmt.adt.cegar.KAdtLemma
import io.ksmt.adt.cegar.KAdtLemmaKind
import io.ksmt.adt.cegar.withCegarContext
import io.ksmt.adt.transform.KAdtToCoreTransformer
import io.ksmt.expr.KExpr
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.adt.KAdtSort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KAdtCycleRefuterTest {
    @Test
    fun testAllIndependentCyclesAreExcludedAtOnce(): Unit = withCegarContext { ctx ->
        val x = ctx.mkConst("x", ctx.mkNat())
        val y = ctx.mkConst("y", x.sort)
        val z = ctx.mkConst("z", x.sort)
        with(ctx) {
            val cycles = listOf(mkEq(pred(x), x), mkEq(pred(pred(y)), y), mkEq(pred(z), z))
            val structure = listOf(x, y, pred(y), z).flatMap { isSucc(it) }
            val lemmas = refute(cycles + structure)
            for (cycle in cycles) {
                assertEquals(KSolverStatus.UNSAT, checkLowered(structure + cycle + lemmas.map { it.expr }))
            }
        }
    }

    @Test
    fun testShortestCycleIsUsed(): Unit = withCegarContext { ctx ->
        with(ctx) {
            val tree = mkAdtDefinition("Tree") {
                addConstructor("leaf")
                addConstructor("node", "left" to selfSort, "right" to selfSort)
            }.selfSort
            val x = mkConst("x", tree)
            val (leaf, node) = tree.constructors
            val left = mkAdtSelectorApp(mkAdtSelectorDecl<KAdtSort>(tree, 1, 0), x)
            val right = mkAdtSelectorDecl<KAdtSort>(tree, 1, 1)
            val structure = listOf(x, left).flatMap {
                listOf(mkAdtTesterApp(node.tester, it), mkNot(mkAdtTesterApp(leaf.tester, it)))
            }
            val direct = mkEq(mkAdtSelectorApp(right, x), x)
            val lemmas = refute(structure + direct + mkEq(mkAdtSelectorApp(right, left), x) + mkNot(mkEq(left, x)))
            val expected = mkNot(mkAnd(listOf(mkAdtTesterApp(node.tester, x), mkEq(x, mkAdtSelectorApp(right, x)))))
            assertTrue(lemmas.any { it.expr == expected }, "$lemmas")
        }
    }

    @Test
    fun testFiniteValuesHaveNoCycles(): Unit = withCegarContext { ctx ->
        with(ctx) {
            val x = mkConst("x", mkNat())
            val zero = mkAdtTesterApp(x.sort.constructors.first().tester, pred(x))
            val notSucc = mkNot(mkAdtTesterApp(x.sort.constructors.last().tester, pred(x)))
            assertEquals(emptyList(), refute(isSucc(x) + zero + notSucc))
        }
    }

    private fun KContext.refute(formulas: List<KExpr<KBoolSort>>): List<KAdtLemma> {
        val transformer = KAdtToCoreTransformer(this)
        return KZ3Solver(this).use { solver ->
            formulas.forEach { solver.assert(transformer.lower(it)) }
            assertEquals(KSolverStatus.SAT, solver.check())
            val candidate = KAdtCandidate(solver.model().detach(), formulas, KAdtVerdict.Unavailable)
            val lemmas = KAdtCycleRefuter(this, transformer, maxValues = 1024).refute(candidate)
            lemmas.forEach { lemma ->
                assertEquals(KAdtLemmaKind.Acyclicity, lemma.kind)
                assertEquals(falseExpr, candidate.model.eval(lemma.loweredExpr, isComplete = true))
                assertValid(lemma)
            }
            lemmas
        }
    }

    private fun KContext.assertValid(lemma: KAdtLemma) = KZ3Solver(this).use { solver ->
        solver.assert(mkNot(lemma.expr))
        assertEquals(KSolverStatus.UNSAT, solver.check(), "${lemma.expr}")
    }

    private fun KContext.checkLowered(formulas: List<KExpr<KBoolSort>>): KSolverStatus {
        val transformer = KAdtToCoreTransformer(this)
        return KZ3Solver(this).use { solver ->
            formulas.forEach { solver.assert(transformer.lower(it)) }
            solver.check()
        }
    }

    private fun KContext.mkNat(): KAdtSort = mkAdtDefinition("Nat") {
        addConstructor("zero")
        addConstructor("succ", "pred" to selfSort)
    }.selfSort

    private fun KContext.pred(value: KExpr<KAdtSort>): KExpr<KAdtSort> =
        mkAdtSelectorApp(mkAdtSelectorDecl<KAdtSort>(value.sort, 1, 0), value)

    private fun KContext.isSucc(value: KExpr<KAdtSort>): List<KExpr<KBoolSort>> {
        val (zero, succ) = value.sort.constructors
        return listOf(mkAdtTesterApp(succ.tester, value), mkNot(mkAdtTesterApp(zero.tester, value)))
    }
}
