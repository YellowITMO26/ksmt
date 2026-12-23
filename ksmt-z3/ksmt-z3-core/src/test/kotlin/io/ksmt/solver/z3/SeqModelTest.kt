package io.ksmt.solver.z3

import io.ksmt.KContext
import io.ksmt.expr.KExpr
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.KSolverUnsupportedFeatureException
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KIntSort
import io.ksmt.sort.KSeqSort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Z3 keeps its own internal functions in models of sequence formulas:
 * `seq.nth_u` holds values of out-of-bounds `seq.nth` applications,
 * and `seq.nth_i` stands for a nested sequence element Z3 left without a value.
 * */
class SeqModelTest {
    private val ctx = KContext()

    private val seqOfSeqSort = with(ctx) { mkSeqSort(mkSeqSort(intSort)) }
    private val a = ctx.mkConst("a", seqOfSeqSort)
    private val b = ctx.mkConst("b", seqOfSeqSort)
    private val c = ctx.mkConst("c", seqOfSeqSort)
    private val d = ctx.mkConst("d", seqOfSeqSort)
    private val e = ctx.mkConst("e", ctx.mkSeqSort(ctx.intSort))
    private val f = ctx.mkConst("f", ctx.mkSeqSort(ctx.intSort))
    private val userDecls = listOf(a, b, c, d, e, f).map { it.decl }.toSet()

    // cvc5 regress0/seq/issue5543-unit-cmv.smt2
    private val issue5543: List<KExpr<KBoolSort>> = with(ctx) {
        val fd = mkSeqConcat(mkSeqUnit(f), d)
        listOf(
            mkDistinct(listOf(a, mkSeqConcat(mkSeqUnit(e), b))),
            fd eq a,
            a eq c,
        )
    }

    private fun nthOfD(): KExpr<KSeqSort<KIntSort>> = ctx.mkSeqNth(d, ctx.mkIntNum(0))

    @Test
    fun testModelHidesOutOfBoundsNthInterpretation() = with(ctx) {
        KZ3Solver(this).use { solver ->
            solver.assert(issue5543)
            // Z3 makes d empty and keeps the value of (seq.nth d 0) in seq.nth_u
            solver.assert(mkDistinct(listOf(nthOfD(), mkSeqEmpty(mkSeqSort(intSort)))))

            assertEquals(KSolverStatus.SAT, solver.check())

            val model = solver.model()
            assertEquals(userDecls, model.declarations)
            // Z3 evaluates the out-of-bounds application with seq.nth_u itself
            assertEquals(mkSeqSort(intSort), model.eval(nthOfD(), isComplete = false).sort)

            val detached = model.detach()
            issue5543.forEach { assertEquals(trueExpr, detached.eval(it, isComplete = true)) }
        }
    }

    @Test
    fun testModelWithUndeterminedNestedElementFailsClearly() = with(ctx) {
        KZ3Solver(this).use { solver ->
            solver.assert(issue5543)
            // Z3 leaves the only element of d without a value: (define-fun d () (seq.unit (seq.nth_i d 0)))
            solver.assert(mkSeqLength(nthOfD()) eq mkIntNum(2))

            assertEquals(KSolverStatus.SAT, solver.check())

            val model = solver.model()
            assertEquals(userDecls, model.declarations)

            val ex = assertFailsWith<KSolverUnsupportedFeatureException> {
                model.interpretation(d.decl)
            }
            assertTrue(ex.message!!.startsWith(KZ3ExprConverter.INCOMPLETE_SEQ_MODEL_MESSAGE), ex.message)
        }
    }
}
