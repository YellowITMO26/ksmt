package io.ksmt.adt.cegar

import io.ksmt.KContext
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.z3.KZ3Solver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class KAdtLemmaSoundnessTest {

    @Test
    fun testSchemasAreSoundForZ3() {
        checkSoundness { ctx -> KZ3Solver(ctx) }
    }

    @Test
    fun testSchemasAreSoundForCvc5() {
        checkSoundness { ctx -> KCvc5Solver(ctx) }
    }

    private fun checkSoundness(createSolver: (KContext) -> KSolver<*>) = withCegarContext { ctx ->
        val lemmas = collectLemmas(ctx)
        assertTrue(lemmas.size > 10, "expected a representative lemma set, got ${lemmas.size}")

        createSolver(ctx).use { solver ->
            for (lemma in lemmas) {
                solver.push()
                solver.assert(ctx.mkNot(lemma.expr))
                assertEquals(KSolverStatus.UNSAT, solver.check(30.seconds), "lemma is not sound: ${lemma.expr}")
                solver.pop()
            }
        }
    }

    private fun collectLemmas(ctx: KContext): List<KAdtLemma> {
        val generator = KAdtAxiomGenerator(ctx)
        val lemmas = arrayListOf<KAdtLemma>()

        val colorSort = ctx.mkEnumDefinition("SoundEnum").selfSort
        lemmas += generator.lemmasFor(ctx.mkFreshConst("color", colorSort))

        val pairSort = ctx.mkPairDefinition("SoundPair").selfSort
        val pair = ctx.mkFreshConst("pair", pairSort)
        lemmas += generator.lemmasFor(pair)
        lemmas += collectUpdateLemmas(ctx, generator, pairSort, pair)
        lemmas += collectGroundLemmas(ctx, generator, pairSort, colorSort)

        val listSort = ctx.mkListDefinition("SoundList").selfSort
        val list = ctx.mkFreshConst("xs", listSort)
        lemmas += generator.lemmasFor(list)
        val headUpdater = listSort.constructors[1].updaters[0]
        lemmas += listOfNotNull(
            generator.updateFieldSelector(headUpdater, list, ctx.mkBv(7, BV_SIZE)),
            generator.updateFieldPreserve(headUpdater, list, ctx.mkBv(7, BV_SIZE))
        )
        collectCycleLemmas(ctx, generator, listSort, list)?.let { lemmas += it }

        val definitions = ctx.mkTreeForestDefinitions("SoundTree", "SoundForest")
        lemmas += generator.lemmasFor(ctx.mkFreshConst("tree", definitions[0].selfSort))
        lemmas += generator.lemmasFor(ctx.mkFreshConst("forest", definitions[1].selfSort))

        val boxSort = ctx.mkBoxDefinition("SoundBox").sort(ctx.intSort)
        lemmas += generator.lemmasFor(ctx.mkFreshConst("box", boxSort))

        return lemmas
    }

    private fun collectUpdateLemmas(
        ctx: KContext,
        generator: KAdtAxiomGenerator,
        pairSort: io.ksmt.sort.adt.KAdtSort,
        pair: io.ksmt.expr.KExpr<io.ksmt.sort.adt.KAdtSort>
    ): List<KAdtLemma> {
        val updater = pairSort.constructors[0].updaters[0]
        val fieldValue = ctx.mkBv(7, BV_SIZE)
        return listOfNotNull(
            generator.updateFieldSelector(updater, pair, fieldValue),
            generator.updateFieldPreserve(updater, pair, fieldValue)
        )
    }

    private fun collectGroundLemmas(
        ctx: KContext,
        generator: KAdtAxiomGenerator,
        pairSort: io.ksmt.sort.adt.KAdtSort,
        colorSort: io.ksmt.sort.adt.KAdtSort
    ): List<KAdtLemma> {
        val ctor = pairSort.constructors[0]
        val lhs = ctx.mkAdtConstructorAppNoSimplify(ctor, listOf(ctx.mkBv(1, BV_SIZE), ctx.trueExpr))
        val rhs = ctx.mkAdtConstructorAppNoSimplify(ctor, listOf(ctx.mkBv(2, BV_SIZE), ctx.trueExpr))
        val red = ctx.mkAdtConstructorAppNoSimplify(colorSort.constructors[0], emptyList())
        val green = ctx.mkAdtConstructorAppNoSimplify(colorSort.constructors[1], emptyList())

        return generator.groundLemmas(lhs, rhs) +
                generator.groundLemmas(red, green) +
                generator.groundConstructorLemmas(lhs) +
                generator.groundConstructorLemmas(green)
    }

    private fun collectCycleLemmas(
        ctx: KContext,
        generator: KAdtAxiomGenerator,
        listSort: io.ksmt.sort.adt.KAdtSort,
        list: io.ksmt.expr.KExpr<io.ksmt.sort.adt.KAdtSort>
    ): KAdtLemma? {
        val cons = listSort.constructors[1]
        val tail = ctx.mkAdtSelectorDecl<io.ksmt.sort.adt.KAdtSort>(listSort, 1, 1)
        return generator.guardedOccursCheck(cons, list, ctx.mkAdtSelectorApp(tail, list))
    }
}
