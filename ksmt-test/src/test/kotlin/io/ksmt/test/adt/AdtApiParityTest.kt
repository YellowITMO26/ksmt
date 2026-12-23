package io.ksmt.test.adt

import io.ksmt.KContext
import io.ksmt.decl.KAdtSelectorDecl
import io.ksmt.decl.KAdtUpdateFieldDecl
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration
import io.ksmt.solver.KSolverUnsupportedFeatureException
import io.ksmt.solver.bitwuzla.KBitwuzlaSolver
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KBvSort
import io.ksmt.sort.KSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.mkConst
import io.ksmt.utils.uncheckedCast
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds

abstract class AdtApiParityTest : AdtConformanceTest() {
    @Test
    fun testEnumSatAndUnsat() {
        context().use { ctx ->
            withSolver(ctx) { solver ->
                val sort = ctx.mkAdtDefinition("ApiEnum") {
                    addConstructor("red")
                    addConstructor("green")
                    addConstructor("blue")
                }.selfSort

                val color = sort.mkConst("color")
                val red = ctx.mkAdtConstructorApp(sort.constructors[0], emptyList())
                val green = ctx.mkAdtConstructorApp(sort.constructors[1], emptyList())
                val blue = ctx.mkAdtConstructorApp(sort.constructors[2], emptyList())

                solver.push()
                solver.assert(ctx.mkNot(ctx.mkEq(color, red)))
                solver.assert(ctx.mkNot(ctx.mkEq(color, green)))
                solver.assert(ctx.mkNot(ctx.mkEq(color, blue)))
                assertEquals(expectedStatus("enum-exhaustiveness"), solver.check(10.seconds))
                solver.pop()

                solver.push()
                solver.assert(ctx.mkAdtTesterApp(sort.constructors[0].tester, color))
                solver.assert(ctx.mkAdtTesterApp(sort.constructors[1].tester, color))
                assertEquals(expectedStatus("enum-disjointness"), solver.check(10.seconds))
                solver.pop()

                solver.push()
                solver.assert(ctx.mkEq(color, red))
                assertEquals(expectedStatus("enum-equality"), solver.check(10.seconds))
                solver.pop()
            }
        }
    }

    @Test
    fun testProductInjectivityAndDisjointness() {
        context().use { ctx ->
            withSolver(ctx) { solver ->
                val sort = ctx.mkAdtDefinition("ApiPair") {
                    addConstructor("pair", "fst" to ctx.mkBvSort(8u), "snd" to ctx.boolSort)
                }.selfSort

                val pair = sort.mkConst("pair")
                val constructor = sort.constructors.single()
                val value = ctx.mkAdtConstructorApp(
                    constructor,
                    listOf(ctx.mkBv(1, 8u), ctx.trueExpr)
                )
                val differentValue = ctx.mkAdtConstructorApp(
                    constructor,
                    listOf(ctx.mkBv(1, 8u), ctx.falseExpr)
                )
                val fstSelector: KAdtSelectorDecl<KBvSort> = constructor.selectors[0].uncheckedCast()
                val sndSelector: KAdtSelectorDecl<KBoolSort> = constructor.selectors[1].uncheckedCast()

                solver.push()
                solver.assert(ctx.mkAdtTesterApp(constructor.tester, pair))
                solver.assert(ctx.mkEq(ctx.mkAdtSelectorApp(fstSelector, pair), ctx.mkBv(1, 8u)))
                solver.assert(ctx.mkEq(ctx.mkAdtSelectorApp(sndSelector, pair), ctx.trueExpr))
                solver.assert(ctx.mkNot(ctx.mkEq(pair, value)))
                assertEquals(expectedStatus("product-injectivity"), solver.check(10.seconds))
                solver.pop()

                solver.push()
                solver.assert(ctx.mkEq(pair, value))
                solver.assert(ctx.mkEq(pair, differentValue))
                assertEquals(expectedStatus("product-disjointness"), solver.check(10.seconds))
                solver.pop()

                solver.push()
                solver.assert(ctx.mkEq(pair, value))
                solver.assert(ctx.mkEq(ctx.mkAdtSelectorApp(fstSelector, pair), ctx.mkBv(1, 8u)))
                solver.assert(ctx.mkEq(ctx.mkAdtSelectorApp(sndSelector, pair), ctx.trueExpr))
                assertEquals(expectedStatus("product-nested-fields"), solver.check(10.seconds))
                solver.pop()
            }
        }
    }

    @Test
    fun testParametricInstance() {
        context().use { ctx ->
            withSolver(ctx) { solver ->
                val boxSort = ctx.mkAdtDefinitions {
                    val box = declare("ApiBox", "T")
                    box.define {
                        addConstructor("box", "value" to box.typeParameters[0])
                    }
                }.single().sort(ctx.boolSort)

                val box = boxSort.mkConst("box")
                val value = ctx.mkAdtConstructorApp(
                    boxSort.constructors.single(),
                    listOf(ctx.trueExpr)
                )

                solver.assert(ctx.mkEq(box, value))
                assertEquals(expectedStatus("parametric-instance"), solver.check(10.seconds))
            }
        }
    }

    @Test
    fun testUpdateField() {
        context().use { ctx ->
            withSolver(ctx) { solver ->
                val sort = ctx.mkAdtDefinition("ApiUpdatePair") {
                    addConstructor("pair", "fst" to ctx.mkBvSort(8u), "snd" to ctx.boolSort)
                }.selfSort

                val pair = sort.mkConst("pair")
                val constructor = sort.constructors.single()
                val original = ctx.mkAdtConstructorApp(
                    constructor,
                    listOf(ctx.mkBv(1, 8u), ctx.trueExpr)
                )
                val updated = ctx.mkAdtConstructorApp(
                    constructor,
                    listOf(ctx.mkBv(2, 8u), ctx.trueExpr)
                )
                val updater: KAdtUpdateFieldDecl<KBvSort> = constructor.updaters[0].uncheckedCast()

                solver.assert(ctx.mkEq(pair, original))
                solver.assert(
                    ctx.mkEq(
                        ctx.mkAdtUpdateFieldApp(updater, pair, ctx.mkBv(2, 8u)),
                        updated
                    )
                )
                assertEquals(expectedStatus("update-field"), solver.check(10.seconds))
            }
        }
    }

    @Test
    fun testUnsupportedFields() {
        context().use { ctx ->
            withSolver(ctx) { solver ->
                unsupportedFieldCases(ctx).forEach { (case, formula) ->
                    if (expectUnsupported(case)) {
                        assertFailsWith<KSolverUnsupportedFeatureException> {
                            solver.assert(formula)
                        }
                    } else {
                        solver.push()
                        solver.assert(formula)
                        assertEquals(expectedStatus(case), solver.check(10.seconds))
                        solver.pop()
                    }
                }
            }
        }
    }

    @Test
    fun testMalformedArrayField() {
        context().use { ctx ->
            withSolver(ctx) { solver ->
                val pairSort = ctx.mkAdtDefinition("ApiMalformedPair") {
                    addConstructor("pair", "fst" to ctx.mkBvSort(8u), "snd" to ctx.boolSort)
                }.selfSort
                val arraySort = ctx.mkArraySort(pairSort, ctx.boolSort)
                val boxSort = ctx.mkAdtDefinitions {
                    val box = declare("ApiMalformedBox", "T")
                    box.define {
                        addConstructor("box", "value" to box.typeParameters[0])
                    }
                }.single().sort(arraySort)

                val box = boxSort.mkConst("box")
                val formula = ctx.mkEq(box, box)

                if (expectUnsupported("malformed-array-field")) {
                    assertFailsWith<KSolverUnsupportedFeatureException> {
                        solver.assert(formula)
                    }
                } else {
                    solver.assert(formula)
                    assertEquals(expectedStatus("malformed-array-field"), solver.check(10.seconds))
                }
            }
        }
    }

    private fun unsupportedFieldCases(ctx: KContext): List<Pair<String, io.ksmt.expr.KExpr<io.ksmt.sort.KBoolSort>>> {
        val cases = listOf(
            "unsupported-int-field" to ctx.mkIntSort(),
            "unsupported-real-field" to ctx.mkRealSort(),
            "unsupported-fp-field" to ctx.mkFpSort(5u, 11u),
            "unsupported-array-field" to ctx.mkArraySort(ctx.mkBvSort(8u), ctx.boolSort)
        )
        return cases.map { (case, sort) ->
            val boxSort = ctx.mkAdtDefinitions {
                val box = declare("ApiUnsupportedBox_${case.substringAfterLast('-')}", "T")
                box.define {
                    addConstructor("box", "value" to box.typeParameters[0])
                }
            }.single().sort(sort)
            val box = boxSort.mkConst("box")
            case to ctx.mkEq(box, box)
        }
    }
}

class Z3AdtApiParityTest : AdtApiParityTest() {
    override val solverClass: KClass<out KSolver<*>> = KZ3Solver::class
}

class Cvc5AdtApiParityTest : AdtApiParityTest() {
    override val solverClass: KClass<out KSolver<*>> = KCvc5Solver::class
}

class Yices2AdtApiParityTest : AdtApiParityTest() {
    override val solverClass: KClass<out KSolver<*>> = KYicesSolver::class
}

class BitwuzlaAdtApiParityTest : AdtApiParityTest() {
    override val solverClass: KClass<out KSolver<*>> = KBitwuzlaSolver::class
}
