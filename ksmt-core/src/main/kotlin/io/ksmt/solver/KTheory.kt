package io.ksmt.solver

import io.ksmt.solver.KTheory.Array
import io.ksmt.solver.KTheory.BV
import io.ksmt.solver.KTheory.FP
import io.ksmt.solver.KTheory.LIA
import io.ksmt.solver.KTheory.LRA
import io.ksmt.solver.KTheory.NIA
import io.ksmt.solver.KTheory.NRA
import io.ksmt.solver.KTheory.Seq
import io.ksmt.solver.KTheory.UF

/**
 * SMT theory
 * */
enum class KTheory {
    UF, BV, FP, Array,
    LIA, NIA, LRA, NRA,

    /** Sequences. Their lengths and indices are integers, so a logic with [Seq] also includes [LIA]. */
    Seq
}

@Suppress("ComplexMethod", "ComplexCondition")
fun Set<KTheory>?.smtLib2String(quantifiersAllowed: Boolean = false): String = buildString {
    val theories = this@smtLib2String

    if (!quantifiersAllowed) {
        append("QF_")
    }

    if (theories == null) {
        append("ALL")
        return@buildString
    }

    if (theories.isEmpty()) {
        append("SAT")
        return@buildString
    }

    if (Array in theories) {
        if (theories.size == 1) {
            append("AX")
            return@buildString
        }
        append("A")
    }

    if (UF in theories) {
        append("UF")
    }

    if (BV in theories) {
        append("BV")
    }

    if (FP in theories) {
        append("FP")
    }

    if (Seq in theories) {
        append("S")
    }

    // sequence lengths and indices are integers
    val hasInt = LIA in theories || NIA in theories || Seq in theories
    val hasReal = LRA in theories || NRA in theories

    if (hasInt || hasReal) {
        val hasNonLinear = NIA in theories || NRA in theories

        if (hasNonLinear) {
            append("N")
        } else {
            append("L")
        }

        if (hasInt) {
            append("I")
        }

        if (hasReal) {
            append("R")
        }

        append("A")
    }
}
