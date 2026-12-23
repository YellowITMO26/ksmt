package io.ksmt.solver.runner

import io.ksmt.solver.KAdtCapability
import io.ksmt.solver.KAdtFeature
import io.ksmt.solver.KAdtFeatureReason
import io.ksmt.solver.KAdtSupportKind
import io.ksmt.solver.KSolverUnsupportedFeatureException
import io.ksmt.solver.bitwuzla.KBitwuzlaAdtCapability
import io.ksmt.solver.bitwuzla.KBitwuzlaSolver
import io.ksmt.solver.cvc5.KCvc5AdtCapability
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.yices.KYicesAdtCapability
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.z3.KZ3AdtCapability
import io.ksmt.solver.z3.KZ3Solver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KAdtCapabilityDescriptorsTest {

    private val descriptors: List<KAdtCapability> = listOf(
        KZ3AdtCapability,
        KCvc5AdtCapability,
        KYicesAdtCapability,
        KBitwuzlaAdtCapability
    )

    @Test
    fun testEveryBackendHasOwnDescriptor(): Unit {
        assertEquals(4, descriptors.size, "one descriptor per backend is required")

        assertEquals(KZ3Solver::class, KZ3AdtCapability.solver)
        assertEquals(KCvc5Solver::class, KCvc5AdtCapability.solver)
        assertEquals(KYicesSolver::class, KYicesAdtCapability.solver)
        assertEquals(KBitwuzlaSolver::class, KBitwuzlaAdtCapability.solver)

        assertEquals(4, descriptors.map { it.solver }.toSet().size, "descriptors must not share a solver")
    }

    @Test
    fun testNativeBackendsSupportAllFeatures(): Unit {
        assertEquals(KAdtSupportKind.Native, KZ3AdtCapability.supportKind)
        assertEquals(KAdtSupportKind.Native, KCvc5AdtCapability.supportKind)

        val allFeatures = KAdtFeature.values().toSet()
        assertEquals(allFeatures, KZ3AdtCapability.supportedFeatures)
        assertEquals(allFeatures, KCvc5AdtCapability.supportedFeatures)
    }

    @Test
    fun testRefinedBackendsSupportPortableFragmentAndCoreFieldSorts(): Unit {
        for (capability in listOf(KYicesAdtCapability, KBitwuzlaAdtCapability)) {
            assertEquals(KAdtSupportKind.Refined, capability.supportKind)

            assertFalse(capability.supports(KAdtFeature.Quantified))

            assertTrue(capability.supports(KAdtFeature.Constructor))
            assertTrue(capability.supports(KAdtFeature.Recursive))
            assertTrue(capability.supports(KAdtFeature.Parametric))
        }

        // Field sorts follow the core solver theories: Yices has Int/Real/Arrays, Bitwuzla has FP.
        assertTrue(KYicesAdtCapability.supports(KAdtFeature.FieldInt))
        assertTrue(KYicesAdtCapability.supports(KAdtFeature.FieldReal))
        assertTrue(KYicesAdtCapability.supports(KAdtFeature.FieldArray))
        assertFalse(KYicesAdtCapability.supports(KAdtFeature.FieldFp))

        assertTrue(KBitwuzlaAdtCapability.supports(KAdtFeature.FieldFp))
        assertFalse(KBitwuzlaAdtCapability.supports(KAdtFeature.FieldInt))
        assertFalse(KBitwuzlaAdtCapability.supports(KAdtFeature.FieldReal))
        // Bitwuzla doesn't support functions with arrays in range.
        assertFalse(KBitwuzlaAdtCapability.supports(KAdtFeature.FieldArray))
    }

    @Test
    fun testNoGlobalLowestCommonDenominatorGate(): Unit {
        assertTrue(KZ3AdtCapability.supports(KAdtFeature.FieldArray))
        assertFalse(KBitwuzlaAdtCapability.supports(KAdtFeature.FieldArray))

        assertTrue(KCvc5AdtCapability.supports(KAdtFeature.FieldReal))
        assertTrue(KZ3AdtCapability.supports(KAdtFeature.Quantified))
    }

    @Test
    fun testRefinedBackendRejectsUnsupportedFeature(): Unit {
        KYicesAdtCapability.requireSupported(listOf(KAdtFeature.Constructor, KAdtFeature.Recursive))

        val exception = assertFailsWith<KSolverUnsupportedFeatureException> {
            KYicesAdtCapability.requireSupported(listOf(KAdtFeature.FieldFp))
        }

        assertEquals(KAdtFeature.FieldFp, exception.feature)
        assertEquals(KAdtFeatureReason.UnsupportedByBackend, exception.reason)
    }
}
