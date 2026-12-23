package io.ksmt.symfpu

import io.ksmt.KContext
import io.ksmt.expr.KExpr
import io.ksmt.solver.KSolverUnsupportedFeatureException
import io.ksmt.sort.KBoolSort
import io.ksmt.symfpu.solver.FpToBvTransformer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SeqSymFpuTest {
    private val ctx = KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY)

    @Test
    fun testSequencesOfFpValuesAreRejected(): Unit = with(ctx) {
        val x = mkConst("x", fp32Sort)
        val i = mkConst("i", intSort)
        val fpSeqSort = mkSeqSort(fp32Sort)
        val nestedSort = mkSeqSort(fpSeqSort)

        val unit = mkSeqUnit(x)
        val value = mkSeqValue(fpSeqSort, listOf(mkFp32(1f)))

        assertRejected(mkFpIsNaNExpr(mkSeqNth(unit, i)))
        assertRejected(mkSeqPrefixOf(value, unit))
        assertRejected(mkSeqLength(value) eq i)
        assertRejected(mkSeqLength(mkSeqEmpty(fpSeqSort)) eq i)
        assertRejected(mkSeqLength(mkSeqEmpty(nestedSort)) eq i)
        assertRejected(mkSeqLength(mkConst("s", fpSeqSort)) eq i)
    }

    @Test
    fun testOtherSequencesAreKept(): Unit = with(ctx) {
        val s = mkConst("s", mkSeqSort(intSort))
        val expr = mkSeqPrefixOf(mkSeqConcat(mkSeqUnit(mkConst("i", intSort)), mkSeqEmpty(s.sort)), s)

        assertEquals(expr, transform(expr))
    }

    private fun assertRejected(expr: KExpr<KBoolSort>) {
        assertFailsWith<KSolverUnsupportedFeatureException>("$expr") { transform(expr) }
    }

    private fun transform(expr: KExpr<KBoolSort>): KExpr<KBoolSort> =
        FpToBvTransformer(ctx, packedBvOptimization = true).applyAndGetExpr(expr)
}
