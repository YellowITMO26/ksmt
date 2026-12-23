package io.ksmt.utils

import io.ksmt.KContext
import io.ksmt.solver.KTheory
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KExprTheoryRequirementTest {

    @Test
    fun sequenceTermsRequireSequences(): Unit = with(KContext()) {
        val x = mkConst("x", mkSeqSort(intSort))
        val requirement = KExprTheoryRequirement(this).also { it.apply(x.len eq mkIntNum(2)) }

        assertTrue(KTheory.Seq in requirement.usedTheories)
    }

    @Test
    fun nestedSequenceSortRequiresSequences(): Unit = with(KContext()) {
        val f = mkFuncDecl("f", boolSort, listOf(mkArraySort(intSort, mkSeqSort(boolSort))))
        val a = mkConst("a", mkArraySort(intSort, mkSeqSort(boolSort)))
        val requirement = KExprTheoryRequirement(this).also { it.apply(f.apply(listOf(a))) }

        assertTrue(KTheory.Seq in requirement.usedTheories)
    }

    @Test
    fun termsWithoutSequencesDoNotRequireSequences(): Unit = with(KContext()) {
        val x = mkConst("x", intSort)
        val requirement = KExprTheoryRequirement(this).also { it.apply(x eq mkIntNum(2)) }

        assertFalse(KTheory.Seq in requirement.usedTheories)
    }
}
