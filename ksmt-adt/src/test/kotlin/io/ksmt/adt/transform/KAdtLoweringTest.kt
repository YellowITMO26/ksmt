package io.ksmt.adt.transform

import io.ksmt.KContext
import io.ksmt.decl.KDecl
import io.ksmt.decl.KFuncDecl
import io.ksmt.expr.KApp
import io.ksmt.expr.KExpr
import io.ksmt.expr.KFunctionApp
import io.ksmt.sort.KArraySort
import io.ksmt.sort.KSort
import io.ksmt.sort.KUninterpretedSort
import io.ksmt.sort.adt.KAdtDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class KAdtLoweringTest {

    private fun withContext(body: (KContext) -> Unit) {
        KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY).use { body(it) }
    }

    private fun KContext.mkEnum(name: String): KAdtDefinition = mkAdtDefinition(name) {
        addConstructor("red")
        addConstructor("green")
        addConstructor("blue")
    }

    private fun KContext.mkList(name: String): KAdtDefinition = mkAdtDefinition(name) {
        addConstructor("nil")
        addConstructor("cons", "head" to ctx.mkBvSort(BIT_VECTOR_SIZE), "tail" to selfSort)
    }

    @Test
    fun testEnumConstructorIsLoweredToUninterpretedFunction(): Unit = withContext { ctx ->
        val colorSort = ctx.mkEnum("LoweringEnum").selfSort
        val declLowering = KAdtDeclLowering(ctx)
        val transformer = KAdtToCoreTransformer(ctx, declLowering)

        val red = ctx.mkAdtConstructorApp(colorSort.constructors[0], emptyList())
        val lowered: KExpr<*> = transformer.lower(red)

        assertTrue(
            lowered.sort is KUninterpretedSort,
            "expected lowered uninterpreted sort, got ${lowered.sort}"
        )
        assertTrue(lowered.sort === declLowering.loweredSort(colorSort))

        val info = transformer.infoOf(lowered.declOf())
        assertNotNull(info, "lowered constructor declaration is not mapped")
        assertTrue(info is KAdtLoweredDeclInfo.Constructor, "unexpected decl info $info")
        assertEquals<KDecl<*>>(colorSort.constructors[0], info.originalDecl)
    }

    @Test
    fun testEnumTesterIsLoweredToBooleanFunction(): Unit = withContext { ctx ->
        val colorSort = ctx.mkEnum("LoweringEnumTester").selfSort
        val declLowering = KAdtDeclLowering(ctx)
        val transformer = KAdtToCoreTransformer(ctx, declLowering)

        val value = ctx.mkFreshConst("value", colorSort)
        val tester = ctx.mkAdtTesterApp(colorSort.constructors[1].tester, value)
        val lowered = transformer.lower(tester)

        assertEquals(ctx.boolSort, lowered.sort)
        val loweredApp = assertIsFunctionApp(lowered)
        val info = transformer.infoOf(loweredApp.decl)
        assertNotNull(info)
        assertTrue(info is KAdtLoweredDeclInfo.Tester, "unexpected decl info $info")

        val loweredArg = loweredApp.args.single()
        assertTrue(
            loweredArg.sort is KUninterpretedSort,
            "tester argument is not lowered: ${loweredArg.sort}"
        )
    }

    @Test
    fun testProductSelectorsAndUpdatersAreLowered(): Unit = withContext { ctx ->
        val pairSort = ctx.mkAdtDefinition("LoweringPair") {
            addConstructor("mkPair", "fst" to ctx.mkBvSort(BIT_VECTOR_SIZE), "snd" to ctx.boolSort)
        }.selfSort
        val declLowering = KAdtDeclLowering(ctx)
        val transformer = KAdtToCoreTransformer(ctx, declLowering)

        val pair = ctx.mkFreshConst("pair", pairSort)
        val fst = ctx.mkAdtSelectorApp(pairSort.constructors[0].selectors[0], pair)
        val fstInfo = transformer.infoOf(assertIsFunctionApp(transformer.lower(fst)).decl)
        assertNotNull(fstInfo)
        assertTrue(fstInfo is KAdtLoweredDeclInfo.Selector, "unexpected decl info $fstInfo")
        assertEquals(0, fstInfo.fieldIndex)

        val updated = ctx.mkAdtUpdateFieldApp(
            pairSort.constructors[0].updaters[0],
            pair,
            ctx.mkBv(1, BIT_VECTOR_SIZE).cast()
        )
        val loweredUpdate = assertIsFunctionApp(transformer.lower(updated))
        val updateInfo = transformer.infoOf(loweredUpdate.decl)
        assertNotNull(updateInfo)
        assertTrue(updateInfo is KAdtLoweredDeclInfo.Updater, "unexpected decl info $updateInfo")
        assertEquals(2, loweredUpdate.args.size)
    }

    @Test
    fun testRecursiveListLoweringHasNoAdtResidue(): Unit = withContext { ctx ->
        val listSort = ctx.mkList("LoweringList").selfSort
        val declLowering = KAdtDeclLowering(ctx)
        val transformer = KAdtToCoreTransformer(ctx, declLowering)

        val list = ctx.mkFreshConst("list", listSort)
        val nil = ctx.mkAdtConstructorApp(listSort.constructors[0], emptyList())
        val cons = ctx.mkAdtConstructorApp(
            listSort.constructors[1],
            listOf(ctx.mkBv(1, BIT_VECTOR_SIZE), nil)
        )
        val isCons = ctx.mkAdtTesterApp(listSort.constructors[1].tester, list)
        val head = ctx.mkAdtSelectorApp(listSort.constructors[1].selectors[0], list)
        val assertion = ctx.mkAnd(
            isCons,
            ctx.mkEq(list, cons),
            ctx.mkEq(head, ctx.mkBv(1, BIT_VECTOR_SIZE).cast())
        )

        assertNoResidue(ctx, declLowering, transformer.lower(assertion))
    }

    @Test
    fun testParametricInstancesGetDistinctLoweredSorts(): Unit = withContext { ctx ->
        val boxDefinition = ctx.mkAdtDefinitions {
            val box = declare("LoweringBox", "T")
            box.define {
                addConstructor("box", "value" to box.typeParameters[0])
            }
        }.single()

        val intBox = boxDefinition.sort(ctx.intSort)
        val boolBox = boxDefinition.sort(ctx.boolSort)

        val declLowering = KAdtDeclLowering(ctx)
        assertNotEquals(
            declLowering.loweredSort(intBox),
            declLowering.loweredSort(boolBox),
            "parametric instances must have distinct lowered sorts"
        )
        assertNotEquals(
            declLowering.lower(intBox.constructors[0]),
            declLowering.lower(boolBox.constructors[0]),
            "parametric instances must have distinct constructors"
        )

        val transformer = KAdtToCoreTransformer(ctx, declLowering)
        val intValue = ctx.mkAdtConstructorApp(intBox.constructors[0], listOf(ctx.mkIntNum(1)))
        assertNoResidue(ctx, declLowering, transformer.lower(intValue))
    }

    @Test
    fun testPlainDeclarationsWithAdtSortsAreLowered(): Unit = withContext { ctx ->
        val colorSort = ctx.mkEnum("LoweringPlain").selfSort
        val declLowering = KAdtDeclLowering(ctx)
        val transformer = KAdtToCoreTransformer(ctx, declLowering)

        val predicate = ctx.mkFuncDecl("isRedColor", ctx.boolSort, listOf(colorSort))
        assertTrue(declLowering.requiresLowering(predicate), "declaration with ADT arguments must be lowered")

        val value = ctx.mkFreshConst("plainValue", colorSort)
        assertNoResidue(ctx, declLowering, transformer.lower(predicate.apply(listOf(value))))

        val loweredDecl = declLowering.lower(predicate)
        assertNotEquals(predicate, loweredDecl)
        assertEquals(predicate.name, loweredDecl.name)
        assertTrue(loweredDecl.argSorts.single() is KUninterpretedSort)
    }

    @Test
    fun testArraySortWithAdtRangeIsLowered(): Unit = withContext { ctx ->
        val colorSort = ctx.mkEnum("LoweringArray").selfSort
        val arraySort = ctx.mkArraySort(ctx.mkBvSort(BIT_VECTOR_SIZE), colorSort)
        val declLowering = KAdtDeclLowering(ctx)
        val rewriter = declLowering.sorts

        assertTrue(rewriter.requiresLowering(arraySort), "array of ADT must be lowered")
        val loweredRange = (rewriter.lowerSort(arraySort) as KArraySort<*, *>).range
        assertEquals(rewriter.lowerSort(colorSort), loweredRange)
    }

    @Test
    fun testMutuallyRecursiveLoweringHasNoAdtResidue(): Unit = withContext { ctx ->
        val definitions = ctx.mkAdtDefinitions {
            val evenDefinition = declare("LoweringEven")
            val oddDefinition = declare("LoweringOdd")
            evenDefinition.define {
                addConstructor("evenZero")
                addConstructor("evenSucc", "pred" to oddDefinition.selfSort)
            }
            oddDefinition.define {
                addConstructor("oddSucc", "pred" to evenDefinition.selfSort)
            }
        }

        val evenSort = definitions[0].selfSort
        val oddSort = definitions[1].selfSort
        val declLowering = KAdtDeclLowering(ctx)
        val transformer = KAdtToCoreTransformer(ctx, declLowering)

        val evenValue = ctx.mkFreshConst("evenValue", evenSort)
        val oddValue = ctx.mkAdtConstructorApp(oddSort.constructors[0], listOf(evenValue))
        val evenValueFromOdd = ctx.mkAdtConstructorApp(evenSort.constructors[1], listOf(oddValue))
        val assertion = ctx.mkEq(evenValueFromOdd, evenValueFromOdd)

        assertNoResidue(ctx, declLowering, transformer.lower(assertion))
        assertNotEquals(declLowering.loweredSort(evenSort), declLowering.loweredSort(oddSort))
    }

    private fun assertNoResidue(
        ctx: KContext,
        declLowering: KAdtDeclLowering,
        lowered: KExpr<*>
    ) {
        val residue = AdtResidueChecker(declLowering.sorts, ctx).findResidue(lowered)
        assertTrue(residue.isEmpty(), "ADT residue after lowering: $residue")
    }

    private fun assertIsFunctionApp(expr: KExpr<*>): KFunctionApp<*> {
        assertTrue(expr is KFunctionApp<*>, "expected function application, got ${expr::class.simpleName}")
        return expr
    }

    @Suppress("UNCHECKED_CAST")
    private fun KExpr<*>.declOf(): KFuncDecl<KSort> = (this as KApp<*, *>).decl as KFuncDecl<KSort>

    @Suppress("UNCHECKED_CAST")
    private fun <T : KSort> KExpr<*>.cast(): KExpr<T> = this as KExpr<T>

    companion object {
        private const val BIT_VECTOR_SIZE: UInt = 8u
    }
}
