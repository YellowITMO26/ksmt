package io.ksmt.test

import io.ksmt.KContext
import io.ksmt.KContext.SimplificationMode.NO_SIMPLIFY
import io.ksmt.expr.KApp
import io.ksmt.expr.KConst
import io.ksmt.expr.KExpr
import io.ksmt.expr.KSeqAtExpr
import io.ksmt.expr.KSeqConcatExpr
import io.ksmt.expr.KSeqContainsExpr
import io.ksmt.expr.KSeqEmptyExpr
import io.ksmt.expr.KSeqExtractExpr
import io.ksmt.expr.KSeqIndexOfExpr
import io.ksmt.expr.KSeqLengthExpr
import io.ksmt.expr.KSeqNthExpr
import io.ksmt.expr.KSeqPrefixOfExpr
import io.ksmt.expr.KSeqReplaceAllExpr
import io.ksmt.expr.KSeqReplaceExpr
import io.ksmt.expr.KSeqSuffixOfExpr
import io.ksmt.expr.KSeqUnitExpr
import io.ksmt.expr.KSeqValue
import io.ksmt.expr.KUninterpretedSortValue
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration
import io.ksmt.solver.KSolverException
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.KSolverUnsupportedFeatureException
import io.ksmt.solver.KTheory
import io.ksmt.solver.bitwuzla.KBitwuzlaSolver
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.cvc5.KCvc5SolverConfiguration
import io.ksmt.solver.portfolio.KPortfolioSolverManager
import io.ksmt.solver.runner.KSolverRunnerManager
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.z3.KZ3SMTLibParser
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.KArraySortBase
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KIntSort
import io.ksmt.sort.KSeqSort
import io.ksmt.sort.KSort
import io.ksmt.sort.KUninterpretedSort
import io.ksmt.test.crosssolver.OracleEquivalenceChecker
import io.ksmt.test.crosssolver.RoundTripSolver
import io.ksmt.test.crosssolver.assertModelSatisfies
import io.ksmt.utils.uncheckedCast
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.MethodSource
import kotlin.random.Random
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class SeqTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("modelSolvers")
    fun arrayElementsRemainExpressions(solverName: String): Unit = with(KContext()) {
        createModelSolver(solverName, this).use { solver ->
            val xs = mkConst("xs", mkSeqSort(mkArraySort(intSort, intSort)))
            solver.assert(xs.len eq mkIntNum(2))
            solver.assert(xs[mkIntNum(0)] neq xs[mkIntNum(1)])
            assertEquals(KSolverStatus.SAT, solver.check(CHECK_TIMEOUT))
            val value = solver.model().eval(xs, isComplete = true)
            assertIs<KSeqConcatExpr<*>>(value)
            assertEquals(mkIntNum(2), value.len)
        }
    }

    @ParameterizedTest(name = "{0} with {1} oracle")
    @MethodSource("solversWithOracles")
    fun roundTripIsEquivalentToOriginal(
        solver: RoundTripSolver,
        oracleSolver: KClass<out KSolver<KSolverConfiguration>>
    ): Unit = with(KContext(simplificationMode = NO_SIMPLIFY)) {
        oracleManager.createSolver(this, oracleSolver).use { oracle ->
            solver.open(this).use { bridge ->
                val checker = OracleEquivalenceChecker(this, oracle, CHECK_TIMEOUT)
                val samples = sampleExpressions()
                checker.runSamples(samples) { bridge.roundTrip(it) }

                assertEquals(samples.size, checker.stats.total)
                checker.stats.assertNoFailures(allowIgnored = false)
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(RoundTripSolver::class, names = ["Z3", "CVC5"])
    fun roundTripFoldsSequenceValues(solver: RoundTripSolver): Unit = with(KContext(simplificationMode = NO_SIMPLIFY)) {
        solver.open(this).use { bridge ->
            val sort = mkSeqSort(intSort)
            val values = listOf(
                mkSeqValue(sort, emptyList()),
                mkSeqValue(sort, listOf(mkIntNum(1))),
                mkSeqValue(sort, listOf(mkIntNum(1), mkIntNum(2), mkIntNum(1))),
            )
            values.forEach { assertEquals(it, bridge.roundTrip(it)) }

            val unitsConcat = mkSeqConcatNoSimplify(listOf(mkSeqUnitNoSimplify(mkIntNum(7)), mkSeqEmptyNoSimplify(sort)))
            assertEquals(mkSeqValue(sort, listOf(mkIntNum(7))), bridge.roundTrip(unitsConcat))
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modelSolvers")
    fun modelGivesSequenceValues(solverName: String): Unit = with(KContext()) {
        createModelSolver(solverName, this).use { solver ->
            val x = mkConst("x", mkSeqSort(intSort))
            // Demo: len(x ++ unit(1)) = 3
            val demo = (x + mkSeqUnit(mkIntNum(1))).len eq mkIntNum(3)
            solver.assert(demo)
            assertEquals(KSolverStatus.SAT, solver.check(CHECK_TIMEOUT))

            val model = solver.model()
            val xValue = assertIs<KSeqValue<KIntSort>>(model.eval(x, isComplete = true))
            assertEquals(2, xValue.elements.size)
            assertModelSatisfies(model, listOf(demo))
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modelSolvers")
    fun modelGivesSequenceValuesOverUninterpretedSort(solverName: String): Unit = with(KContext()) {
        createModelSolver(solverName, this).use { solver ->
            val sort = mkSeqSort(mkUninterpretedSort("U"))
            val x = mkConst("x", sort)
            val y = mkConst("y", sort)
            val b = mkConst("b", sort)
            val i = mkConst("i", intSort)
            val lengths = listOf(x.len eq mkIntNum(2), b.len eq mkIntNum(0))
            solver.assert(lengths)
            // cvc5 gives y the out-of-bounds element (seq.nth (as seq.empty (Seq U)) -1) as a model value
            solver.assert(mkSeqSuffixOf(mkSeqUnit(mkSeqNth(b, i)), y))
            assertEquals(KSolverStatus.SAT, solver.check(CHECK_TIMEOUT))

            val model = solver.model()
            val xValue = assertIs<KSeqValue<KUninterpretedSort>>(model.eval(x, isComplete = true))
            assertEquals(2, xValue.elements.size)
            val yValue = assertIs<KSeqValue<KUninterpretedSort>>(model.eval(y, isComplete = true))
            assertTrue(yValue.elements.all { it is KUninterpretedSortValue })
            assertModelSatisfies(model, lengths)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modelSolvers")
    fun modelValuesSatisfyAssertions(solverName: String): Unit = with(KContext()) {
        createModelSolver(solverName, this).use { solver ->
            val intSeq = mkSeqSort(intSort)
            val x = mkConst("x", intSeq)
            val y = mkConst("y", intSeq)
            val z = mkConst("z", mkSeqSort(bv8Sort))
            val nested = mkConst("n", mkSeqSort(intSeq))

            val expected = mkSeqValue(intSeq, listOf(mkIntNum(1), mkIntNum(2), mkIntNum(3)))
            val assertions = listOf(
                (x + y) eq expected,
                x.len eq mkIntNum(1),
                z.len eq mkIntNum(2),
                nested eq mkSeqUnit(x + y),
            )
            solver.assert(assertions)
            assertEquals(KSolverStatus.SAT, solver.check(CHECK_TIMEOUT))

            val model = solver.model()
            assertEquals(mkSeqValue(intSeq, listOf(mkIntNum(1))), model.eval(x, isComplete = true))
            assertEquals(mkSeqValue(intSeq, listOf(mkIntNum(2), mkIntNum(3))), model.eval(y, isComplete = true))
            assertIs<KSeqValue<*>>(model.eval(z, isComplete = true))
            assertEquals(mkSeqValue(mkSeqSort(intSeq), listOf(expected)), model.eval(nested, isComplete = true))
            assertModelSatisfies(model, assertions)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modelSolvers")
    fun positionalOperationsModel(solverName: String): Unit = with(KContext()) {
        createModelSolver(solverName, this).use { solver ->
            val intSeq = mkSeqSort(intSort)
            val x = mkConst("x", intSeq)
            val i = mkConst("i", intSort)

            val assertions = listOf(
                x.len eq mkIntNum(4),
                mkSeqAt(x, mkIntNum(0)) eq seqOf(7),
                mkSeqExtract(x, mkIntNum(1), mkIntNum(2)) eq seqOf(5, 6),
                mkSeqExtract(x, mkIntNum(2), mkIntNum(100)) eq seqOf(6, 9),
                mkSeqExtract(x, mkIntNum(-1), mkIntNum(2)) eq seqOf(),
                mkSeqAt(x, mkIntNum(4)) eq seqOf(),
                // nth is underspecified out of bounds, so the index is constrained to be in bounds
                i ge mkIntNum(0),
                i lt x.len,
                x[i] eq mkIntNum(9),
            )
            solver.assert(assertions)
            assertEquals(KSolverStatus.SAT, solver.check(CHECK_TIMEOUT))

            val model = solver.model()
            assertEquals(seqOf(7, 5, 6, 9), model.eval(x, isComplete = true))
            assertEquals(mkIntNum(3), model.eval(i, isComplete = true))
            assertEquals(mkIntNum(5), model.eval(x[mkIntNum(1)], isComplete = true))
            assertEquals(seqOf(6), model.eval(mkSeqAt(x, mkIntNum(2)), isComplete = true))
            assertModelSatisfies(model, assertions)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modelSolvers")
    fun containmentPredicatesModel(solverName: String): Unit = with(KContext()) {
        createModelSolver(solverName, this).use { solver ->
            val intSeq = mkSeqSort(intSort)
            val x = mkConst("x", intSeq)
            val y = mkConst("y", intSeq)

            val assertions = listOf(
                x.len eq mkIntNum(4),
                mkSeqPrefixOf(seqOf(1, 2), x),
                mkSeqSuffixOf(seqOf(4), x),
                mkSeqContains(x, seqOf(2, 3)),
                y.len eq mkIntNum(2),
                mkSeqContains(x, y),
                !mkSeqPrefixOf(y, x),
                !mkSeqSuffixOf(y, x),
            )
            solver.assert(assertions)
            assertEquals(KSolverStatus.SAT, solver.check(CHECK_TIMEOUT))

            val model = solver.model()
            assertEquals(seqOf(1, 2, 3, 4), model.eval(x, isComplete = true))
            assertEquals(seqOf(2, 3), model.eval(y, isComplete = true))
            assertEquals(trueExpr, model.eval(mkSeqContains(x, seqOf(3, 4)), isComplete = true))
            assertEquals(falseExpr, model.eval(mkSeqPrefixOf(seqOf(2), x), isComplete = true))
            assertModelSatisfies(model, assertions)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modelSolvers")
    fun searchAndReplaceModel(solverName: String): Unit = with(KContext()) {
        createModelSolver(solverName, this).use { solver ->
            val intSeq = mkSeqSort(intSort)
            val x = mkConst("x", intSeq)
            val y = mkConst("y", intSeq)

            val assertions = listOf(
                x.len eq mkIntNum(3),
                mkSeqPrefixOf(seqOf(1), x),
                mkSeqIndexOf(x, seqOf(2), mkIntNum(0)) eq mkIntNum(1),
                mkSeqIndexOf(x, seqOf(1), mkIntNum(1)) eq mkIntNum(2),
                mkSeqReplace(x, seqOf(1), seqOf(7, 7)) eq y,
            )
            solver.assert(assertions)
            assertEquals(KSolverStatus.SAT, solver.check(CHECK_TIMEOUT))

            val model = solver.model()
            assertEquals(seqOf(1, 2, 1), model.eval(x, isComplete = true))
            assertEquals(seqOf(7, 7, 2, 1), model.eval(y, isComplete = true))
            assertEquals(mkIntNum(-1), model.eval(mkSeqIndexOf(x, seqOf(3), mkIntNum(0)), isComplete = true))
            assertEquals(mkIntNum(-1), model.eval(mkSeqIndexOf(x, seqOf(), mkIntNum(4)), isComplete = true))
            assertEquals(seqOf(9, 1, 2, 1), model.eval(mkSeqReplace(x, seqOf(), seqOf(9)), isComplete = true))
            assertModelSatisfies(model, assertions)
        }
    }

    /**
     * Z3 returns unknown on seq.replace_all, so only solvers that can decide it are checked.
     * */
    @ParameterizedTest(name = "{0}")
    @MethodSource("replaceAllModelSolvers")
    fun replaceAllModel(solverName: String): Unit = with(KContext()) {
        createModelSolver(solverName, this).use { solver ->
            val intSeq = mkSeqSort(intSort)
            val x = mkConst("x", intSeq)
            val y = mkConst("y", intSeq)

            val assertions = listOf(
                x eq seqOf(1, 1, 1, 2, 1),
                mkSeqReplaceAll(x, seqOf(1, 1), seqOf(9)) eq y,
            )
            solver.assert(assertions)
            assertEquals(KSolverStatus.SAT, solver.check(CHECK_TIMEOUT))

            val model = solver.model()
            assertEquals(seqOf(9, 1, 2, 1), model.eval(y, isComplete = true))
            assertEquals(seqOf(2), model.eval(mkSeqReplaceAll(x, seqOf(1), seqOf()), isComplete = true))
            assertModelSatisfies(model, assertions)
        }
    }

    /**
     * Z3 can't check seq.replace_all equivalence (it returns unknown), so the simplifier is checked with cvc5 here.
     * */
    @Test
    fun replaceAllSimplificationIsEquivalent(): Unit = with(KContext()) {
        oracleManager.createSolver(this, KCvc5Solver::class).use { oracle ->
            val checker = OracleEquivalenceChecker(this, oracle, CHECK_TIMEOUT)
            val intSeq = mkSeqSort(intSort)

            val args = listOf(mkConst("x", intSeq), seqOf(), mkSeqEmptyNoSimplify(intSeq), seqOf(1, 2, 1, 2, 1))
            val patterns = listOf(
                mkConst("y", intSeq), seqOf(), mkSeqEmptyNoSimplify(intSeq),
                seqOf(1), seqOf(1, 2, 1), seqOf(4), mkSeqUnitNoSimplify(mkConst("e", intSort)),
            )
            val replacements = listOf(mkConst("z", intSeq), seqOf(), seqOf(9))

            for (arg in args) {
                for (pattern in patterns) {
                    for (replacement in replacements) {
                        checker.checkEquivalent(
                            mkSeqReplaceAllNoSimplify(arg, pattern, replacement),
                            mkSeqReplaceAll(arg, pattern, replacement)
                        )
                    }
                }
            }

            checker.stats.assertNoFailures(allowIgnored = false)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modelSolvers")
    fun outOfBoundsNthIsNotInventedInModel(solverName: String): Unit = with(KContext()) {
        createModelSolver(solverName, this).use { solver ->
            val intSeq = mkSeqSort(intSort)
            val x = mkConst("x", intSeq)
            val outOfBounds = x[mkIntNum(2)]

            solver.assert(x eq mkSeqValue(intSeq, listOf(mkIntNum(3))))
            solver.assert(outOfBounds eq mkIntNum(5))
            assertEquals(KSolverStatus.SAT, solver.check(CHECK_TIMEOUT))

            val model = solver.model()
            val xValue = mkSeqValue(intSeq, listOf(mkIntNum(3)))
            assertEquals(xValue, model.eval(x, isComplete = true))
            // Either the solver's own interpretation of the underspecified application or no evaluation at all
            val evaluated = model.eval(outOfBounds, isComplete = true)
            assertTrue(evaluated in setOf(mkIntNum(5), mkSeqNthNoSimplify(xValue, mkIntNum(2))), "$evaluated")
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(RoundTripSolver::class, names = ["BITWUZLA", "YICES"])
    fun unsupportedSolverBridgesThrow(solver: RoundTripSolver): Unit = with(KContext(simplificationMode = NO_SIMPLIFY)) {
        solver.open(this).use { bridge ->
            for (expr in sampleExpressions()) {
                assertFailsWith<KSolverUnsupportedFeatureException>("$expr") { bridge.roundTrip(expr) }
            }
        }
    }

    @ParameterizedTest
    @MethodSource("z3StringFormulas")
    fun z3StringTermsAreRejected(formula: String): Unit = with(KContext()) {
        assertFailsWith<KSolverUnsupportedFeatureException> { KZ3SMTLibParser(this).parse(formula) }
    }

    @Test
    fun z3SequenceFormulasAreParsed(): Unit = with(KContext()) {
        val x = mkConst("x", mkSeqSort(intSort))
        val parsed = KZ3SMTLibParser(this).parse("(declare-const x (Seq Int)) (assert (= (seq.len x) 2))")
        assertEquals(listOf(mkIntNum(2) eq x.len), parsed)
    }

    @ParameterizedTest(name = "{0} with logic {1}")
    @MethodSource("cvc5SolversWithoutStringLogics")
    fun cvc5LogicWithoutStringsIsRejectedWithHint(solverName: String, logic: String): Unit = with(KContext()) {
        createCvc5Solver(solverName, this, logic).use { solver ->
            val x = mkConst("x", mkSeqSort(intSort))
            val ex = assertFailsWith<KSolverUnsupportedFeatureException> {
                solver.assert(x.len eq mkIntNum(2))
            }
            assertTrue("Use a logic that includes strings" in ex.message.orEmpty(), "No hint in: ${ex.message}")

            assertFailsWith<KSolverUnsupportedFeatureException> {
                val unit = mkSeqUnitNoSimplify(mkConst("i", intSort))
                solver.checkWithAssumptions(listOf(mkSeqLengthNoSimplify(unit) eq mkIntNum(3)), CHECK_TIMEOUT)
            }
        }
    }

    /**
     * Under a logic without sequences Z3 treated `(Seq Int)` as an uninterpreted sort and answered SAT here.
     * The portfolio reports that all its solvers failed, with their exceptions suppressed.
     * */
    @ParameterizedTest(name = "{0}")
    @MethodSource("modelSolvers")
    fun theoriesWithoutSequencesRejectSequences(solverName: String): Unit = with(KContext()) {
        createModelSolver(solverName, this).use { solver ->
            solver.configure { optimizeForTheories(setOf(KTheory.LIA)) }

            val expected =
                if (solverName == PORTFOLIO) KSolverException::class else KSolverUnsupportedFeatureException::class
            assertFailsWith(expected) {
                solver.assert(unsatisfiableExtractPastEnd())
                solver.check(CHECK_TIMEOUT)
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modelSolvers")
    fun declaredSequenceTheorySolvesSequences(solverName: String): Unit = with(KContext()) {
        createModelSolver(solverName, this).use { solver ->
            solver.configure { optimizeForTheories(setOf(KTheory.Seq, KTheory.LIA)) }
            solver.assert(unsatisfiableExtractPastEnd())

            assertEquals(KSolverStatus.UNSAT, solver.check(CHECK_TIMEOUT))
        }
    }

    @ParameterizedTest(name = "{0} with logic {1}")
    @MethodSource("cvc5SolversWithStringLogics")
    fun cvc5LogicWithStringsSolvesSequences(solverName: String, logic: String?): Unit = with(KContext()) {
        createCvc5Solver(solverName, this, logic).use { solver ->
            val x = mkConst("x", mkSeqSort(intSort))
            solver.assert(x.len eq mkIntNum(2))
            assertEquals(KSolverStatus.SAT, solver.check(CHECK_TIMEOUT))
        }
    }

    @Test
    fun unsupportedSolversThrowOnAssert(): Unit = with(KContext()) {
        val x = mkConst("x", mkSeqSort(bv8Sort))
        val assertion = x.len eq mkIntNum(1)

        KBitwuzlaSolver(this).use { solver ->
            assertFailsWith<KSolverUnsupportedFeatureException> { solver.assert(assertion) }
        }
        KYicesSolver(this).use { solver ->
            assertFailsWith<KSolverUnsupportedFeatureException> { solver.assert(assertion) }
        }
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("generatorSeeds")
    fun generatorCoversEverySequenceOperation(seed: Int): Unit = with(KContext()) {
        val generated = generateSequenceExpressions(this, seed)

        val generatedKinds = generated.mapTo(mutableSetOf()) { it::class }
        val missing = SEQ_EXPRESSION_KINDS - generatedKinds
        assertTrue(missing.isEmpty(), "Not generated: ${missing.map { it.simpleName }}")

        val nested = generated.filter { it.sort.isNestedSeq() }
        assertTrue(nested.isEmpty(), "Nested sequences generated: ${nested.take(5)}")
    }

    @ParameterizedTest(name = "{0} with {1} oracle, seed {2}")
    @MethodSource("solversWithOraclesAndSeeds")
    fun generatedRoundTripIsEquivalentToOriginal(
        solver: RoundTripSolver,
        oracleSolver: KClass<out KSolver<KSolverConfiguration>>,
        seed: Int
    ): Unit = with(KContext()) {
        val samples = generateSequenceExpressions(this, seed)
            .filter { it::class in SEQ_EXPRESSION_KINDS }
            .shuffled(Random(seed))
            .take(GENERATED_SAMPLES)
            .uncheckedCast<List<KExpr<*>>, List<KExpr<KSort>>>()

        oracleManager.createSolver(this, oracleSolver).use { oracle ->
            solver.open(this).use { bridge ->
                val checker = OracleEquivalenceChecker(this, oracle, GENERATED_CHECK_TIMEOUT)
                checker.runSamples(samples) { bridge.roundTrip(it) }

                checker.stats.assertNoFailures()
                assertTrue(checker.stats.passed > samples.size / 2, "Too few samples passed: ${checker.stats.passed}")
            }
        }
    }

    /**
     * Solvers run through the runner, since cvc5 may ignore the check timeout on generated formulas.
     * Each formula gets a fresh solver, because a timeout kills the solver process.
     *
     * A formula may evaluate to neither true nor false when it contains an underspecified application
     * (e.g. nth out of bounds) that KSMT leaves unevaluated. Such formulas are inconclusive and skipped.
     *
     * Model values of sequence constants are checked to be sequence values, except for element sorts
     * without KSMT values (arrays).
     * */
    @ParameterizedTest(name = "{0}, seed {1}")
    @MethodSource("generatedModelSolversAndSeeds")
    fun generatedFormulaModelsSatisfyFormulas(
        solver: KClass<out KSolver<KSolverConfiguration>>,
        seed: Int
    ): Unit = with(KContext()) {
        val formulas = generateSequenceExpressions(this, seed)
            .filter { it.sort == boolSort && it.mentionsSeq() }
            .shuffled(Random(seed))
            .take(GENERATED_SAMPLES)
            .uncheckedCast<List<KExpr<*>>, List<KExpr<KBoolSort>>>()

        var satisfied = 0
        formulas.forEachIndexed { idx, formula ->
            oracleManager.createSolver(this, solver).use { runner ->
                runner.assert(formula)
                if (runner.check(GENERATED_CHECK_TIMEOUT) == KSolverStatus.SAT) {
                    val model = runner.model()
                    formula.foldableSeqConstants().forEach { constant ->
                        assertIs<KSeqValue<*>>(model.eval(constant, isComplete = true), "Generated formula #$idx")
                    }
                    val value = model.eval(formula, isComplete = true)
                    assertTrue(value != falseExpr, "Model violates generated formula #$idx")
                    if (value == trueExpr) satisfied++
                }
            }
        }
        assertTrue(satisfied > 0, "No generated formula was checked")
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("smokeFormulaCases")
    fun smokeFormulasHaveExpectedStatus(solverName: String, formulaName: String): Unit = with(KContext()) {
        val (expectedStatus, assertions) = smokeFormulas().getValue(formulaName)
        createModelSolver(solverName, this).use { solver ->
            solver.assert(assertions)
            assertEquals(expectedStatus, solver.check(CHECK_TIMEOUT))
            if (expectedStatus == KSolverStatus.SAT) {
                assertModelSatisfies(solver.model(), assertions)
            }
        }
    }

    private fun KContext.sampleExpressions(): List<KExpr<KSort>> {
        val intSeq = mkSeqSort(intSort)
        val bvSeq = mkSeqSort(bv8Sort)
        val nestedSeq = mkSeqSort(intSeq)

        val x = mkConst("x", intSeq)
        val y = mkConst("y", intSeq)
        val e = mkConst("e", intSort)
        val b = mkConst("b", bvSeq)
        val n = mkConst("n", nestedSeq)

        return listOf(
            mkSeqEmptyNoSimplify(intSeq),
            mkSeqEmptyNoSimplify(nestedSeq),
            mkSeqUnitNoSimplify(e),
            mkSeqUnitNoSimplify(mkBv(3.toByte())),
            mkSeqUnitNoSimplify(x),
            mkSeqConcatNoSimplify(listOf(x, y)),
            mkSeqConcatNoSimplify(listOf(x, mkSeqUnitNoSimplify(e), y)),
            mkSeqConcatNoSimplify(listOf(n, mkSeqUnitNoSimplify(x))),
            mkSeqLengthNoSimplify(x),
            mkSeqLengthNoSimplify(b),
            mkSeqLengthNoSimplify(mkSeqConcatNoSimplify(listOf(x, y))),
            mkSeqValue(intSeq, emptyList()),
            mkSeqValue(intSeq, listOf(mkIntNum(1), mkIntNum(2), mkIntNum(3))),
            mkSeqValue(nestedSeq, listOf(mkSeqValue(intSeq, listOf(mkIntNum(4))), mkSeqValue(intSeq, emptyList()))),
            demoFormula(x),
            mkSeqExtractNoSimplify(x, e, mkIntNum(2)),
            mkSeqExtractNoSimplify(x, mkIntNum(-1), mkIntNum(5)),
            mkSeqExtractNoSimplify(b, mkIntNum(1), e),
            mkSeqAtNoSimplify(x, e),
            mkSeqAtNoSimplify(n, mkIntNum(3)),
            mkSeqAtNoSimplify(mkSeqValue(intSeq, listOf(mkIntNum(1))), mkIntNum(1)),
            mkSeqExtractNoSimplify(mkSeqValue(intSeq, listOf(mkIntNum(1), mkIntNum(2))), mkIntNum(2), mkIntNum(1)),
            mkSeqNthNoSimplify(x, e),
            mkSeqNthNoSimplify(b, mkIntNum(0)),
            mkSeqNthNoSimplify(n, e),
            mkSeqNthNoSimplify(x, mkIntNum(-1)) eq e,
            mkSeqContainsNoSimplify(x, y),
            mkSeqContainsNoSimplify(x, mkSeqEmptyNoSimplify(intSeq)),
            mkSeqContainsNoSimplify(mkSeqValue(intSeq, emptyList()), x),
            mkSeqContainsNoSimplify(n, mkSeqUnitNoSimplify(x)),
            mkSeqPrefixOfNoSimplify(x, y),
            mkSeqPrefixOfNoSimplify(mkSeqValue(intSeq, emptyList()), x),
            mkSeqPrefixOfNoSimplify(x, mkSeqEmptyNoSimplify(intSeq)),
            mkSeqPrefixOfNoSimplify(mkSeqUnitNoSimplify(mkBv(1.toByte())), b),
            mkSeqSuffixOfNoSimplify(x, y),
            mkSeqSuffixOfNoSimplify(mkSeqEmptyNoSimplify(intSeq), x),
            mkSeqSuffixOfNoSimplify(x, mkSeqValue(intSeq, emptyList())),
            mkSeqSuffixOfNoSimplify(mkSeqValue(intSeq, listOf(mkIntNum(2), mkIntNum(3))), x),
        ).uncheckedCast<List<KExpr<*>>, List<KExpr<KSort>>>() + searchAndReplaceSamples()
    }

    private fun KContext.searchAndReplaceSamples(): List<KExpr<KSort>> {
        val intSeq = mkSeqSort(intSort)
        val bvSeq = mkSeqSort(bv8Sort)

        val x = mkConst("x", intSeq)
        val y = mkConst("y", intSeq)
        val e = mkConst("e", intSort)
        val b = mkConst("b", bvSeq)
        val n = mkConst("n", mkSeqSort(intSeq))

        return listOf(
            mkSeqIndexOfNoSimplify(x, y, e),
            mkSeqIndexOfNoSimplify(x, mkSeqValue(intSeq, emptyList()), mkIntNum(-1)),
            mkSeqIndexOfNoSimplify(mkSeqValue(intSeq, listOf(mkIntNum(1), mkIntNum(2))), x, mkIntNum(5)),
            mkSeqIndexOfNoSimplify(b, mkSeqUnitNoSimplify(mkBv(1.toByte())), mkIntNum(0)),
            mkSeqIndexOfNoSimplify(n, mkSeqUnitNoSimplify(x), e),
            mkSeqReplaceNoSimplify(x, y, mkSeqUnitNoSimplify(e)),
            mkSeqReplaceNoSimplify(x, mkSeqValue(intSeq, emptyList()), y),
            mkSeqReplaceNoSimplify(b, mkSeqUnitNoSimplify(mkBv(1.toByte())), mkSeqEmptyNoSimplify(bvSeq)),
            mkSeqReplaceNoSimplify(n, mkSeqUnitNoSimplify(x), mkSeqUnitNoSimplify(y)),
            mkSeqReplaceAllNoSimplify(x, y, mkSeqUnitNoSimplify(e)),
            mkSeqReplaceAllNoSimplify(x, mkSeqValue(intSeq, emptyList()), y),
            mkSeqReplaceAllNoSimplify(mkSeqValue(intSeq, listOf(mkIntNum(1), mkIntNum(1), mkIntNum(1))), x, y),
            mkSeqReplaceAllNoSimplify(b, mkSeqUnitNoSimplify(mkBv(1.toByte())), b),
        ).uncheckedCast()
    }

    /** The element at offset `n` exists although `n` is past the end of `z`. */
    private fun KContext.unsatisfiableExtractPastEnd(): List<KExpr<KBoolSort>> {
        val z = mkConst("z", mkSeqSort(intSort))
        val n = mkConst("n", intSort)
        return listOf(mkSeqExtract(z, n, mkIntNum(1)) eq mkSeqUnit(mkConst("i", intSort)), z.len lt n)
    }

    private fun KContext.demoFormula(x: KExpr<KSeqSort<KIntSort>>): KExpr<KBoolSort> =
        mkSeqLengthNoSimplify(mkSeqConcatNoSimplify(listOf(x, mkSeqUnitNoSimplify(mkIntNum(1))))) eq mkIntNum(3)

    companion object {
        private val CHECK_TIMEOUT = 10.seconds

        private const val Z3 = "Z3"
        private const val CVC5 = "cvc5"
        private const val Z3_RUNNER = "Z3 runner"
        private const val CVC5_RUNNER = "cvc5 runner"
        private const val PORTFOLIO = "portfolio"

        private val oracleManager = KSolverRunnerManager(workerPoolSize = 2, hardTimeout = 1.minutes)
        private val portfolioManager = KPortfolioSolverManager(
            listOf(KZ3Solver::class, KCvc5Solver::class),
            hardTimeout = 1.minutes
        )

        @JvmStatic
        fun solversWithOracles(): List<Arguments> = listOf(RoundTripSolver.Z3, RoundTripSolver.CVC5).flatMap { solver ->
            listOf(KZ3Solver::class, KCvc5Solver::class).map { oracle -> Arguments.of(solver, oracle) }
        }

        private const val GENERATED_EXPRESSIONS = 3000

        private val SEQ_EXPRESSION_KINDS: Set<KClass<*>> = setOf(
            KSeqEmptyExpr::class, KSeqUnitExpr::class, KSeqConcatExpr::class, KSeqLengthExpr::class,
            KSeqValue::class, KSeqExtractExpr::class, KSeqAtExpr::class, KSeqNthExpr::class,
            KSeqContainsExpr::class, KSeqPrefixOfExpr::class, KSeqSuffixOfExpr::class,
            KSeqIndexOfExpr::class, KSeqReplaceExpr::class, KSeqReplaceAllExpr::class,
        )

        /**
         * Sequence operations plus a small core and integer comparison fragment to combine them into formulas.
         *
         * Arithmetic addition is excluded: flattening of shared nested sums grows exponentially.
         * */
        private val SEQ_FORMULA_GENERATORS = setOf(
            "mkConst", "mkBool", "mkIntNum", "mkNot", "mkAnd", "mkOr", "mkImplies", "mkEq", "mkDistinct", "mkIte",
            "mkArithLt", "mkArithLe", "mkArithGe", "mkArithGt",
        )

        private const val GENERATED_SAMPLES = 40
        private val GENERATED_CHECK_TIMEOUT = 3.seconds

        @JvmStatic
        fun generatorSeeds(): List<Int> = listOf(1, 17, 42)

        @JvmStatic
        fun solversWithOraclesAndSeeds(): List<Arguments> = solversWithOracles().flatMap { solverAndOracle ->
            generatorSeeds().map { seed -> Arguments.of(*solverAndOracle.get(), seed) }
        }

        private fun generateSequenceExpressions(ctx: KContext, seed: Int): List<KExpr<*>> =
            RandomExpressionGenerator().generate(GENERATED_EXPRESSIONS, ctx, Random(seed)) {
                it.name.startsWith("mkSeq") || it.name in SEQ_FORMULA_GENERATORS
            }

        @JvmStatic
        fun generatedModelSolversAndSeeds(): List<Arguments> = listOf(KZ3Solver::class, KCvc5Solver::class).flatMap { solver ->
            generatorSeeds().map { seed -> Arguments.of(solver, seed) }
        }

        private fun KExpr<*>.foldableSeqConstants(): Set<KExpr<*>> =
            subExpressions().filterTo(mutableSetOf()) { it is KConst<*> && it.sort.isFoldableSeq() }

        private fun KSort.isFoldableSeq(): Boolean =
            this is KSeqSort<*> && elementSort !is KArraySortBase<*>

        private fun KExpr<*>.mentionsSeq(): Boolean = subExpressions().any { it.sort is KSeqSort<*> }

        private fun KExpr<*>.subExpressions(): Set<KExpr<*>> {
            val visited = mutableSetOf<KExpr<*>>()
            val stack = mutableListOf<KExpr<*>>(this)
            while (stack.isNotEmpty()) {
                val expr = stack.removeLast()
                if (visited.add(expr) && expr is KApp<*, *>) stack.addAll(expr.args)
            }
            return visited
        }

        private fun KContext.seqOf(vararg elements: Int): KSeqValue<KIntSort> =
            mkSeqValue(mkSeqSort(intSort), elements.map { mkIntNum(it) })

        @JvmStatic
        fun modelSolvers(): List<String> = listOf(Z3, CVC5, Z3_RUNNER, CVC5_RUNNER, PORTFOLIO)

        @JvmStatic
        fun smokeFormulaCases(): List<Arguments> {
            val formulas = KContext().smokeFormulas().keys
            return listOf(Z3, CVC5, Z3_RUNNER, CVC5_RUNNER).flatMap { solver ->
                formulas.map { formula -> Arguments.of(solver, formula) }
            }
        }

        /**
         * Small formulas in the style of the cvc5 sequence regressions.
         * */
        private fun KContext.smokeFormulas(): Map<String, Pair<KSolverStatus, List<KExpr<KBoolSort>>>> {
            val intSeq = mkSeqSort(intSort)
            val x = mkConst("x", intSeq)
            val y = mkConst("y", intSeq)
            val z = mkConst("z", intSeq)
            val e = mkConst("e", intSort)

            return mapOf(
                "commuting concatenation" to (KSolverStatus.SAT to listOf(
                    (x + y) eq (y + x),
                    x.len eq mkIntNum(2),
                    y.len eq mkIntNum(4),
                    x neq seqOf(0, 0),
                )),
                "prefix longer than sequence" to (KSolverStatus.UNSAT to listOf(
                    mkSeqPrefixOf(x, y),
                    x.len gt y.len,
                )),
                "contained element is found" to (KSolverStatus.UNSAT to listOf(
                    mkSeqContains(x, mkSeqUnit(e)),
                    mkSeqIndexOf(x, mkSeqUnit(e), mkIntNum(0)) eq mkIntNum(-1),
                )),
                "replace preimage" to (KSolverStatus.SAT to listOf(
                    mkSeqReplace(x, seqOf(1), seqOf(2)) eq seqOf(2, 2, 3),
                    x neq seqOf(2, 2, 3),
                    x.len eq mkIntNum(3),
                )),
                "extract is not longer than requested" to (KSolverStatus.UNSAT to listOf(
                    mkSeqExtract(x, e, mkIntNum(2)).len gt mkIntNum(2),
                )),
                "sequence is not its own proper suffix" to (KSolverStatus.UNSAT to listOf(
                    x eq (mkSeqUnit(e) + x),
                )),
                "bit-vector elements" to run {
                    val bvSeq = mkSeqSort(bv8Sort)
                    val b = mkConst("b", bvSeq)
                    KSolverStatus.SAT to listOf(
                        b.len eq mkIntNum(3),
                        mkSeqAt(b, mkIntNum(1)) eq mkSeqUnit(mkBv(5.toByte())),
                        mkSeqSuffixOf(mkSeqUnit(mkBv(7.toByte())), b),
                    )
                },
                "boolean elements" to run {
                    val s = mkConst("s", mkSeqSort(boolSort))
                    KSolverStatus.SAT to listOf(
                        s.len eq mkIntNum(2),
                        s[mkIntNum(0)] neq s[mkIntNum(1)],
                    )
                },
                "concatenation of three parts" to (KSolverStatus.SAT to listOf(
                    (x + y + z) eq seqOf(1, 2, 3, 4, 5),
                    x.len eq mkIntNum(1),
                    z.len eq mkIntNum(2),
                    mkSeqContains(y, seqOf(3)),
                )),
            )
        }

        @JvmStatic
        fun replaceAllModelSolvers(): List<String> = listOf(CVC5, CVC5_RUNNER, PORTFOLIO)

        @JvmStatic
        fun cvc5Solvers(): List<String> = listOf(CVC5, CVC5_RUNNER)

        @JvmStatic
        fun cvc5SolversWithoutStringLogics(): List<Arguments> = cvc5Solvers().flatMap { solver ->
            listOf("QF_LIA", "QF_FSLIA").map { logic -> Arguments.of(solver, logic) }
        }

        /**
         * A null logic keeps the default cvc5 configuration.
         * */
        @JvmStatic
        fun cvc5SolversWithStringLogics(): List<Arguments> = cvc5Solvers().flatMap { solver ->
            listOf(null, "ALL", "QF_SLIA", "QF_UFSLIA").map { logic -> Arguments.of(solver, logic) }
        }

        @JvmStatic
        fun z3StringFormulas(): List<String> = listOf(
            "(declare-const s String) (assert (= (str.len s) 2))",
            "(assert (= (str.len \"abc\") 3))",
            "(assert (= (str.len (str.++ \"a\" \"b\")) 2))",
            "(assert (str.< \"a\" \"b\"))",
            "(declare-const s (Seq Unicode)) (assert (= (seq.len s) 2))",
            "(declare-const a Unicode) (declare-const b Unicode) (assert (= a b))",
            "(declare-const c Unicode) (assert (= c (_ Char 65)))",
            "(declare-fun f (Unicode) Int) (declare-const c Unicode) (assert (= (f c) 0))",
            "(declare-const r RegLan) (declare-const q RegLan) (assert (= r q))",
            "(declare-const s String) (assert (str.in_re s (re.* (str.to_re \"a\"))))",
        )

        private fun createCvc5Solver(name: String, ctx: KContext, logic: String?): KSolver<KCvc5SolverConfiguration> {
            val solver = when (name) {
                CVC5 -> KCvc5Solver(ctx)
                CVC5_RUNNER -> oracleManager.createSolver(ctx, KCvc5Solver::class)
                else -> error("Unknown cvc5 solver $name")
            }
            logic?.let { solver.configure { setCvc5Logic(it) } }
            return solver
        }

        private fun createModelSolver(name: String, ctx: KContext): KSolver<*> = when (name) {
            Z3 -> KZ3Solver(ctx)
            CVC5 -> KCvc5Solver(ctx)
            Z3_RUNNER -> oracleManager.createSolver(ctx, KZ3Solver::class)
            CVC5_RUNNER -> oracleManager.createSolver(ctx, KCvc5Solver::class)
            PORTFOLIO -> portfolioManager.createPortfolioSolver(ctx)
            else -> error("Unknown solver $name")
        }

        @AfterAll
        @JvmStatic
        fun cleanup() {
            oracleManager.close()
            portfolioManager.close()
        }
    }
}
