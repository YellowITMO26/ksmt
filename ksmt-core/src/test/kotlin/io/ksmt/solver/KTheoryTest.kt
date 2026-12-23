package io.ksmt.solver

import io.ksmt.solver.KTheory.Array
import io.ksmt.solver.KTheory.LRA
import io.ksmt.solver.KTheory.NIA
import io.ksmt.solver.KTheory.Seq
import io.ksmt.solver.KTheory.UF
import kotlin.test.Test
import kotlin.test.assertEquals

class KTheoryTest {

    /** Sequence lengths and indices are integers, so a sequence logic always has integer arithmetic. */
    @Test
    fun sequencesAloneGiveStringsLogicWithIntegers() {
        assertEquals("QF_SLIA", setOf(Seq).smtLib2String(quantifiersAllowed = false))
        assertEquals("SLIA", setOf(Seq).smtLib2String(quantifiersAllowed = true))
    }

    @Test
    fun sequencesCombineWithOtherTheories() {
        assertEquals("QF_AUFSNIA", setOf(Seq, Array, UF, NIA).smtLib2String(quantifiersAllowed = false))
        assertEquals("QF_SLIRA", setOf(Seq, LRA).smtLib2String(quantifiersAllowed = false))
    }
}
