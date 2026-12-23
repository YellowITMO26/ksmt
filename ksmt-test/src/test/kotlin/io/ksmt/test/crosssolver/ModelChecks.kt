package io.ksmt.test.crosssolver

import io.ksmt.expr.KExpr
import io.ksmt.solver.KModel
import io.ksmt.sort.KBoolSort
import kotlin.test.assertEquals

/**
 * Assert that every assertion evaluates to true in the [model] (with model completion).
 * */
fun assertModelSatisfies(model: KModel, assertions: List<KExpr<KBoolSort>>) {
    for (assertion in assertions) {
        val value = model.eval(assertion, isComplete = true)
        assertEquals(assertion.ctx.trueExpr, value, "Model does not satisfy assertion: $assertion")
    }
}
