package io.ksmt.adt.model

import io.ksmt.KContext
import io.ksmt.adt.cegar.mkEnumDefinition
import io.ksmt.adt.cegar.mkListDefinition
import io.ksmt.adt.cegar.mkPairDefinition
import io.ksmt.adt.cegar.mkTreeForestDefinitions
import io.ksmt.adt.cegar.mkBoxDefinition
import io.ksmt.adt.solver.KAdtRefinementAdapter
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.bitwuzla.KBitwuzlaSolver
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.decl.KAdtSelectorDecl
import io.ksmt.sort.KBvSort
import io.ksmt.utils.uncheckedCast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class KAdtModelContractTest {
    @Test fun enumModelContractOnAllBackends() = onAllBackends("enum") { ctx, solver ->
        val sort = ctx.mkEnumDefinition("ModelColor").selfSort
        val color = ctx.mkConst("color", sort)
        val red = ctx.mkAdtConstructorApp(sort.constructors[0], emptyList())
        val green = ctx.mkAdtConstructorApp(sort.constructors[1], emptyList())
        solver.assert(ctx.mkNot(ctx.mkEq(color, red)))
        solver.assert(ctx.mkNot(ctx.mkEq(color, green)))
        assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
        val model = solver.model()
        val value = model.eval(color, true)
        assertEquals(sort, value.sort)
        assertTrue(value is io.ksmt.expr.KAdtConstructorApp)
        assertTrue(model.declarations.none { it.name.startsWith("adt!") })
        assertTrue(model.uninterpretedSorts.none { it.name.startsWith("adt!") })
        val detached = model.detach()
        assertEquals(value, detached.eval(color, true))
    }

    @Test fun groundProductAndListOnAllBackends() = onAllBackends("ground") { ctx, solver ->
        val pairSort = ctx.mkPairDefinition("ModelPair").selfSort
        val pair = ctx.mkConst("pair", pairSort)
        val pairValue = ctx.mkAdtConstructorApp(pairSort.constructors.single(), listOf(ctx.mkBv(1, 8u), ctx.trueExpr))
        solver.assert(ctx.mkEq(pair, pairValue))
        val listSort = ctx.mkListDefinition("ModelList").selfSort
        val xs = ctx.mkConst("xs", listSort)
        val nil = ctx.mkAdtConstructorApp(listSort.constructors[0], emptyList())
        val tail = ctx.mkAdtConstructorApp(listSort.constructors[1], listOf(ctx.mkBv(2, 8u), nil))
        val listValue = ctx.mkAdtConstructorApp(listSort.constructors[1], listOf(ctx.mkBv(1, 8u), tail))
        solver.assert(ctx.mkEq(xs, listValue))
        assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
        val model = solver.model()
        assertEquals(pairValue, model.eval(pair, true))
        assertEquals(listValue, model.eval(xs, true))
        assertEquals(pairValue, model.detach().eval(pair, true))
    }

    @Test fun wrongConstructorSelectorIsStable() = onAllBackends("selector") { ctx, solver ->
        val sort = ctx.mkListDefinition("SelectorList").selfSort
        val nil = ctx.mkAdtConstructorApp(sort.constructors[0], emptyList())
        val selector: KAdtSelectorDecl<KBvSort> = sort.constructors[1].selectors[0].uncheckedCast()
        val head = ctx.mkAdtSelectorApp(selector, nil)
        solver.assert(ctx.mkEq(head, ctx.mkBv(2, 8u)))
        assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
        val model = solver.model()
        val value = model.eval(head, true)
        assertTrue(value.sort == ctx.mkBvSort(8u))
        assertEquals(value, model.detach().eval(head, true))
    }


    @Test fun userUninterpretedSortUniverseIsPreserved() = onAllBackends("user-uis") { ctx, solver ->
        val userSort = ctx.mkUninterpretedSort("ModelUserSort")
        val userValue = ctx.mkConst("userValue", userSort)
        val predicate = ctx.mkFuncDecl("userPredicate", ctx.boolSort, listOf(userSort))
        solver.assert(predicate.apply(listOf(userValue)))
        assertEquals(KSolverStatus.SAT, solver.check(10.seconds))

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

    @Test fun functionAndArrayInterpretations() = onAllBackends("functions") { ctx, solver ->
        val sort = ctx.mkPairDefinition("FunctionPair").selfSort
        val value = ctx.mkAdtConstructorApp(sort.constructors.single(), listOf(ctx.mkBv(3, 8u), ctx.trueExpr))
        val arg = ctx.mkConst("arg", sort)
        val function = ctx.mkFuncDecl("f", sort, listOf(sort))
        solver.assert(ctx.mkEq(function.apply(listOf(arg)), value))
        val arraySort = ctx.mkArraySort(ctx.mkBvSort(8u), sort)
        val array = ctx.mkConst("array", arraySort)
        val index = ctx.mkBv(0, 8u)
        val selected = ctx.mkArraySelect(array, index)
        solver.assert(ctx.mkEq(selected, value))
        val status = solver.check(10.seconds)
        val reason = if (status == KSolverStatus.UNKNOWN) solver.reasonOfUnknown() else ""
        assertEquals(KSolverStatus.SAT, status, reason)
        val model = solver.model()
        assertEquals(value, model.eval(function.apply(listOf(arg)), true))
        assertEquals(value, model.eval(selected, true))
        assertTrue(model.interpretation(function) != null)
        val arrayValue = model.eval(array, true)
        assertEquals(arraySort, arrayValue.sort)
        val detached = model.detach()
        assertEquals(value, detached.eval(selected, true))
        detached.declarations.forEach { assertTrue(detached.interpretation(it) != null, "No interpretation for $it") }
        detached.uninterpretedSorts.forEach { assertTrue(detached.uninterpretedSortUniverse(it) != null, "No universe for $it") }
        assertTrue(detached.declarations.none { it.name.startsWith("adt!") })
        assertTrue(detached.uninterpretedSorts.none { it.name.startsWith("adt!") })
    }

    @Test fun mutualAndParametricValues() = onAllBackends("mutual") { ctx, solver ->
        val definitions = ctx.mkTreeForestDefinitions("ModelTree", "ModelForest")
        val treeSort = definitions[0].selfSort
        val forestSort = definitions[1].selfSort
        val leaf = ctx.mkAdtConstructorApp(treeSort.constructors[0], emptyList())
        val empty = ctx.mkAdtConstructorApp(forestSort.constructors[0], emptyList())
        val forest = ctx.mkAdtConstructorApp(forestSort.constructors[1], listOf(leaf, empty))
        val treeValue = ctx.mkAdtConstructorApp(treeSort.constructors[1], listOf(forest))
        val tree = ctx.mkConst("tree", treeSort)
        solver.assert(ctx.mkEq(tree, treeValue))
        val boxSort = ctx.mkBoxDefinition("ModelBox").sort(ctx.boolSort)
        val boxValue = ctx.mkAdtConstructorApp(boxSort.constructors.single(), listOf(ctx.trueExpr))
        val box = ctx.mkConst("box", boxSort)
        solver.assert(ctx.mkEq(box, boxValue))
        assertEquals(KSolverStatus.SAT, solver.check(10.seconds))
        val model = solver.model()
        assertEquals(treeValue, model.eval(tree, true))
        assertEquals(boxValue, model.eval(box, true))
    }

    @Test fun cyclicModelIsNotValid() = onAllBackends("cyclic") { ctx, solver ->
        val sort = ctx.mkListDefinition("CyclicList").selfSort
        val xs = ctx.mkConst("xs", sort)
        val tailSelector: io.ksmt.decl.KAdtSelectorDecl<io.ksmt.sort.adt.KAdtSort> = sort.constructors[1].selectors[1].uncheckedCast()
        val tail = ctx.mkAdtSelectorAppNoSimplify(tailSelector, xs)
        solver.assert(ctx.mkAdtTesterApp(sort.constructors[1].tester, xs))
        solver.assert(ctx.mkEq(tail, xs))
        assertTrue(solver.check(10.seconds) != KSolverStatus.SAT)
    }

    private fun onAllBackends(@Suppress("UNUSED_PARAMETER") name: String, body: (KContext, KSolver<KSolverConfiguration>) -> Unit) {
        val factories = listOf<(KContext) -> KSolver<out KSolverConfiguration>>(
            { KZ3Solver(it) }, { KCvc5Solver(it) }, { KYicesSolver(it) }, { KBitwuzlaSolver(it) }
        )
        factories.forEach { factory ->
            KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY).use { ctx ->
                @Suppress("UNCHECKED_CAST")
                val base = factory(ctx) as KSolver<KSolverConfiguration>
                KAdtRefinementAdapter(base, ctx).use { solver -> body(ctx, solver) }
            }
        }
    }
}
