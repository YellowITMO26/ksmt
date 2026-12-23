package io.ksmt.solver

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

data class KAdtSolverOptions(
    val maxRefinements: UInt = DEFAULT_MAX_REFINEMENTS,

    val maxAdtValues: UInt = DEFAULT_MAX_ADT_VALUES,

    val totalBudget: Duration = DEFAULT_TOTAL_BUDGET
) {
    override fun toString(): String =
        "KAdtSolverOptions(maxRefinements=$maxRefinements, " +
                "maxAdtValues=$maxAdtValues, totalBudget=$totalBudget)"

    companion object {
        const val DEFAULT_MAX_REFINEMENTS: UInt = 32u
        const val DEFAULT_MAX_ADT_VALUES: UInt = 1024u

        val DEFAULT_TOTAL_BUDGET: Duration = 5.seconds

        val Default: KAdtSolverOptions = KAdtSolverOptions()
    }
}
