package io.ksmt.adt.cegar

import io.ksmt.sort.KBoolSort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KAdtAxiomGeneratorTest {

    @Test
    fun testEnumExhaustivenessAndConstructorSplits(): Unit = withCegarContext { ctx ->
        val colorSort = ctx.mkEnumDefinition("CegarEnum").selfSort
        val value = ctx.mkFreshConst("color", colorSort)
        val generator = KAdtAxiomGenerator(ctx)

        val exhaustiveness = assertNotNull(generator.exhaustiveness(value))
        assertEquals(KAdtLemmaKind.Exhaustiveness, exhaustiveness.kind)
        assertNotEquals(exhaustiveness.expr, exhaustiveness.loweredExpr)

        val splits = generator.constructorSplits(value)
        assertEquals(colorSort.constructors.size, splits.size)
        assertTrue(splits.all { it.kind == KAdtLemmaKind.ConstructorSplit })

        assertEquals(3, generator.testerDisjointness(value).size)
    }

    @Test
    fun testTrivialLemmaIsNotGenerated(): Unit = withCegarContext { ctx ->
        val pairSort = ctx.mkPairDefinition("CegarPair").selfSort
        val generator = KAdtAxiomGenerator(ctx)

        val value = ctx.mkAdtConstructorApp(pairSort.constructors[0], listOf(ctx.mkBv(1, BV_SIZE), ctx.trueExpr))

        assertNull(generator.exhaustiveness(value), "exhaustiveness of a ground constructor term is trivial")
        assertTrue(generator.constructorSplits(value).isEmpty())
    }

    @Test
    fun testGroundConstructorLemmas(): Unit = withCegarContext { ctx ->
        val pairSort = ctx.mkPairDefinition("CegarPairGroundFacts").selfSort
        val generator = KAdtAxiomGenerator(ctx)

        val value = ctx.mkAdtConstructorAppNoSimplify(
            pairSort.constructors[0],
            listOf(ctx.mkBv(1, BV_SIZE), ctx.trueExpr)
        )
        val lemmas = generator.groundConstructorLemmas(value)

        assertEquals(3, lemmas.size)
        assertTrue(lemmas.all { it.kind == KAdtLemmaKind.GroundConstructor })
    }

    @Test
    fun testInjectivityAndClashForGroundTerms(): Unit = withCegarContext { ctx ->
        val pairSort = ctx.mkPairDefinition("CegarPairGround").selfSort
        val generator = KAdtAxiomGenerator(ctx)

        val ctor = pairSort.constructors[0]
        val lhs = ctx.mkAdtConstructorApp(ctor, listOf(ctx.mkBv(1, BV_SIZE), ctx.trueExpr))
        val rhs = ctx.mkAdtConstructorApp(ctor, listOf(ctx.mkBv(2, BV_SIZE), ctx.trueExpr))
        assertEquals(KAdtLemmaKind.Injectivity, assertNotNull(generator.injectivity(lhs, rhs)).kind)
        assertNull(generator.constructorClash(lhs, rhs), "same constructor is not a clash")

        val listSort = ctx.mkListDefinition("CegarListClash").selfSort
        val nil = ctx.mkAdtConstructorApp(listSort.constructors[0], emptyList())
        val cons = ctx.mkAdtConstructorApp(listSort.constructors[1], listOf(ctx.mkBv(0, BV_SIZE), nil))
        assertEquals(KAdtLemmaKind.ConstructorClash, assertNotNull(generator.constructorClash(nil, cons)).kind)
    }

    @Test
    fun testUpdateFieldLemmas(): Unit = withCegarContext { ctx ->
        val pairSort = ctx.mkPairDefinition("CegarPairUpdate").selfSort
        val generator = KAdtAxiomGenerator(ctx)
        val updater = pairSort.constructors[0].updaters[0]
        val value = ctx.mkFreshConst("pair", pairSort)

        val selectorLemma = assertNotNull(generator.updateFieldSelector(updater, value, ctx.mkBv(7, BV_SIZE)))
        assertEquals(KAdtLemmaKind.UpdateField, selectorLemma.kind)

        val preserveLemma = assertNotNull(generator.updateFieldPreserve(updater, value, ctx.mkBv(7, BV_SIZE)))
        assertEquals(KAdtLemmaKind.UpdateField, preserveLemma.kind)
    }

    @Test
    fun testRecursiveAndParametricValues(): Unit = withCegarContext { ctx ->
        val listSort = ctx.mkListDefinition("CegarListRec").selfSort
        val generator = KAdtAxiomGenerator(ctx)

        val listLemmas = generator.lemmasFor(ctx.mkFreshConst("xs", listSort))
        assertTrue(listLemmas.any { it.kind == KAdtLemmaKind.Exhaustiveness })
        assertEquals(2, listLemmas.count { it.kind == KAdtLemmaKind.ConstructorSplit })
        assertEquals(1, listLemmas.count { it.kind == KAdtLemmaKind.TesterDisjointness })

        val boxSort = ctx.mkBoxDefinition("CegarBox").sort(ctx.intSort)
        val boxLemmas = generator.lemmasFor(ctx.mkFreshConst("box", boxSort))
        assertTrue(boxLemmas.any { it.kind == KAdtLemmaKind.ConstructorSplit })
    }

    @Test
    fun testMutuallyRecursiveValues(): Unit = withCegarContext { ctx ->
        val definitions = ctx.mkTreeForestDefinitions("CegarTree", "CegarForest")
        val generator = KAdtAxiomGenerator(ctx)

        val lemmas = generator.lemmasFor(ctx.mkFreshConst("tree", definitions[0].selfSort))
        assertEquals(2, lemmas.count { it.kind == KAdtLemmaKind.ConstructorSplit })
        assertTrue(lemmas.all { it.loweredExpr.sort is KBoolSort })
    }

    @Test
    fun testLoweredLemmasAreUnique(): Unit = withCegarContext { ctx ->
        val listSort = ctx.mkListDefinition("CegarListUniq").selfSort
        val generator = KAdtAxiomGenerator(ctx)

        val lowered = generator.lemmasFor(ctx.mkFreshConst("xs", listSort)).map { it.loweredExpr }
        assertEquals(lowered.size, lowered.toSet().size, "generated lemmas must be unique")
    }
}
