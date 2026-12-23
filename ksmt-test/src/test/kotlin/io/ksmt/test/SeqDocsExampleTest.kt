package io.ksmt.test

import io.ksmt.KContext
import io.ksmt.expr.KSeqValue
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.utils.getValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

/**
 * Keeps the "Sequences" section of `docs/advanced-usage.md` compilable and correct.
 * Update both together.
 * */
class SeqDocsExampleTest {

    @Test
    fun sequencesExample(): Unit = with(KContext()) {
        // Sequence sort over any element sort
        val intSeq = mkSeqSort(intSort)

        // Sequence-valued constants
        val xs by intSeq
        val ys by intSeq

        // Concrete sequence value [1, 2, 3]
        val oneTwoThree = mkSeqValue(intSeq, listOf(1.expr, 2.expr, 3.expr))

        KZ3Solver(this).use { solver ->
            solver.assert(xs + ys eq oneTwoThree) // seq.++
            solver.assert(xs.len eq 2.expr) // seq.len
            solver.assert(ys[0.expr] eq 3.expr) // seq.nth

            assertEquals(KSolverStatus.SAT, solver.check(timeout = 5.seconds))

            val model = solver.model()
            val xsValue = model.eval(xs)
            assertIs<KSeqValue<*>>(xsValue)
            assertEquals(listOf(1.expr, 2.expr), xsValue.elements) // [1, 2]
            assertEquals(mkSeqValue(intSeq, listOf(3.expr)), model.eval(ys))
            assertEquals("(seq.unit 3)", model.eval(ys).toString())
        }
    }

    @Test
    fun cvc5LogicExample(): Unit = with(KContext()) {
        val xs by mkSeqSort(intSort)

        KCvc5Solver(this).use { solver ->
            solver.configure { setCvc5Logic("QF_SLIA") } // a logic with strings
            solver.assert(mkSeqContains(xs, mkSeqUnit(42.expr)))

            assertEquals(KSolverStatus.SAT, solver.check(timeout = 5.seconds))
        }
    }
}
