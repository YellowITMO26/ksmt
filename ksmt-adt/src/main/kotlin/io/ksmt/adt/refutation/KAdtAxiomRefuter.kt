package io.ksmt.adt.refutation

import io.ksmt.adt.cegar.KAdtAxiomGenerator
import io.ksmt.adt.cegar.KAdtLemma

internal class KAdtAxiomRefuter(private val generator: KAdtAxiomGenerator) : KAdtModelRefuter {
    override fun refute(candidate: KAdtCandidate): List<KAdtLemma> {
        val violated = candidate.verdict as? KAdtVerdict.Violated ?: return emptyList()
        return AdtTermCollector.collect(generator.ctx, listOf(violated.formula)).flatMap(generator::saturationLemmas)
    }
}
