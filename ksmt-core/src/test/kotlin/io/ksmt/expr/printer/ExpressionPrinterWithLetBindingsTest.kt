package io.ksmt.expr.printer

import io.ksmt.KContext
import io.ksmt.expr.KSeqValue
import io.ksmt.utils.getValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ExpressionPrinterWithLetBindingsTest {

    @Test
    fun testSharedSequenceValueIsLetBound(): Unit = with(KContext()) {
        val intSeq = mkSeqSort(intSort)
        val v by mkSeqSort(intSeq)
        val w by mkSeqSort(intSeq)
        // An application without arguments whose printout depends on its element
        val unitOfEmpty = mkSeqUnit(mkSeqEmpty(intSeq))

        val expr = mkAndNoSimplify(
            listOf(
                mkNotNoSimplify(mkEqNoSimplify(v, w)),
                mkNotNoSimplify(mkEqNoSimplify(v, unitOfEmpty)),
                mkNotNoSimplify(mkEqNoSimplify(w, unitOfEmpty))
            )
        )

        assertIs<KSeqValue<*>>(unitOfEmpty)
        val expected = """
            (let (
            (e!1 (seq.unit (as seq.empty (Seq Int))))
            )
            (and (not (= v w)) (not (= v e!1)) (not (= w e!1))))
        """.trimIndent()
        assertEquals(expected, expr.toString())
    }
}
