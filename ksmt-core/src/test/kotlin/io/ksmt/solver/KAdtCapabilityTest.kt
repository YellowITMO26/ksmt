package io.ksmt.solver

import io.ksmt.expr.KExpr
import io.ksmt.sort.KBoolSort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration

class KAdtCapabilityTest {

    private class StubSolver : KSolver<KSolverConfiguration> {
        override fun configure(configurator: KSolverConfiguration.() -> Unit) = Unit
        override fun assert(expr: KExpr<KBoolSort>) = Unit
        override fun assertAndTrack(expr: KExpr<KBoolSort>) = Unit
        override fun push() = Unit
        override fun pop(n: UInt) = Unit
        override fun check(timeout: Duration): KSolverStatus = KSolverStatus.UNKNOWN
        override fun checkWithAssumptions(
            assumptions: List<KExpr<KBoolSort>>,
            timeout: Duration
        ): KSolverStatus = KSolverStatus.UNKNOWN

        override fun model(): KModel = error("not supported")
        override fun unsatCore(): List<KExpr<KBoolSort>> = emptyList()
        override fun reasonOfUnknown(): String = "stub"
        override fun interrupt() = Unit
        override fun close() = Unit
    }

    private val capability = KAdtCapability(
        solver = StubSolver::class,
        supportKind = KAdtSupportKind.Refined,
        supportedFeatures = setOf(KAdtFeature.Constructor, KAdtFeature.Recursive),
        notes = "stub backend"
    )

    @Test
    fun testSupportedFeatures(): Unit {
        assertTrue(capability.supports(KAdtFeature.Constructor))
        assertFalse(capability.supports(KAdtFeature.FieldInt))
        assertEquals(
            setOf(KAdtFeature.FieldInt, KAdtFeature.Tester),
            capability.unsupportedFeatures(listOf(KAdtFeature.Tester, KAdtFeature.FieldInt))
        )
    }

    @Test
    fun testUnsupportedFeatureIsRejectedBeforeCheck(): Unit {
        capability.requireSupported(listOf(KAdtFeature.Constructor))

        val exception = assertFailsWith<KSolverUnsupportedFeatureException> {
            capability.requireSupported(listOf(KAdtFeature.Constructor, KAdtFeature.FieldInt))
        }

        assertEquals(KAdtFeature.FieldInt, exception.feature)
        assertEquals(KAdtFeatureReason.UnsupportedByBackend, exception.reason)
        assertTrue(exception.message.orEmpty().contains("StubSolver"))
    }

    @Test
    fun testCapabilityIsBoundToSolverClass(): Unit {
        assertEquals(StubSolver::class, capability.solver)
        assertEquals(KAdtSupportKind.Refined, capability.supportKind)
    }

    @Test
    fun testPortableFeaturesDoNotContainExtendedOnes(): Unit {
        assertTrue(KAdtFeature.Constructor in KAdtPortableFeatures)
        assertTrue(KAdtFeature.Recursive in KAdtPortableFeatures)
        assertTrue(KAdtFeature.FieldBv in KAdtPortableFeatures)

        assertFalse(KAdtFeature.FieldInt in KAdtPortableFeatures)
        assertFalse(KAdtFeature.FieldReal in KAdtPortableFeatures)
        assertFalse(KAdtFeature.FieldFp in KAdtPortableFeatures)
        assertFalse(KAdtFeature.FieldArray in KAdtPortableFeatures)
        assertFalse(KAdtFeature.Quantified in KAdtPortableFeatures)
    }
}
