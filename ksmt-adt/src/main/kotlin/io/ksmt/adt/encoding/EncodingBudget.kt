package io.ksmt.adt.encoding

import io.ksmt.adt.contract.KAdtEncodingLimit

internal class EncodingBudget {
    private var remaining = MAX_WORK

    fun charge(units: Long) {
        if (units < 0 || units > remaining) throw KAdtEncodingLimit()
        remaining -= units
    }

    fun pairs(size: Int) = charge(size.toLong() * (size - 1) / 2)

    companion object {
        private const val MAX_WORK = 1_000_000L
        const val MAX_DEPTH = 256
    }
}
