package io.ksmt

import io.ksmt.expr.KExpr
import io.ksmt.expr.rewrite.simplify.KExprSimplifier
import io.ksmt.sort.KRealSort
import io.ksmt.sort.KSeqSort
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Real values are not reduced, so `1/2` and `2/4` are different expressions of the same value.
 * Sequence rules must not treat them as distinct elements.
 * */
class SeqRealElementsTest {
    private val ctx = KContext()

    private val half = ctx.mkRealNum(1, 2)
    private val sameHalf = ctx.mkRealNum(2, 4)
    private val third = ctx.mkRealNum(1, 3)

    private val a = ctx.mkSeqUnit(half)
    private val b = ctx.mkSeqUnit(sameHalf)
    private val empty = ctx.mkSeqEmpty(ctx.mkSeqSort(ctx.realSort))

    @Test
    fun testEqualValuesAreIdentical(): Unit = with(ctx) {
        val sort = mkSeqSort(realSort)
        assertEquals(mkSeqValue(sort, listOf(half)), mkSeqValue(sort, listOf(sameHalf)))
        assertEquals(mkSeqValue(sort, listOf(mkRealNum(-1, 2))), mkSeqValue(sort, listOf(mkRealNum(2, -4))))
        assertEquals(mkSeqValue(sort, listOf(mkRealNum(0, 1))), mkSeqValue(sort, listOf(mkRealNum(0, 7))))

        assertEquals(trueExpr, mkEq(a, b))
        assertEquals(trueExpr, mkEq(mkSeqUnit(a), mkSeqUnit(b)))
        assertEquals(falseExpr, mkDistinct(listOf(a, b)))
        assertEquals(falseExpr, mkEq(a, mkSeqUnit(third)))
    }

    @Test
    fun testContainment(): Unit = with(ctx) {
        assertEquals(trueExpr, mkSeqContains(a, b))
        assertEquals(trueExpr, mkSeqPrefixOf(a, b))
        assertEquals(trueExpr, mkSeqSuffixOf(a, b))
        assertEquals(trueExpr, mkSeqContains(mkSeqUnit(a), mkSeqUnit(b)))
        assertEquals(falseExpr, mkSeqContains(a, mkSeqUnit(third)))
    }

    @Test
    fun testSearchAndReplace(): Unit = with(ctx) {
        assertEquals(mkIntNum(0), mkSeqIndexOf(a, b, mkIntNum(0)))
        assertEquals(empty, mkSeqReplace(a, b, empty))
        assertEquals(empty, mkSeqReplaceAll(mkSeqConcat(a, b), b, empty))
    }

    /**
     * Units that were built without simplification keep their elements as they are.
     * */
    @Test
    fun testUnsimplifiedUnits(): Unit = with(ctx) {
        val unit: KExpr<KSeqSort<KRealSort>> = mkSeqUnitNoSimplify(sameHalf)

        assertEquals(trueExpr, mkSeqPrefixOf(unit, a))
        assertEquals(trueExpr, mkSeqPrefixOf(a, unit))
        assertEquals(trueExpr, mkSeqSuffixOf(unit, a))
        assertEquals(falseExpr, mkSeqPrefixOf(unit, mkSeqUnit(third)))
        assertEquals(trueExpr, KExprSimplifier(this).apply(mkEqNoSimplify(unit, a)))
    }
}
