package io.ksmt.adt.contract

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds

internal class KAdtDeadline(timeout: Duration, totalBudget: Duration) {
    private val started = System.nanoTime()
    private val limit = minOf(timeout, totalBudget)

    fun remaining(): Duration {
        if (limit == Duration.INFINITE) return Duration.INFINITE
        return limit - (System.nanoTime() - started).nanoseconds
    }

    fun isExpired(): Boolean = limit != Duration.INFINITE && remaining() <= Duration.ZERO

    fun backendBudget(): Duration = remaining().inWholeMilliseconds.milliseconds
}
