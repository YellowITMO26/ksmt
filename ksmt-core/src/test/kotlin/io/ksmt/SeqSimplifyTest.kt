package io.ksmt

import io.ksmt.expr.KExpr
import io.ksmt.expr.KSeqReplaceAllExpr
import io.ksmt.expr.rewrite.simplify.KExprSimplifier
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KIntSort
import io.ksmt.sort.KSeqSort
import io.ksmt.sort.KSort
import io.ksmt.utils.sampleValue
import io.ksmt.utils.cast
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame

@Execution(ExecutionMode.CONCURRENT)
class SeqSimplifyTest : ExpressionSimplifyTest() {

    @Test
    fun wholeRangeOfConcat() {
        KContext().use { ctx ->
            with(ctx) {
                val sort = mkSeqSort(intSort)
                val s = mkConst("x", sort) + mkConst("y", sort)
                assertSame(s, mkSeqExtract(s, mkIntNum(0), s.len))
            }
        }
    }

    @Test
    fun largeReplacementStaysCompact() {
        KContext().use { ctx ->
            val one = ctx.mkIntNum(1)
            val many = ctx.mkSeqValue(ctx.mkSeqSort(ctx.intSort), List(256) { one })
            assertIs<KSeqReplaceAllExpr<*>>(ctx.mkSeqReplaceAll(many, ctx.mkSeqUnit(one), many))
        }
    }

    @Test
    fun checkedCastSurvivesWidening() {
        fun widen(value: Any): Any = value.cast<String, Any>()
        assertFailsWith<ClassCastException> { widen(1) }
    }

    @Test
    fun concatRetainsOriginalArguments() {
        KContext().use { ctx ->
            val a = ctx.mkSeqUnit(ctx.mkIntNum(1))
            val b = ctx.mkSeqUnit(ctx.mkIntNum(2))
            val parts = mutableListOf(a, b)
            val term = ctx.mkSeqConcatNoSimplify(parts)
            parts.clear()
            assertEquals(listOf(a, b), term.args)
            assertSame(term, ctx.mkSeqConcatNoSimplify(listOf(a, b)))
        }
    }

    @Test
    fun testEmpty() {
        elementSorts.forEach { mkElementSort ->
            runTest({ mkSeqSort(mkElementSort()) }) { sort: KSeqSort<KSort>, checker ->
                checker.check(
                    unsimplifiedExpr = mkSeqEmptyNoSimplify(sort),
                    simplifiedExpr = mkSeqEmpty(sort)
                ) { "$sort" }
            }
        }
    }

    @Test
    fun testUnit() = runTest({ mkSeqSort(intSort) }) { _: KSeqSort<KIntSort>, checker ->
        val elements = listOf(mkConst("e", intSort), mkIntNum(0), mkIntNum(-7))
        elements.forEach { element ->
            checker.check(
                unsimplifiedExpr = mkSeqUnitNoSimplify(element),
                simplifiedExpr = mkSeqUnit(element)
            ) { "$element" }
        }
    }

    @Test
    fun testConcat() = runTest({ mkSeqSort(intSort) }) { sort: KSeqSort<KIntSort>, checker ->
        val args = intSeqArgs(sort)

        for (lhs in args) {
            for (rhs in args) {
                checker.check(
                    unsimplifiedExpr = mkSeqConcatNoSimplify(listOf(lhs, rhs)),
                    simplifiedExpr = mkSeqConcat(lhs, rhs)
                ) { "$lhs ++ $rhs" }
            }
        }

        for (a0 in args) {
            for (a2 in args) {
                val concatArgs = listOf(a0, args[0], a2)
                checker.check(
                    unsimplifiedExpr = mkSeqConcatNoSimplify(concatArgs),
                    simplifiedExpr = mkSeqConcat(concatArgs)
                ) { "$concatArgs" }
            }
        }
    }

    @Test
    fun testConcatOfSharedChain() = runTest({ mkSeqSort(intSort) }) { sort: KSeqSort<KIntSort>, checker ->
        // 1024 leaves when flattened
        val chain = sharedConcatChain(sort, depth = 10)
        val tail = mkConst("y", sort)
        checker.check(
            unsimplifiedExpr = mkSeqConcatNoSimplify(listOf(chain, tail)),
            simplifiedExpr = mkSeqConcat(chain, tail)
        ) { "chain ++ y" }
        checker.check(
            unsimplifiedExpr = mkSeqLengthNoSimplify(chain),
            simplifiedExpr = mkSeqLength(chain)
        ) { "len(chain)" }
    }

    /**
     * Flattening a shared concatenation chain must not expand it into 2^depth arguments.
     * */
    @Test
    fun testDeepSharedChainIsNotExpanded(): Unit = with(KContext()) {
        val sort = mkSeqSort(intSort)
        val chain = sharedConcatChain(sort, depth = 60)
        mkSeqConcat(chain, chain)
        mkSeqLength(chain)
        KExprSimplifier(this).apply(mkSeqConcatNoSimplify(listOf(chain, chain)))
        KExprSimplifier(this).apply(mkSeqLengthNoSimplify(chain))
    }

    @Test
    fun testLength() = runTest({ mkSeqSort(intSort) }) { sort: KSeqSort<KIntSort>, checker ->
        intSeqArgs(sort).forEach { arg ->
            checker.check(
                unsimplifiedExpr = mkSeqLengthNoSimplify(arg),
                simplifiedExpr = mkSeqLength(arg)
            ) { "$arg" }
        }
    }

    @Test
    fun testExtract() = runTest({ mkSeqSort(intSort) }) { sort: KSeqSort<KIntSort>, checker ->
        for (arg in positionalArgs(sort)) {
            for (offset in indexArgs()) {
                for (length in indexArgs()) {
                    checker.check(
                        unsimplifiedExpr = mkSeqExtractNoSimplify(arg, offset, length),
                        simplifiedExpr = mkSeqExtract(arg, offset, length)
                    ) { "extract $arg $offset $length" }
                }
            }
        }
    }

    @Test
    fun testExtractEvaluationClampsBounds(): Unit = with(KContext()) {
        val oneTwoThree = intSeqValue(1, 2, 3)

        assertEquals(intSeqValue(2, 3), mkSeqExtract(oneTwoThree, mkIntNum(1), mkIntNum(5)))
        assertEquals(intSeqValue(1, 2), mkSeqExtract(oneTwoThree, mkIntNum(0), mkIntNum(2)))
        assertEquals(intSeqValue(), mkSeqExtract(oneTwoThree, mkIntNum(-1), mkIntNum(2)))
        assertEquals(intSeqValue(), mkSeqExtract(oneTwoThree, mkIntNum(3), mkIntNum(1)))
        assertEquals(intSeqValue(), mkSeqExtract(oneTwoThree, mkIntNum(1), mkIntNum(-1)))
        assertEquals(intSeqValue(), mkSeqExtract(oneTwoThree, mkIntNum(1), mkIntNum(0)))
    }

    @Test
    fun testAt() = runTest({ mkSeqSort(intSort) }) { sort: KSeqSort<KIntSort>, checker ->
        for (arg in positionalArgs(sort)) {
            for (index in indexArgs()) {
                checker.check(
                    unsimplifiedExpr = mkSeqAtNoSimplify(arg, index),
                    simplifiedExpr = mkSeqAt(arg, index)
                ) { "at $arg $index" }
            }
        }
    }

    @Test
    fun testAtEvaluationOutOfRangeIsEmpty(): Unit = with(KContext()) {
        val oneTwoThree = intSeqValue(1, 2, 3)

        assertEquals(intSeqValue(1), mkSeqAt(oneTwoThree, mkIntNum(0)))
        assertEquals(intSeqValue(3), mkSeqAt(oneTwoThree, mkIntNum(2)))
        assertEquals(intSeqValue(), mkSeqAt(oneTwoThree, mkIntNum(3)))
        assertEquals(intSeqValue(), mkSeqAt(oneTwoThree, mkIntNum(-1)))
    }

    @Test
    fun testNth() = runTest({ mkSeqSort(intSort) }) { sort: KSeqSort<KIntSort>, checker ->
        for (arg in positionalArgs(sort)) {
            for (index in indexArgs()) {
                checker.check(
                    unsimplifiedExpr = mkSeqNthNoSimplify(arg, index),
                    simplifiedExpr = mkSeqNth(arg, index)
                ) { "nth $arg $index" }
            }
        }
    }

    @Test
    fun testNthEvaluation(): Unit = with(KContext()) {
        val oneTwoThree = intSeqValue(1, 2, 3)

        assertEquals(mkIntNum(1), oneTwoThree[mkIntNum(0)])
        assertEquals(mkIntNum(3), mkSeqNth(oneTwoThree, mkIntNum(2)))
    }

    @Test
    fun testNthOutOfBoundsStaysUnevaluated(): Unit = with(KContext()) {
        val oneTwoThree = intSeqValue(1, 2, 3)

        for (index in listOf(mkIntNum(3), mkIntNum(-1), mkIntNum(100))) {
            assertEquals(mkSeqNthNoSimplify(oneTwoThree, index), oneTwoThree[index])
        }
        assertEquals(mkSeqNthNoSimplify(intSeqValue(), mkIntNum(0)), intSeqValue()[mkIntNum(0)])
    }

    @Test
    fun testContains() = testContainmentPredicate(KContext::mkSeqContainsNoSimplify, KContext::mkSeqContains)

    @Test
    fun testPrefixOf() = testContainmentPredicate(KContext::mkSeqPrefixOfNoSimplify, KContext::mkSeqPrefixOf)

    @Test
    fun testSuffixOf() = testContainmentPredicate(KContext::mkSeqSuffixOfNoSimplify, KContext::mkSeqSuffixOf)

    private fun testContainmentPredicate(
        mkPredicateNoSimplify: KContext.(KExpr<KSeqSort<KIntSort>>, KExpr<KSeqSort<KIntSort>>) -> KExpr<KBoolSort>,
        mkPredicate: KContext.(KExpr<KSeqSort<KIntSort>>, KExpr<KSeqSort<KIntSort>>) -> KExpr<KBoolSort>
    ) = runTest({ mkSeqSort(intSort) }) { sort: KSeqSort<KIntSort>, checker ->
        for (lhs in containmentArgs(sort)) {
            for (rhs in containmentArgs(sort)) {
                val unsimplified = mkPredicateNoSimplify(lhs, rhs)
                checker.check(unsimplifiedExpr = unsimplified, simplifiedExpr = mkPredicate(lhs, rhs)) { "$unsimplified" }
                checker.checkSimplifier(unsimplified) { "simplifier $unsimplified" }
            }
        }
    }

    @Test
    fun testContainmentEvaluation(): Unit = with(KContext()) {
        val oneTwoThree = intSeqValue(1, 2, 3)

        assertEquals(trueExpr, mkSeqContains(oneTwoThree, intSeqValue(2, 3)))
        assertEquals(trueExpr, mkSeqContains(oneTwoThree, oneTwoThree))
        assertEquals(falseExpr, mkSeqContains(oneTwoThree, intSeqValue(1, 3)))
        assertEquals(falseExpr, mkSeqContains(intSeqValue(), intSeqValue(1)))
        assertEquals(falseExpr, mkSeqContains(intSeqValue(1), oneTwoThree))

        assertEquals(trueExpr, mkSeqPrefixOf(intSeqValue(1, 2), oneTwoThree))
        assertEquals(falseExpr, mkSeqPrefixOf(intSeqValue(2, 3), oneTwoThree))
        assertEquals(falseExpr, mkSeqPrefixOf(oneTwoThree, intSeqValue(1, 2)))
        assertEquals(falseExpr, mkSeqPrefixOf(intSeqValue(1), intSeqValue()))

        assertEquals(trueExpr, mkSeqSuffixOf(intSeqValue(2, 3), oneTwoThree))
        assertEquals(falseExpr, mkSeqSuffixOf(intSeqValue(1, 2), oneTwoThree))
        assertEquals(falseExpr, mkSeqSuffixOf(oneTwoThree, intSeqValue(2, 3)))
        assertEquals(falseExpr, mkSeqSuffixOf(intSeqValue(3), intSeqValue()))
    }

    @Test
    fun testEmptySequenceIsContainedInAnySequence(): Unit = with(KContext()) {
        val sort = mkSeqSort(intSort)
        val x = mkConst("x", sort)

        for (empty in listOf(intSeqValue(), mkSeqEmpty(sort), mkSeqEmptyNoSimplify(sort))) {
            assertEquals(trueExpr, mkSeqContains(x, empty))
            assertEquals(trueExpr, mkSeqPrefixOf(empty, x))
            assertEquals(trueExpr, mkSeqSuffixOf(empty, x))
        }
    }

    @Test
    fun testIndexOf() = runTest({ mkSeqSort(intSort) }) { sort: KSeqSort<KIntSort>, checker ->
        for (arg in searchArgs(sort)) {
            for (subsequence in patternArgs(sort)) {
                for (start in indexArgs()) {
                    checker.check(
                        unsimplifiedExpr = mkSeqIndexOfNoSimplify(arg, subsequence, start),
                        simplifiedExpr = mkSeqIndexOf(arg, subsequence, start)
                    ) { "indexof $arg $subsequence $start" }
                }
            }
        }
    }

    @Test
    fun testReplace() = runTest({ mkSeqSort(intSort) }) { sort: KSeqSort<KIntSort>, checker ->
        for (arg in searchArgs(sort)) {
            for (pattern in patternArgs(sort)) {
                for (replacement in replacementArgs(sort)) {
                    checker.check(
                        unsimplifiedExpr = mkSeqReplaceNoSimplify(arg, pattern, replacement),
                        simplifiedExpr = mkSeqReplace(arg, pattern, replacement)
                    ) { "replace $arg $pattern $replacement" }
                }
            }
        }
    }

    @Test
    fun testIndexOfEvaluation(): Unit = with(KContext()) {
        val oneTwoOneTwo = intSeqValue(1, 2, 1, 2)

        assertEquals(mkIntNum(0), mkSeqIndexOf(oneTwoOneTwo, intSeqValue(1, 2), mkIntNum(0)))
        assertEquals(mkIntNum(2), mkSeqIndexOf(oneTwoOneTwo, intSeqValue(1, 2), mkIntNum(1)))
        assertEquals(mkIntNum(2), mkSeqIndexOf(oneTwoOneTwo, intSeqValue(1, 2), mkIntNum(2)))
        assertEquals(mkIntNum(-1), mkSeqIndexOf(oneTwoOneTwo, intSeqValue(1, 2), mkIntNum(3)))
        assertEquals(mkIntNum(-1), mkSeqIndexOf(oneTwoOneTwo, intSeqValue(3), mkIntNum(0)))

        // negative and out-of-range start
        assertEquals(mkIntNum(-1), mkSeqIndexOf(oneTwoOneTwo, intSeqValue(1), mkIntNum(-1)))
        assertEquals(mkIntNum(-1), mkSeqIndexOf(oneTwoOneTwo, intSeqValue(1), mkIntNum(5)))

        // empty pattern is found at any start within [0, len]
        assertEquals(mkIntNum(3), mkSeqIndexOf(oneTwoOneTwo, intSeqValue(), mkIntNum(3)))
        assertEquals(mkIntNum(4), mkSeqIndexOf(oneTwoOneTwo, intSeqValue(), mkIntNum(4)))
        assertEquals(mkIntNum(-1), mkSeqIndexOf(oneTwoOneTwo, intSeqValue(), mkIntNum(5)))
        assertEquals(mkIntNum(-1), mkSeqIndexOf(oneTwoOneTwo, intSeqValue(), mkIntNum(-1)))
        assertEquals(mkIntNum(0), mkSeqIndexOf(intSeqValue(), intSeqValue(), mkIntNum(0)))
    }

    @Test
    fun testReplaceEvaluation(): Unit = with(KContext()) {
        val oneTwoOneTwo = intSeqValue(1, 2, 1, 2)
        val nine = intSeqValue(9)

        assertEquals(intSeqValue(9, 1, 2), mkSeqReplace(oneTwoOneTwo, intSeqValue(1, 2), nine))
        assertEquals(intSeqValue(1, 9, 2), mkSeqReplace(oneTwoOneTwo, intSeqValue(2, 1), nine))
        assertEquals(intSeqValue(2, 1, 2), mkSeqReplace(oneTwoOneTwo, intSeqValue(1), intSeqValue()))
        assertEquals(oneTwoOneTwo, mkSeqReplace(oneTwoOneTwo, intSeqValue(3), nine))
        assertEquals(intSeqValue(9, 1, 2, 1, 2), mkSeqReplace(oneTwoOneTwo, intSeqValue(), nine))
        assertEquals(nine, mkSeqReplace(intSeqValue(), intSeqValue(), nine))
    }

    /**
     * Z3 returns unknown on any seq.replace_all, even a ground one, so it can't check equivalence here.
     * The equivalence of replace_all simplification is checked with cvc5 in `SeqTest` (ksmt-test).
     * */
    @Test
    fun testReplaceAllEvaluation(): Unit = with(KContext()) {
        val nine = intSeqValue(9)

        assertEquals(intSeqValue(9, 9), mkSeqReplaceAll(intSeqValue(1, 2, 1, 2), intSeqValue(1, 2), nine))
        assertEquals(
            intSeqValue(3, 3, 2, 3, 3),
            mkSeqReplaceAll(intSeqValue(1, 2, 1), intSeqValue(1), intSeqValue(3, 3))
        )
        assertEquals(intSeqValue(2, 2), mkSeqReplaceAll(intSeqValue(1, 2, 1, 2), intSeqValue(1), intSeqValue()))
        assertEquals(intSeqValue(1, 2), mkSeqReplaceAll(intSeqValue(1, 2), intSeqValue(3), nine))

        // overlapping occurrences are replaced left to right without overlap
        assertEquals(intSeqValue(9, 1), mkSeqReplaceAll(intSeqValue(1, 1, 1), intSeqValue(1, 1), nine))
        assertEquals(intSeqValue(9, 2, 1), mkSeqReplaceAll(intSeqValue(1, 2, 1, 2, 1), intSeqValue(1, 2, 1), nine))

        // empty pattern leaves the sequence unchanged
        assertEquals(intSeqValue(1, 2), mkSeqReplaceAll(intSeqValue(1, 2), intSeqValue(), nine))
    }

    @Test
    fun testReplaceWithEmptyPattern(): Unit = with(KContext()) {
        val sort = mkSeqSort(intSort)
        val x = mkConst("x", sort)
        val y = mkConst("y", sort)

        for (empty in listOf(intSeqValue(), mkSeqEmptyNoSimplify(sort))) {
            assertEquals(mkSeqConcat(y, x), mkSeqReplace(x, empty, y))
            assertEquals(x, mkSeqReplaceAll(x, empty, y))
        }
    }

    @Test
    fun testEvaluationOverValues(): Unit = with(KContext()) {
        val sort = mkSeqSort(intSort)
        val oneTwo = mkSeqValue(sort, listOf(mkIntNum(1), mkIntNum(2)))
        val three = mkSeqUnit(mkIntNum(3))

        assertEquals(mkSeqValue(sort, listOf(mkIntNum(3))), three)
        assertEquals(mkSeqValue(sort, listOf(mkIntNum(1), mkIntNum(2), mkIntNum(3))), oneTwo + three)
        assertEquals(oneTwo, mkSeqConcat(mkSeqEmpty(sort), oneTwo, mkSeqEmpty(sort)))
        assertEquals(mkIntNum(2), oneTwo.len)
        assertEquals(mkIntNum(0), mkSeqEmpty(sort).len)
    }

    @Test
    fun testDefaultValueIsEmptySequence(): Unit = with(KContext()) {
        val sort = mkSeqSort(mkSeqSort(intSort))
        assertEquals(mkSeqValue(sort, emptyList()), sort.sampleValue())

        KZ3Solver(this).use { solver ->
            val x = mkConst("x", sort)
            val y = mkConst("y", mkSeqSort(intSort))
            solver.assert(y.len eq mkIntNum(1))
            assertEquals(KSolverStatus.SAT, solver.check())
            assertEquals(mkSeqValue(sort, emptyList()), solver.model().eval(x, isComplete = true))
        }
    }

    @Test
    fun testSortAndValueAreInterned(): Unit = with(KContext()) {
        val nested = mkSeqSort(mkSeqSort(bv8Sort))
        assertSame(nested, mkSeqSort(mkSeqSort(bv8Sort)))

        val sort = mkSeqSort(intSort)
        assertSame(mkSeqValue(sort, listOf(mkIntNum(5))), mkSeqValue(sort, listOf(mkIntNum(5))))
    }

    @Test
    fun testSmtLibPrinting(): Unit = with(KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY)) {
        val sort = mkSeqSort(intSort)
        val x = mkConst("x", sort)

        assertEquals("(Seq Int)", sort.toString())
        assertEquals("(as seq.empty (Seq Int))", mkSeqEmpty(sort).toString())
        assertEquals("(seq.len (seq.++ x (seq.unit 1)))", (x + mkSeqUnit(mkIntNum(1))).len.toString())
        assertEquals("(seq.extract x 1 2)", mkSeqExtract(x, mkIntNum(1), mkIntNum(2)).toString())
        assertEquals("(seq.at x 0)", mkSeqAt(x, mkIntNum(0)).toString())
        assertEquals("(seq.nth x 3)", x[mkIntNum(3)].toString())
        assertEquals("(seq.contains x (seq.unit 1))", mkSeqContains(x, mkSeqUnit(mkIntNum(1))).toString())
        assertEquals("(seq.prefixof (seq.unit 1) x)", mkSeqPrefixOf(mkSeqUnit(mkIntNum(1)), x).toString())
        assertEquals("(seq.suffixof (seq.unit 1) x)", mkSeqSuffixOf(mkSeqUnit(mkIntNum(1)), x).toString())
        assertEquals("(seq.indexof x (seq.unit 1) 2)", mkSeqIndexOf(x, mkSeqUnit(mkIntNum(1)), mkIntNum(2)).toString())
        assertEquals("(seq.replace x (seq.unit 1) x)", mkSeqReplace(x, mkSeqUnit(mkIntNum(1)), x).toString())
        assertEquals("(seq.replace_all x (seq.unit 1) x)", mkSeqReplaceAll(x, mkSeqUnit(mkIntNum(1)), x).toString())
        assertEquals("(as seq.empty (Seq Int))", mkSeqValue(sort, emptyList()).toString())
        assertEquals("(seq.unit 1)", mkSeqValue(sort, listOf(mkIntNum(1))).toString())
        assertEquals(
            "(seq.++ (seq.unit 1) (seq.unit 2))",
            mkSeqValue(sort, listOf(mkIntNum(1), mkIntNum(2))).toString()
        )
    }

    @Test
    fun testLengthEquality() = runTest({ mkSeqSort(intSort) }) { sort: KSeqSort<KIntSort>, checker ->
        val x = mkConst("x", sort)
        val y = mkConst("y", sort)
        val lengths = intSeqArgs(sort).map { mkSeqLength(it) } + listOf(
            mkArithAdd(mkIntNum(1), mkSeqLength(x), mkSeqLength(y)),
            mkArithAdd(mkSeqLength(x), mkConst("i", intSort)),
        )
        for (length in lengths) {
            for (n in indexArgs()) {
                checker.checkSimplifier(mkEqNoSimplify(length, n)) { "$length = $n" }
                checker.checkSimplifier(mkEqNoSimplify(n, length)) { "$n = $length" }
            }
        }
    }

    @Test
    fun testLengthEqualityShape(): Unit = with(KContext()) {
        val sort = mkSeqSort(intSort)
        val x = mkConst("x", sort)
        val y = mkConst("y", sort)
        val xIsEmpty = simplify(mkEqNoSimplify(x, intSeqValue()))
        val yIsEmpty = simplify(mkEqNoSimplify(y, intSeqValue()))

        assertEquals(xIsEmpty, simplify(mkEqNoSimplify(mkSeqLengthNoSimplify(x), mkIntNum(0))))
        assertEquals(xIsEmpty, simplify(mkEqNoSimplify(mkIntNum(0), mkSeqLengthNoSimplify(x))))
        assertEquals(falseExpr, simplify(mkEqNoSimplify(mkSeqLengthNoSimplify(x), mkIntNum(-1))))

        val headed = mkSeqLength(mkSeqConcat(intSeqValue(1, 2), x))
        assertEquals(falseExpr, simplify(mkEqNoSimplify(headed, mkIntNum(1))))
        assertEquals(xIsEmpty, simplify(mkEqNoSimplify(headed, mkIntNum(2))))

        val sum = mkArithAdd(mkIntNum(1), mkSeqLength(x), mkSeqLength(y))
        assertEquals(simplify(mkAndNoSimplify(xIsEmpty, yIsEmpty)), simplify(mkEqNoSimplify(sum, mkIntNum(1))))
        assertEquals(falseExpr, simplify(mkEqNoSimplify(sum, mkIntNum(0))))
    }

    @Test
    fun testEquality() = runTest({ mkSeqSort(intSort) }) { sort: KSeqSort<KIntSort>, checker ->
        val args = equalityArgs(sort)
        for (lhs in args) {
            for (rhs in args) {
                checker.checkSimplifier(mkEqNoSimplify(lhs, rhs)) { "$lhs = $rhs" }
            }
        }
    }

    @Test
    fun testEqualityShape(): Unit = with(KContext()) {
        val sort = mkSeqSort(intSort)
        val x = mkConst("x", sort)
        val y = mkConst("y", sort)
        val z = mkConst("z", sort)
        val a = mkConst("a", intSort)
        val b = mkConst("b", intSort)
        val empty = intSeqValue()
        fun eq(l: KExpr<KSeqSort<KIntSort>>, r: KExpr<KSeqSort<KIntSort>>) = simplify(mkEqNoSimplify(l, r))

        assertEquals(simplify(mkEqNoSimplify(a, b)), eq(mkSeqUnit(a), mkSeqUnit(b)))
        assertEquals(falseExpr, eq(mkSeqUnit(a), empty))
        assertEquals(simplify(mkAndNoSimplify(eq(x, empty), eq(y, empty))), eq(mkSeqConcat(x, y), empty))
        assertEquals(eq(y, z), eq(mkSeqConcat(x, y), mkSeqConcat(x, z)))
        assertEquals(eq(y, z), eq(mkSeqConcat(y, x), mkSeqConcat(z, x)))
        assertEquals(eq(y, empty), eq(x, mkSeqConcat(x, y)))
        assertEquals(eq(x, y), eq(mkSeqConcat(x, intSeqValue(1)), mkSeqConcat(y, intSeqValue(1))))
        assertEquals(
            simplify(mkAndNoSimplify(mkEqNoSimplify(a, mkIntNum(1)), eq(x, mkSeqConcat(intSeqValue(2), y)))),
            eq(mkSeqConcat(mkSeqUnit(a), x), mkSeqConcat(intSeqValue(1, 2), y))
        )
        assertEquals(falseExpr, eq(mkSeqConcat(intSeqValue(1), x), mkSeqConcat(intSeqValue(2), y)))
        assertEquals(falseExpr, eq(mkSeqConcat(x, intSeqValue(1)), mkSeqConcat(y, intSeqValue(2))))
        assertEquals(falseExpr, eq(mkSeqConcat(intSeqValue(1, 2), x), intSeqValue(1)))
        assertEquals(falseExpr, eq(mkSeqConcat(mkSeqUnit(a), x, mkSeqUnit(b)), mkSeqUnit(a)))
    }

    @Test
    fun testContainmentShape(): Unit = with(KContext()) {
        val sort = mkSeqSort(intSort)
        val x = mkConst("x", sort)
        val y = mkConst("y", sort)
        val e = mkSeqUnit(mkConst("e", intSort))
        val empty = intSeqValue()
        val xy = mkSeqConcat(x, y)

        assertEquals(trueExpr, mkSeqContains(x, x))
        assertEquals(trueExpr, mkSeqPrefixOf(x, x))
        assertEquals(trueExpr, mkSeqSuffixOf(x, x))
        assertEquals(trueExpr, mkSeqContains(mkSeqConcat(y, x, e), x))
        assertEquals(trueExpr, mkSeqPrefixOf(x, xy))
        assertEquals(trueExpr, mkSeqSuffixOf(y, xy))
        assertEquals(mkEq(x, empty), mkSeqContains(empty, x))
        assertEquals(mkEq(x, empty), mkSeqPrefixOf(x, empty))
        assertEquals(mkEq(x, empty), mkSeqSuffixOf(x, empty))
        assertEquals(simplify(mkEqNoSimplify(xy, empty)), simplify(mkSeqPrefixOfNoSimplify(xy, empty)))

        assertEquals(mkSeqPrefixOf(intSeqValue(2), x), mkSeqPrefixOf(intSeqValue(1, 2), mkSeqConcat(intSeqValue(1), x)))
        assertEquals(falseExpr, mkSeqPrefixOf(intSeqValue(1, 2), mkSeqConcat(intSeqValue(2), x)))
        assertEquals(mkSeqSuffixOf(x, y), mkSeqSuffixOf(mkSeqConcat(x, e), mkSeqConcat(y, e)))
        assertEquals(falseExpr, mkSeqSuffixOf(mkSeqConcat(x, intSeqValue(1)), mkSeqConcat(y, intSeqValue(2))))

        assertEquals(falseExpr, mkSeqContains(intSeqValue(1), mkSeqConcat(e, intSeqValue(2))))
        assertEquals(falseExpr, mkSeqPrefixOf(mkSeqConcat(intSeqValue(1), e, x, e), mkSeqConcat(intSeqValue(1), e)))
    }

    @Test
    fun testPositionalShape(): Unit = with(KContext()) {
        val sort = mkSeqSort(intSort)
        val x = mkConst("x", sort)
        val a = mkConst("a", intSort)
        val i = mkConst("i", intSort)
        val unitA = mkSeqUnit(a)
        val oneTwoX = mkSeqConcat(intSeqValue(1, 2), x)

        assertEquals(a, mkSeqNth(unitA, mkIntNum(0)))
        assertEquals(mkIntNum(2), mkSeqNth(oneTwoX, mkIntNum(1)))
        assertEquals(a, mkSeqNth(mkSeqConcat(unitA, intSeqValue(2), x), mkIntNum(0)))
        assertEquals(mkIntNum(2), mkSeqNth(mkSeqConcat(unitA, intSeqValue(2), x), mkIntNum(1)))
        val outOfHead = mkSeqNthNoSimplify(oneTwoX, mkIntNum(2))
        assertEquals(outOfHead, mkSeqNth(oneTwoX, mkIntNum(2)))
        assertEquals(mkSeqNthNoSimplify(unitA, mkIntNum(-1)), mkSeqNth(unitA, mkIntNum(-1)))

        assertEquals(intSeqValue(2), mkSeqAt(oneTwoX, mkIntNum(1)))
        assertEquals(unitA, mkSeqAt(mkSeqConcat(unitA, x), mkIntNum(0)))
        assertEquals(intSeqValue(), mkSeqAt(x, mkIntNum(-1)))
        assertEquals(mkSeqAtNoSimplify(oneTwoX, mkIntNum(2)), mkSeqAt(oneTwoX, mkIntNum(2)))

        val oneTwoThreeX = mkSeqConcat(intSeqValue(1, 2, 3), x)
        assertEquals(intSeqValue(1, 2), mkSeqExtract(oneTwoThreeX, mkIntNum(0), mkIntNum(2)))
        assertEquals(intSeqValue(2, 3), mkSeqExtract(oneTwoThreeX, mkIntNum(1), mkIntNum(2)))
        val unitATwoX = mkSeqConcat(unitA, intSeqValue(2), x)
        assertEquals(mkSeqConcat(unitA, intSeqValue(2)), mkSeqExtract(unitATwoX, mkIntNum(0), mkIntNum(2)))
        assertEquals(intSeqValue(), mkSeqExtract(x, mkIntNum(-1), i))
        assertEquals(intSeqValue(), mkSeqExtract(x, i, mkIntNum(0)))
        assertEquals(intSeqValue(), mkSeqExtract(x, i, mkIntNum(-2)))
        assertEquals(x, mkSeqExtract(x, mkIntNum(0), mkSeqLength(x)))
        val beyondHead = mkSeqExtractNoSimplify(mkSeqConcat(intSeqValue(1), x), mkIntNum(0), mkIntNum(2))
        assertEquals(beyondHead, mkSeqExtract(mkSeqConcat(intSeqValue(1), x), mkIntNum(0), mkIntNum(2)))
    }

    @Test
    fun testReplaceAndIndexIdentities() = runTest({ mkSeqSort(intSort) }) { sort: KSeqSort<KIntSort>, checker ->
        val x = mkConst("x", sort)
        val y = mkConst("y", sort)
        val z = mkConst("z", sort)
        val empty = intSeqValue()

        fun <T : KSort> checkIdentities(cases: List<Pair<KExpr<T>, KExpr<T>>>) {
            for ((unsimplified, expected) in cases) {
                val simplified = simplify(unsimplified)
                assertEquals(expected, simplified, "$unsimplified")
                checker.check(unsimplifiedExpr = unsimplified, simplifiedExpr = simplified) { "$unsimplified" }
            }
        }

        checkIdentities(listOf(
            mkSeqReplaceNoSimplify(x, y, y) to x,
            mkSeqReplaceNoSimplify(x, x, z) to z,
            mkSeqReplaceAllNoSimplify(x, y, y) to x,
        ))
        // Z3 answers unknown on the equivalence: an empty sequence has no occurrences, an empty pattern keeps it
        assertEquals(empty, simplify(mkSeqReplaceAllNoSimplify(empty, y, z)))

        checkIdentities(listOf(
            mkSeqIndexOfNoSimplify(x, x, mkIntNum(0)) to mkIntNum(0),
            mkSeqIndexOfNoSimplify(x, y, mkIntNum(-1)) to mkIntNum(-1),
        ))
    }

    private fun KContext.positionalArgs(sort: KSeqSort<KIntSort>): List<KExpr<KSeqSort<KIntSort>>> {
        val x = mkConst("x", sort)
        return intSeqArgs(sort) + listOf(
            mkSeqConcat(intSeqValue(1, 2), x),
            mkSeqConcat(mkSeqUnit(mkConst("e", intSort)), intSeqValue(2), x),
        )
    }

    private fun KContext.equalityArgs(sort: KSeqSort<KIntSort>): List<KExpr<KSeqSort<KIntSort>>> {
        val x = mkConst("x", sort)
        val y = mkConst("y", sort)
        val e = mkSeqUnit(mkConst("e", intSort))
        return intSeqArgs(sort) + listOf(
            mkSeqConcat(x, y),
            mkSeqConcat(intSeqValue(1), x),
            mkSeqConcat(intSeqValue(2), y),
            mkSeqConcat(intSeqValue(1, 2), y),
            mkSeqConcat(e, x),
            mkSeqConcat(x, e),
            mkSeqConcat(x, intSeqValue(1, 2)),
            mkSeqConcat(e, x, intSeqValue(2)),
        )
    }

    private fun <T : KSort> KContext.simplify(expr: KExpr<T>): KExpr<T> = KExprSimplifier(this).apply(expr)

    /**
     * Check that [KExprSimplifier] rewrites [expr] into an equivalent expression.
     * Used for rules that only the simplifier applies, such as equalities.
     * */
    private fun <T : KSort> TestRunner.checkSimplifier(
        expr: KExpr<T>,
        printArgs: () -> String
    ) = check(unsimplifiedExpr = expr, simplifiedExpr = KExprSimplifier(expr.ctx).apply(expr), printArgs)

    private fun KContext.intSeqArgs(sort: KSeqSort<KIntSort>): List<KExpr<KSeqSort<KIntSort>>> {
        val x = mkConst("x", sort)
        val y = mkConst("y", sort)
        val e = mkConst("e", intSort)
        return listOf(
            x,
            y,
            mkSeqValue(sort, emptyList()),
            mkSeqEmptyNoSimplify(sort),
            mkSeqValue(sort, listOf(mkIntNum(1))),
            mkSeqValue(sort, listOf(mkIntNum(1), mkIntNum(2))),
            mkSeqUnitNoSimplify(e),
            mkSeqUnitNoSimplify(mkIntNum(4)),
            mkSeqConcatNoSimplify(listOf(x, mkSeqValue(sort, listOf(mkIntNum(3))))),
            mkSeqConcatNoSimplify(listOf(mkSeqEmptyNoSimplify(sort), y)),
        )
    }

    /**
     * Symbolic sequences, empty sequences and values that are prefixes, suffixes and infixes of each other.
     * */
    private fun KContext.containmentArgs(sort: KSeqSort<KIntSort>): List<KExpr<KSeqSort<KIntSort>>> =
        intSeqArgs(sort) + listOf(
            intSeqValue(2),
            intSeqValue(1, 2, 3),
            intSeqValue(2, 1),
            mkSeqConcat(mkConst("x", sort), mkConst("y", sort)),
            mkSeqConcat(intSeqValue(1), mkConst("x", sort)),
            mkSeqConcat(intSeqValue(1, 2), mkConst("x", sort)),
            mkSeqConcat(mkConst("x", sort), intSeqValue(2, 3)),
            mkSeqConcat(mkSeqUnit(mkConst("e", intSort)), mkConst("x", sort), mkSeqUnit(mkConst("f", intSort))),
        )

    /**
     * Sequences to search in: symbolic, empty, and values with repeated and overlapping occurrences.
     * */
    private fun KContext.searchArgs(sort: KSeqSort<KIntSort>): List<KExpr<KSeqSort<KIntSort>>> = listOf(
        mkConst("x", sort),
        mkSeqValue(sort, emptyList()),
        mkSeqEmptyNoSimplify(sort),
        intSeqValue(1),
        intSeqValue(1, 2, 3),
        intSeqValue(1, 2, 1, 2, 1),
        mkSeqConcatNoSimplify(listOf(mkConst("x", sort), intSeqValue(3))),
    )

    /**
     * Patterns: symbolic, empty, found, not found and overlapping.
     * */
    private fun KContext.patternArgs(sort: KSeqSort<KIntSort>): List<KExpr<KSeqSort<KIntSort>>> = listOf(
        mkConst("y", sort),
        mkSeqValue(sort, emptyList()),
        mkSeqEmptyNoSimplify(sort),
        intSeqValue(1),
        intSeqValue(2, 1),
        intSeqValue(1, 2, 1),
        intSeqValue(4),
        mkSeqUnitNoSimplify(mkConst("e", intSort)),
    )

    private fun KContext.replacementArgs(sort: KSeqSort<KIntSort>): List<KExpr<KSeqSort<KIntSort>>> = listOf(
        mkConst("z", sort),
        mkSeqValue(sort, emptyList()),
        intSeqValue(9),
    )

    /**
     * `c_0 = x`, `c_k = c_(k-1) ++ e ++ c_(k-1)`: each level shares the previous one.
     * */
    private fun KContext.sharedConcatChain(sort: KSeqSort<KIntSort>, depth: Int): KExpr<KSeqSort<KIntSort>> {
        var chain: KExpr<KSeqSort<KIntSort>> = mkConst("x", sort)
        val element = mkSeqUnitNoSimplify(mkConst("e", intSort))
        repeat(depth) {
            chain = mkSeqConcatNoSimplify(listOf(chain, element, chain))
        }
        return chain
    }

    /**
     * Symbolic, negative, in-range and out-of-range indices and lengths.
     * */
    private fun KContext.indexArgs(): List<KExpr<KIntSort>> = listOf(
        mkConst("i", intSort),
        mkIntNum(-1),
        mkIntNum(0),
        mkIntNum(1),
        mkIntNum(2),
        mkIntNum(5),
    )

    private fun KContext.intSeqValue(vararg elements: Int): KExpr<KSeqSort<KIntSort>> =
        mkSeqValue(mkSeqSort(intSort), elements.map { mkIntNum(it) })

    companion object {
        private val elementSorts: List<KContext.() -> KSort> = listOf(
            { intSort },
            { boolSort },
            { bv8Sort },
            { mkSeqSort(intSort) },
        )
    }
}
