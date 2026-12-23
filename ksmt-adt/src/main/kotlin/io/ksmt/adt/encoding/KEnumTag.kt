package io.ksmt.adt.encoding

import io.ksmt.KContext
import io.ksmt.expr.KExpr
import io.ksmt.sort.KBvSort

internal fun enumTagWidth(count: Int): UInt =
    (Int.SIZE_BITS - (count - 1).countLeadingZeroBits()).coerceAtLeast(1).toUInt()

internal fun enumTagRangeGuard(ctx: KContext, tag: KExpr<KBvSort>, count: Int): Formula? {
    val width = tag.sort.sizeBits
    if (count.toLong() >= (1L shl width.toInt())) return null
    return ctx.mkBvUnsignedLessExpr(tag, ctx.mkBv(count, width))
}
