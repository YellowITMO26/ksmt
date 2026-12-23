package io.ksmt.test.adt

import io.ksmt.KContext
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration
import io.ksmt.solver.bitwuzla.KBitwuzlaSolver
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.mkConst
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds

abstract class AdtPerformanceSmokeTest : AdtConformanceTest() {
    @Test
    fun testPerformanceSmoke() {
        context().use { ctx ->
            withSolver(ctx) { solver ->
                val cases = performanceCases(ctx)

                cases.forEach { (name, formula) ->
                    solver.push()
                    solver.assert(formula)
                    val start = System.nanoTime()
                    solver.check(10.seconds)
                    val elapsedMs = (System.nanoTime() - start) / 1_000_000
                    println("ADT_SMOKE solver=${solverClass.simpleName} case=$name timeMs=$elapsedMs")
                    solver.pop()
                }
            }
        }
    }

    private fun performanceCases(ctx: KContext): List<Pair<String, io.ksmt.expr.KExpr<io.ksmt.sort.KBoolSort>>> {
        val enumSort = ctx.mkAdtDefinition("SmokeEnum") {
            addConstructor("red")
            addConstructor("green")
            addConstructor("blue")
        }.selfSort
        val color = enumSort.mkConst("color")
        val red = ctx.mkAdtConstructorApp(enumSort.constructors[0], emptyList())

        val pairSort = ctx.mkAdtDefinition("SmokePair") {
            addConstructor("pair", "fst" to ctx.mkBvSort(8u), "snd" to ctx.boolSort)
        }.selfSort
        val pair = pairSort.mkConst("pair")
        val pairValue = ctx.mkAdtConstructorApp(
            pairSort.constructors.single(),
            listOf(ctx.mkBv(1, 8u), ctx.trueExpr)
        )

        val listSort = ctx.mkAdtDefinition("SmokeList") {
            addConstructor("nil")
            addConstructor("cons", "head" to ctx.mkBvSort(8u), "tail" to selfSort)
        }.selfSort
        val xs = listSort.mkConst("xs")
        val nil = ctx.mkAdtConstructorApp(listSort.constructors[0], emptyList())
        val listValue = ctx.mkAdtConstructorApp(
            listSort.constructors[1],
            listOf(ctx.mkBv(1, 8u), nil)
        )

        return listOf(
            "enum-equality" to ctx.mkEq(color, red),
            "product-value" to ctx.mkEq(pair, pairValue),
            "list-value" to ctx.mkEq(xs, listValue)
        )
    }
}

class Z3AdtPerformanceSmokeTest : AdtPerformanceSmokeTest() {
    override val solverClass: KClass<out KSolver<*>> = KZ3Solver::class
}

class Cvc5AdtPerformanceSmokeTest : AdtPerformanceSmokeTest() {
    override val solverClass: KClass<out KSolver<*>> = KCvc5Solver::class
}

class Yices2AdtPerformanceSmokeTest : AdtPerformanceSmokeTest() {
    override val solverClass: KClass<out KSolver<*>> = KYicesSolver::class
}

class BitwuzlaAdtPerformanceSmokeTest : AdtPerformanceSmokeTest() {
    override val solverClass: KClass<out KSolver<*>> = KBitwuzlaSolver::class
}
