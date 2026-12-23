package io.ksmt.solver.z3

import io.ksmt.KContext
import io.ksmt.expr.KExpr
import io.ksmt.solver.KSolverStatus
import io.ksmt.sort.KBoolSort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Z3 keeps the values it chose for division by zero in its internal functions.
 * They are the only record of these values in a detached model.
 * */
class DivisionByZeroModelTest {
    private val ctx = KContext()

    @Test
    fun testRealDivisionByZeroIsInModel(): Unit = with(ctx) {
        val x = mkConst("x", realSort)
        val y = mkConst("y", realSort)
        checkModelDeclares(
            setOf("x", "y", "/0"),
            listOf(y eq mkRealNum(0), mkArithDiv(x, y) eq mkRealNum(3))
        )
    }

    @Test
    fun testIntDivisionByZeroIsInModel(): Unit = with(ctx) {
        val x = mkConst("x", intSort)
        val y = mkConst("y", intSort)
        checkModelDeclares(
            setOf("x", "y", "div0", "mod0"),
            listOf(y eq mkIntNum(0), mkArithDiv(x, y) eq mkIntNum(3), mkIntMod(x, y) eq mkIntNum(5))
        )
    }

    private fun checkModelDeclares(names: Set<String>, assertions: List<KExpr<KBoolSort>>) {
        KZ3Solver(ctx).use { solver ->
            solver.assert(assertions)
            assertEquals(KSolverStatus.SAT, solver.check())

            val model = solver.model()
            for (checkedModel in listOf(model, model.detach())) {
                assertEquals(names, checkedModel.declarations.map { it.name }.toSet())
                checkedModel.declarations.forEach { assertNotNull(checkedModel.interpretation(it), it.name) }
            }
        }
    }
}
