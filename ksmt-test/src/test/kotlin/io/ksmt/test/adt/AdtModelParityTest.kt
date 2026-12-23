package io.ksmt.test.adt

import io.ksmt.KContext
import io.ksmt.decl.KAdtSelectorDecl
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration
import io.ksmt.solver.bitwuzla.KBitwuzlaSolver
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.KBvSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.mkConst
import io.ksmt.utils.uncheckedCast
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

abstract class AdtModelParityTest : AdtConformanceTest() {
    @Test
    fun testModelContractOnEnum() {
        context().use { ctx ->
            withSolver(ctx) { solver ->
                val sort = ctx.mkAdtDefinition("ModelEnum") {
                    addConstructor("red")
                    addConstructor("green")
                    addConstructor("blue")
                }.selfSort

                val color = sort.mkConst("color")
                val red = ctx.mkAdtConstructorApp(sort.constructors[0], emptyList())
                val green = ctx.mkAdtConstructorApp(sort.constructors[1], emptyList())

                solver.assert(ctx.mkNot(ctx.mkEq(color, red)))
                solver.assert(ctx.mkNot(ctx.mkEq(color, green)))
                assertEquals(expectedStatus("model-enum"), solver.check(10.seconds))

                val model = solver.model()
                val value = model.eval(color, true)
                assertEquals(sort, value.sort)
                assertTrue(value is io.ksmt.expr.KAdtConstructorApp)

                val detached = model.detach()
                assertEquals(value, detached.eval(color, true))
            }
        }
    }

    @Test
    fun testModelContractOnList() {
        context().use { ctx ->
            withSolver(ctx) { solver ->
                val sort = ctx.mkAdtDefinition("ModelList") {
                    addConstructor("nil")
                    addConstructor("cons", "head" to ctx.mkBvSort(8u), "tail" to selfSort)
                }.selfSort

                val xs = sort.mkConst("xs")
                val nil = ctx.mkAdtConstructorApp(sort.constructors[0], emptyList())
                val tail = ctx.mkAdtConstructorApp(
                    sort.constructors[1],
                    listOf(ctx.mkBv(2, 8u), nil)
                )
                val value = ctx.mkAdtConstructorApp(
                    sort.constructors[1],
                    listOf(ctx.mkBv(1, 8u), tail)
                )

                solver.assert(ctx.mkEq(xs, value))
                assertEquals(expectedStatus("model-list"), solver.check(10.seconds))

                val model = solver.model()
                assertEquals(value, model.eval(xs, true))
                assertEquals(value, model.detach().eval(xs, true))
            }
        }
    }

    @Test
    fun testWrongConstructorSelectorIsStable() {
        context().use { ctx ->
            withSolver(ctx) { solver ->
                val sort = ctx.mkAdtDefinition("ModelSelectorList") {
                    addConstructor("nil")
                    addConstructor("cons", "head" to ctx.mkBvSort(8u), "tail" to selfSort)
                }.selfSort

                val nil = ctx.mkAdtConstructorApp(sort.constructors[0], emptyList())
                val selector: KAdtSelectorDecl<KBvSort> = sort.constructors[1].selectors[0].uncheckedCast()
                val head = ctx.mkAdtSelectorApp(selector, nil)

                solver.assert(ctx.mkEq(head, ctx.mkBv(2, 8u)))
                assertEquals(expectedStatus("wrong-constructor-selector"), solver.check(10.seconds))

                val model = solver.model()
                val value = model.eval(head, true)
                assertEquals(ctx.mkBvSort(8u), value.sort)
                assertEquals(value, model.detach().eval(head, true))
            }
        }
    }

    @Test
    fun testUserUninterpretedSortUniversePreserved() {
        context().use { ctx ->
            withSolver(ctx) { solver ->
                val userSort = ctx.mkUninterpretedSort("ModelUserSort")
                val userValue = userSort.mkConst("userValue")
                val predicate = ctx.mkFuncDecl("userPredicate", ctx.boolSort, listOf(userSort))

                solver.assert(predicate.apply(listOf(userValue)))
                assertEquals(expectedStatus("user-uninterpreted-sort"), solver.check(10.seconds))

                val model = solver.model()
                assertTrue(userSort in model.uninterpretedSorts)
                val universe = model.uninterpretedSortUniverse(userSort)
                assertTrue(!universe.isNullOrEmpty())
                val evaluated = model.eval(userValue, true)
                assertEquals(userSort, evaluated.sort)

                val detached = model.detach()
                assertEquals(evaluated, detached.eval(userValue, true))
                assertEquals(universe, detached.uninterpretedSortUniverse(userSort))
            }
        }
    }
}

class Z3AdtModelParityTest : AdtModelParityTest() {
    override val solverClass: KClass<out KSolver<*>> = KZ3Solver::class
}

class Cvc5AdtModelParityTest : AdtModelParityTest() {
    override val solverClass: KClass<out KSolver<*>> = KCvc5Solver::class
}

class Yices2AdtModelParityTest : AdtModelParityTest() {
    override val solverClass: KClass<out KSolver<*>> = KYicesSolver::class
}

class BitwuzlaAdtModelParityTest : AdtModelParityTest() {
    override val solverClass: KClass<out KSolver<*>> = KBitwuzlaSolver::class
}
