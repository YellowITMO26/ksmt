package io.ksmt.solver.runner.adt

import io.ksmt.KContext
import io.ksmt.decl.KAdtSelectorDecl
import io.ksmt.decl.KAdtUpdateFieldDecl
import io.ksmt.expr.KAdtConstructorApp
import io.ksmt.expr.KExpr
import io.ksmt.solver.KAdtSolverOptions
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.KSolverUnsupportedFeatureException
import io.ksmt.solver.KTheory
import io.ksmt.solver.bitwuzla.KBitwuzlaSolver
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.runner.KSolverRunnerManager
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KBvSort
import io.ksmt.sort.KSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.mkConst
import io.ksmt.utils.uncheckedCast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.reflect.KClass
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class AdtBitwuzlaRunnerIntegrationTest {
    private fun context() = KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY)

    private fun enumSort(ctx: KContext): KAdtSort = ctx.mkAdtDefinition("BitwuzlaEnum") {
        addConstructor("red")
        addConstructor("green")
        addConstructor("blue")
    }.selfSort

    private fun pairSort(ctx: KContext): KAdtSort = ctx.mkAdtDefinition("BitwuzlaPair") {
        addConstructor("pair", "fst" to ctx.mkBvSort(8u), "snd" to ctx.boolSort)
    }.selfSort

    private fun listSort(ctx: KContext): KAdtSort = ctx.mkAdtDefinition("BitwuzlaList") {
        addConstructor("nil")
        addConstructor("cons", "head" to ctx.mkBvSort(8u), "tail" to selfSort)
    }.selfSort

    private fun boxSort(ctx: KContext, fieldSort: KSort): KAdtSort = ctx.mkAdtDefinitions {
        val box = declare("BitwuzlaBox", "T")
        box.define {
            addConstructor("box", "value" to box.typeParameters[0])
        }
    }.single().sort(fieldSort)

    private fun ctor(
        ctx: KContext,
        sort: KAdtSort,
        index: Int,
        args: List<KExpr<*>> = emptyList()
    ): KAdtConstructorApp {
        val constructor = sort.constructors[index]
        return ctx.mkAdtConstructorAppNoSimplify(constructor, args)
    }

    @Test
    fun bitwuzlaAdtModelAndUnsatCoreThroughRunner() {
        KSolverRunnerManager(workerPoolSize = 2).use { manager ->
            context().use { ctx ->
                manager.createSolver(ctx, KBitwuzlaSolver::class).use { solver ->
                    val sort = enumSort(ctx)
                    val color = sort.mkConst("color")
                    val red = ctor(ctx, sort, 0)
                    val green = ctor(ctx, sort, 1)
                    val blue = ctor(ctx, sort, 2)

                    solver.assert(ctx.mkNot(ctx.mkEq(color, red)))
                    solver.assert(ctx.mkNot(ctx.mkEq(color, green)))
                    assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                    val model = solver.model()
                    assertEquals(blue, model.eval(color, true))
                    assertEquals(blue, model.detach().eval(color, true))

                    solver.assert(ctx.mkNot(ctx.mkEq(color, blue)))
                    assertEquals(KSolverStatus.UNSAT, solver.check(10.seconds))
                }
            }
        }
    }

    @Test
    fun bitwuzlaProductUnsatCoreContainsOnlyOriginalFormulas() {
        KSolverRunnerManager(workerPoolSize = 2).use { manager ->
            context().use { ctx ->
                manager.createSolver(ctx, KBitwuzlaSolver::class).use { solver ->
                    val sort = pairSort(ctx)
                    val pair = sort.mkConst("pair")
                    val constructor = sort.constructors.single()
                    val value = ctor(ctx, sort, 0, listOf(ctx.mkBv(1, 8u), ctx.trueExpr))
                    val fstSelector: KAdtSelectorDecl<KBvSort> = constructor.selectors[0].uncheckedCast()
                    val sndSelector: KAdtSelectorDecl<KBoolSort> = constructor.selectors[1].uncheckedCast()
                    val formulas = listOf(
                        ctx.mkAdtTesterApp(constructor.tester, pair),
                        ctx.mkEq(ctx.mkAdtSelectorApp(fstSelector, pair), ctx.mkBv(1, 8u)),
                        ctx.mkEq(ctx.mkAdtSelectorApp(sndSelector, pair), ctx.trueExpr),
                        ctx.mkNot(ctx.mkEq(pair, value))
                    )
                    formulas.forEach { solver.assertAndTrack(it) }
                    assertEquals(KSolverStatus.UNSAT, solver.check(10.seconds))
                    val core = solver.unsatCore()
                    assertTrue(core.isNotEmpty())
                    assertTrue(core.all { it in formulas })
                }
            }
        }
    }

    @Test
    fun bitwuzlaListPushPopAndModel() {
        KSolverRunnerManager(workerPoolSize = 2).use { manager ->
            context().use { ctx ->
                manager.createSolver(ctx, KBitwuzlaSolver::class).use { solver ->
                    val sort = listSort(ctx)
                    val xs = sort.mkConst("xs")
                    val nil = ctor(ctx, sort, 0)
                    val tail = ctor(ctx, sort, 1, listOf(ctx.mkBv(2, 8u), nil))
                    val value = ctor(ctx, sort, 1, listOf(ctx.mkBv(1, 8u), tail))
                    solver.assert(ctx.mkEq(xs, value))
                    assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                    assertEquals(value, solver.model().eval(xs, true))

                    solver.push()
                    solver.assert(ctx.mkNot(ctx.mkEq(xs, value)))
                    assertEquals(KSolverStatus.UNSAT, solver.check(10.seconds))
                    solver.pop()
                    assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                    assertEquals(value, solver.model().eval(xs, true))
                }
            }
        }
    }

    @Test
    fun bitwuzlaUpdateFieldAndMutualAdtThroughRunner() {
        KSolverRunnerManager(workerPoolSize = 2).use { manager ->
            context().use { ctx ->
                manager.createSolver(ctx, KBitwuzlaSolver::class).use { solver ->
                    val pairSort = pairSort(ctx)
                    val pair = pairSort.mkConst("pair")
                    val constructor = pairSort.constructors.single()
                    val value = ctor(
                        ctx, pairSort, 0,
                        listOf(ctx.mkBv(1, 8u), ctx.trueExpr)
                    )
                    val updater: KAdtUpdateFieldDecl<KBvSort> =
                        constructor.updaters[0].uncheckedCast()
                    val updatedValue = ctor(
                        ctx, pairSort, 0,
                        listOf(ctx.mkBv(2, 8u), ctx.trueExpr)
                    )

                    solver.assert(ctx.mkEq(pair, value))
                    solver.assert(
                        ctx.mkEq(
                            ctx.mkAdtUpdateFieldApp(
                                updater, pair, ctx.mkBv(2, 8u)
                            ),
                            updatedValue
                        )
                    )
                    assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                    assertEquals(value, solver.model().eval(pair, true))

                    val definitions = ctx.mkAdtDefinitions {
                        val tree = declare("BitwuzlaTree")
                        val forest = declare("BitwuzlaForest")

                        tree.define {
                            addConstructor("leaf")
                            addConstructor("node", "children" to forest.sort())
                        }
                        forest.define {
                            addConstructor("empty")
                            addConstructor("tree", "head" to tree.selfSort, "tail" to selfSort)
                        }
                    }
                    val treeSort = definitions[0].selfSort
                    val forestSort = definitions[1].selfSort
                    val leaf = ctor(ctx, treeSort, 0)
                    val empty = ctor(ctx, forestSort, 0)
                    val forest = ctor(ctx, forestSort, 1, listOf(leaf, empty))
                    val treeValue = ctor(ctx, treeSort, 1, listOf(forest))
                    val tree = treeSort.mkConst("tree")

                    solver.push()
                    solver.assert(ctx.mkEq(tree, treeValue))
                    assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                    assertEquals(treeValue, solver.model().eval(tree, true))
                    solver.pop()
                }
            }
        }
    }

    @Test
    fun bitwuzlaArrayAdtAndDatatypeTheoryAreSupported() {
        KSolverRunnerManager(workerPoolSize = 2).use { manager ->
            context().use { ctx ->
                manager.createSolver(ctx, KBitwuzlaSolver::class).use { solver ->
                    solver.configure {
                        optimizeForTheories(setOf(KTheory.DT))
                    }

                    val sort = pairSort(ctx)
                    val value = ctor(ctx, sort, 0, listOf(ctx.mkBv(1, 8u), ctx.trueExpr))
                    val arraySort = ctx.mkArraySort(ctx.mkBvSort(8u), sort)
                    val array = arraySort.mkConst("array")
                    val selected = ctx.mkArraySelect(array, ctx.mkBv(1, 8u))
                    solver.assert(ctx.mkEq(selected, value))
                    assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                    assertEquals(value, solver.model().eval(selected, true))
                }
            }
        }
    }

    @Test
    fun bitwuzlaAdtOptionsReachWorker() {
        KSolverRunnerManager(workerPoolSize = 2).use { manager ->
            context().use { ctx ->
                val sort = enumSort(ctx)
                val color = sort.mkConst("color")
                val red = ctor(ctx, sort, 0)
                val formula = ctx.mkEq(color, red)

                manager.createSolver(ctx, KBitwuzlaSolver::class).use { solver ->
                    solver.assert(formula)
                    assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                }

                manager.createSolver(
                    ctx, KBitwuzlaSolver::class,
                    KAdtSolverOptions(maxAdtValues = 0u)
                ).use { solver ->
                    solver.assert(formula)
                    assertEquals(KSolverStatus.UNKNOWN, solver.check(10.seconds))
                    assertEquals("adt:refinement-budget", solver.reasonOfUnknown())
                }
            }
        }
    }

    @Test
    fun bitwuzlaUnsupportedFieldsFailBeforeCheck() {
        KSolverRunnerManager(workerPoolSize = 2).use { manager ->
            context().use { ctx ->
                manager.createSolver(ctx, KBitwuzlaSolver::class).use { solver ->
                    val intBox = boxSort(ctx, ctx.mkIntSort()).mkConst("intBox")
                    val realBox = boxSort(ctx, ctx.mkRealSort()).mkConst("realBox")
                    val fpBox = boxSort(ctx, ctx.mkFpSort(5u, 11u)).mkConst("fpBox")
                    val arrayBox = boxSort(
                        ctx, ctx.mkArraySort(ctx.mkBvSort(8u), ctx.boolSort)
                    ).mkConst("arrayBox")

                    val unsupported = listOf(intBox, realBox, arrayBox)
                    unsupported.forEach { box ->
                        assertFailsWith<KSolverUnsupportedFeatureException> {
                            solver.assert(ctx.mkEq(box, box))
                        }
                    }

                    // Bitwuzla core supports FP, so FP field sorts are accepted.
                    solver.push()
                    solver.assert(ctx.mkEq(fpBox, fpBox))
                    assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                    solver.pop()

                    val supportedSort = enumSort(ctx)
                    val supported = supportedSort.mkConst("color")
                    solver.assert(ctx.mkEq(supported, ctor(ctx, supportedSort, 0)))
                    assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                }
            }
        }
    }

    @Test
    fun goldenAdtParityOnAllBackends() {
        KSolverRunnerManager(workerPoolSize = 4).use { manager ->
            context().use { ctx ->
                val solvers = listOf(
                    KZ3Solver::class,
                    KCvc5Solver::class,
                    KYicesSolver::class,
                    KBitwuzlaSolver::class
                )
                solvers.forEach { rawSolverClass ->
                    @Suppress("UNCHECKED_CAST")
                    val solverClass = rawSolverClass as KClass<out KSolver<KSolverConfiguration>>
                    manager.createSolver(ctx, solverClass).use { solver ->
                        checkEnumParity(ctx, solver)
                        checkProductParity(ctx, solver)
                        checkBoxParity(ctx, solver)
                    }
                }
            }
        }
    }

    private fun checkEnumParity(ctx: KContext, solver: KSolver<KSolverConfiguration>) {
        solver.push()
        val enum = enumSort(ctx)
        val color = enum.mkConst("color")
        val red = ctor(ctx, enum, 0)
        val green = ctor(ctx, enum, 1)
        val blue = ctor(ctx, enum, 2)
        solver.assert(ctx.mkNot(ctx.mkEq(color, red)))
        solver.assert(ctx.mkNot(ctx.mkEq(color, green)))
        assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
        assertEquals(blue, solver.model().eval(color, true))

        solver.assert(ctx.mkNot(ctx.mkEq(color, blue)))
        assertEquals(KSolverStatus.UNSAT, solver.check(10.seconds))
        solver.pop()
    }

    private fun checkProductParity(ctx: KContext, solver: KSolver<KSolverConfiguration>) {
        solver.push()
        val currentPairSort = pairSort(ctx)
        val pair = currentPairSort.mkConst("pair")
        val constructor = currentPairSort.constructors.single()
        val pairValue = ctor(
            ctx, currentPairSort, 0,
            listOf(ctx.mkBv(1, 8u), ctx.trueExpr)
        )
        val fstSelector: KAdtSelectorDecl<KBvSort> = constructor.selectors[0].uncheckedCast()
        val sndSelector: KAdtSelectorDecl<KBoolSort> = constructor.selectors[1].uncheckedCast()
        solver.assertAndTrack(ctx.mkAdtTesterApp(constructor.tester, pair))
        solver.assertAndTrack(
            ctx.mkEq(ctx.mkAdtSelectorApp(fstSelector, pair), ctx.mkBv(1, 8u))
        )
        solver.assertAndTrack(
            ctx.mkEq(ctx.mkAdtSelectorApp(sndSelector, pair), ctx.trueExpr)
        )
        solver.assertAndTrack(ctx.mkNot(ctx.mkEq(pair, pairValue)))
        assertEquals(KSolverStatus.UNSAT, solver.check(10.seconds))
        solver.pop()
    }

    private fun checkBoxParity(ctx: KContext, solver: KSolver<KSolverConfiguration>) {
        solver.push()
        val boolBoxSort = boxSort(ctx, ctx.boolSort)
        val box = boolBoxSort.mkConst("box")
        val boxed = ctor(ctx, boolBoxSort, 0, listOf(ctx.trueExpr))
        solver.assert(ctx.mkEq(box, boxed))
        assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
        solver.pop()
    }

    @Test
    fun bitwuzlaBv32DomainBoundaryIsRepresented() {
        KSolverRunnerManager(workerPoolSize = 2).use { manager ->
            context().use { ctx ->
                manager.createSolver(ctx, KBitwuzlaSolver::class).use { solver ->
                    val sort = ctx.mkUninterpretedSort("BoundarySort")
                    val min = ctx.mkUninterpretedSortValue(sort, Int.MIN_VALUE)
                    val max = ctx.mkUninterpretedSortValue(sort, Int.MAX_VALUE)
                    solver.assert(ctx.mkDistinct(listOf(min, max)))
                    assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
                    val model = solver.model()
                    assertEquals(min, model.eval(min, true))
                    assertEquals(max, model.eval(max, true))
                }
            }
        }
    }
}
