package io.ksmt.adt

import io.ksmt.solver.KAdtFeature
import io.ksmt.solver.KAdtFeatureReason
import io.ksmt.solver.KAdtSolverOptions
import io.ksmt.solver.KSolverUnsupportedFeatureException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class KAdtSolverOptionsTest {

    @Test
    fun testDefaultsAreSafe(): Unit {
        val options = KAdtSolverOptions.Default

        assertEquals(KAdtSolverOptions.DEFAULT_MAX_REFINEMENTS, options.maxRefinements)
        assertEquals(KAdtSolverOptions.DEFAULT_MAX_ADT_VALUES, options.maxAdtValues)
        assertEquals(KAdtSolverOptions.DEFAULT_TOTAL_BUDGET, options.totalBudget)

        assertTrue(options.maxRefinements > 0u)
        assertTrue(options.maxAdtValues > 0u)
    }

    @Test
    fun testOptionsAreImmutableValueObjects(): Unit {
        val custom = KAdtSolverOptions(maxRefinements = 8u)

        assertEquals(8u, custom.maxRefinements)
        assertNotEquals(KAdtSolverOptions.Default, custom)

        val copy = custom.copy(maxRefinements = 16u)
        assertEquals(16u, copy.maxRefinements)
        assertEquals(8u, custom.maxRefinements, "original options must not be modified")
    }

    @Test
    fun testFeatureExceptionCarriesVocabulary(): Unit {
        val exception = KSolverUnsupportedFeatureException(
            "unsupported",
            KAdtFeature.FieldArray,
            KAdtFeatureReason.RefinementRequired
        )

        assertEquals(KAdtFeature.FieldArray, exception.feature)
        assertEquals(KAdtFeatureReason.RefinementRequired, exception.reason)
        assertEquals("unsupported", exception.message)

        val legacy = KSolverUnsupportedFeatureException("unsupported")
        assertEquals(null, legacy.feature)
        assertEquals(null, legacy.reason)
    }
}
