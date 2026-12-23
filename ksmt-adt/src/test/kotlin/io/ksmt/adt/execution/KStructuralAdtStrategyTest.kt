package io.ksmt.adt.execution

import io.ksmt.KContext
import io.ksmt.adt.encoding.KStructuralAdtStrategy
import io.ksmt.adt.ir.KFiniteAdtProblem
import io.ksmt.solver.bitwuzla.KBitwuzlaSolver
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.z3.KZ3Solver

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

internal class KStructuralAdtStrategyTest {
    private fun test(body: KContext.(KAdtTestExecutor) -> Unit) {
        KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY).use { ctx ->
            ctx.body(KAdtTestExecutor { KZ3Solver(ctx) })
            ctx.body(KAdtTestExecutor { KYicesSolver(ctx) })
            ctx.body(KAdtTestExecutor { KBitwuzlaSolver(ctx) })
        }
    }

    @Test
    fun nestedUpdatePreservesOtherFields() = test { executor ->
        val pair = mkAdtDefinition("Pair") {
            addConstructor("pair", "flag" to boolSort, "data" to mkBvSort(8u))
        }.selfSort
        val box = mkAdtDefinition("Box") { addConstructor("box", "p" to pair) }.selfSort
        val x = mkConst("x", box)
        val p = box.constructors.single().selectors.single().apply(listOf(x))
        val ctor = pair.constructors.single()
        val updated = ctor.updaters.first().apply(listOf(p, trueExpr))
        val snd = ctor.selectors.last()
        val preserved = mkEq(snd.apply(listOf(updated)), snd.apply(listOf(p)))
        val expected = mkAdtConstructorApp(ctor, listOf(trueExpr, mkBv(2, 8u)))
        val constraint = mkEq(updated, expected)
        val sat = checkNotNull(KFiniteAdtProblem.normalize(this, listOf(constraint)))
        val strategy = KStructuralAdtStrategy()
        val model = assertIs<KAdtOutcome.Sat>(executor.execute(sat, strategy)).model
        assertEquals(expected, model.eval(updated))
        val bad = checkNotNull(KFiniteAdtProblem.normalize(this, listOf(mkNot(preserved))))
        assertIs<KAdtOutcome.Unsat>(executor.execute(bad, strategy))
    }

    @Test
    fun wrongTagApplicationsAreCongruentButNotConstant() = test { executor ->
        val sort = mkAdtDefinition("Choice") {
            addConstructor("a")
            addConstructor("b")
            addConstructor("c", "field" to boolSort)
        }.selfSort
        val x = mkConst("x", sort)
        val y = mkConst("y", sort)
        val c = sort.constructors.last()
        val sel = c.selectors.single()
        val update = c.updaters.single().apply(listOf(x, trueExpr))
        val different = mkDistinct(listOf(sel.apply(listOf(x)), sel.apply(listOf(y))))
        val base = listOf(mkNot(mkAdtTesterApp(c.tester, x)), mkNot(mkAdtTesterApp(c.tester, y)))
        val sat = checkNotNull(KFiniteAdtProblem.normalize(this, base + different + mkEq(update, x)))
        val strategy = KStructuralAdtStrategy()
        val model = assertIs<KAdtOutcome.Sat>(executor.execute(sat, strategy)).model.detach()
        assertEquals(trueExpr, model.eval(different))
        assertEquals(setOf(x.decl, y.decl), model.declarations)
        val bad = checkNotNull(KFiniteAdtProblem.normalize(this, base, listOf(mkEq(x, y)), listOf(different)))
        val core = assertIs<KAdtOutcome.Unsat>(executor.execute(bad, strategy)).core
        assertEquals(bad.roots.takeLast(2).toSet(), core.toSet())
    }

    @Test
    fun functionAndIte() = test { executor ->
        val sort = mkAdtDefinition("Option") {
            addConstructor("none")
            addConstructor("some", "field" to boolSort)
        }.selfSort
        val f = mkFuncDecl("f", sort, listOf(sort))
        val x = mkConst("x", sort)
        val none = mkAdtConstructorApp(sort.constructors.first(), emptyList())
        val some = mkAdtConstructorApp(sort.constructors.last(), listOf(trueExpr))
        val choice = mkIte(mkConst("b", boolSort), none, some)
        val equal = mkEq(x, choice)
        val fx = f.apply(listOf(x))
        val sat = checkNotNull(KFiniteAdtProblem.normalize(this, listOf(equal, mkEq(fx, some))))
        val strategy = KStructuralAdtStrategy()
        val model = assertIs<KAdtOutcome.Sat>(executor.execute(sat, strategy)).model
        assertEquals(some, model.eval(fx))
        val bad = checkNotNull(KFiniteAdtProblem.normalize(this, listOf(equal, mkNot(mkEq(fx, f.apply(listOf(choice)))))))
        assertIs<KAdtOutcome.Unsat>(executor.execute(bad, strategy))
    }

    @Test
    fun inactiveFieldsDoNotIncreaseCardinality() = test { executor ->
        val sort = mkAdtDefinition("OptionBool") {
            addConstructor("none")
            addConstructor("some", "field" to boolSort)
        }.selfSort
        val terms = List(4) { mkFreshConst("v", sort) }
        val strategy = KStructuralAdtStrategy()
        val sat = checkNotNull(KFiniteAdtProblem.normalize(this, listOf(mkDistinct(terms.take(3)))))
        val bad = checkNotNull(KFiniteAdtProblem.normalize(this, listOf(mkDistinct(terms))))
        assertIs<KAdtOutcome.Sat>(executor.execute(sat, strategy))
        assertIs<KAdtOutcome.Unsat>(executor.execute(bad, strategy))
    }

    @Test
    fun expandingInstantiationIsRejectedButNestedBoxesAreFinite() = test { executor ->
        val (box, chain) = mkAdtDefinitions {
            val box = declare("Box", "T")
            val chain = declare("Chain", "T")
            box.define { addConstructor("box", "value" to box.typeParameters.single()) }
            chain.define {
                addConstructor("end")
                addConstructor("next", "child" to chain.sort(box.sort(chain.typeParameters.single())))
            }
        }
        val x = mkConst("x", chain.sort(boolSort))
        val y = mkConst("y", box.sort(box.sort(boolSort)))
        val expanding = checkNotNull(KFiniteAdtProblem.normalize(this, listOf(mkEq(x, x))))
        val nested = checkNotNull(KFiniteAdtProblem.normalize(this, listOf(mkEq(y, y))))
        val strategy = KStructuralAdtStrategy()
        assertIs<KAdtOutcome.NotApplicable>(executor.execute(expanding, strategy))
        assertIs<KAdtOutcome.Sat>(executor.execute(nested, strategy)).model.close()
    }

    @Test
    fun recursiveSortIsNotApplicable() = test { executor ->
        val sort = mkAdtDefinition("Nat") {
            addConstructor("zero")
            addConstructor("succ", "pred" to selfSort)
        }.selfSort
        val x = mkConst("x", sort)
        val problem = checkNotNull(KFiniteAdtProblem.normalize(this, listOf(mkEq(x, x))))
        assertIs<KAdtOutcome.NotApplicable>(executor.execute(problem, KStructuralAdtStrategy()))
    }
}
