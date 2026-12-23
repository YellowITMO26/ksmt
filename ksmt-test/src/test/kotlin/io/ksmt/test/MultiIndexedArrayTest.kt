package io.ksmt.test

import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import io.ksmt.KContext
import io.ksmt.KContext.SimplificationMode.NO_SIMPLIFY
import io.ksmt.expr.KExpr
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration
import io.ksmt.solver.bitwuzla.KBitwuzlaSolver
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.runner.KSolverRunnerManager
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.KArray2Sort
import io.ksmt.sort.KArray3Sort
import io.ksmt.sort.KArraySort
import io.ksmt.sort.KArraySortBase
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KBv8Sort
import io.ksmt.sort.KBvSort
import io.ksmt.sort.KSort
import io.ksmt.test.crosssolver.EquivalenceEncoding
import io.ksmt.test.crosssolver.OracleEquivalenceChecker
import io.ksmt.test.crosssolver.RoundTripSolver
import io.ksmt.utils.uncheckedCast
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@EnabledIfEnvironmentVariable(
    named = "runMultiIndexedArrayTest",
    matches = "true",
    disabledReason = "Disable due to a very long runtime (about 6 hours) which is not applicable for usual CI runs"
)
class MultiIndexedArrayTest {

    @Test
    fun testMultiIndexedArraysZ3WithZ3Oracle() =
        runMultiIndexedArraySamples(RoundTripSolver.Z3, KZ3Solver::class)

    @Test
    fun testMultiIndexedArraysBitwuzlaWithZ3Oracle() =
        runMultiIndexedArraySamples(RoundTripSolver.BITWUZLA, KZ3Solver::class)

    @Test
    fun testMultiIndexedArraysZ3WithBitwuzlaOracle() =
        runMultiIndexedArraySamples(RoundTripSolver.Z3, KBitwuzlaSolver::class)

    @Test
    fun testMultiIndexedArraysBitwuzlaWithBitwuzlaOracle() =
        runMultiIndexedArraySamples(RoundTripSolver.BITWUZLA, KBitwuzlaSolver::class)

    @Test
    fun testMultiIndexedArraysYicesWithZ3Oracle() =
        runMultiIndexedArraySamples(RoundTripSolver.YICES, KZ3Solver::class)

    @Test
    fun testMultiIndexedArraysZ3WithYicesOracle() =
        runMultiIndexedArraySamples(RoundTripSolver.Z3, KYicesSolver::class)

    @Test
    fun testMultiIndexedArraysYicesWithYicesOracle() =
        runMultiIndexedArraySamples(RoundTripSolver.YICES, KYicesSolver::class)

    @Test
    fun testMultiIndexedArraysZ3WithCvc5Oracle() =
        runMultiIndexedArraySamples(RoundTripSolver.Z3, KCvc5Solver::class) {
            // Enable HO to test array lambda equalities
            setCvc5Logic("HO_QF_ALL")
        }

    @Test
    fun testMultiIndexedArraysCvc5WithZ3Oracle() =
        runMultiIndexedArraySamples(RoundTripSolver.CVC5, KZ3Solver::class)

    private fun <C : KSolverConfiguration> runMultiIndexedArraySamples(
        solver: RoundTripSolver,
        oracleSolver: KClass<out KSolver<C>>,
        configureOracle: C.() -> Unit = {}
    ): Unit = with(KContext(simplificationMode = NO_SIMPLIFY)) {
        oracleManager.createSolver(this, oracleSolver).use { oracle ->
            oracle.configure(configureOracle)

            solver.open(this).use { roundTrip ->
                val checker = OracleEquivalenceChecker(this, oracle, CHECK_TIMEOUT, ArrayPointwiseEncoding)

                val sorts = listOf(
                    mkArraySort(bv8Sort, bv8Sort),
                    mkArraySort(bv32Sort, bv16Sort, bv8Sort),
                    mkArraySort(bv32Sort, bv16Sort, bv8Sort, bv8Sort),
                    mkArrayNSort(listOf(bv32Sort, bv16Sort, bv8Sort, bv32Sort, bv8Sort), bv8Sort)
                )

                for (sort in sorts) {
                    checker.runSamples(mkArrayExpressions(sort)) { roundTrip.roundTrip(it) }
                }

                checker.stats.assertNoFailures()
            }
        }
    }

    /**
     * Compare arrays pointwise (on a fresh index) since array equality
     * is too hard for some oracles (e.g. lambdas).
     * */
    private object ArrayPointwiseEncoding : EquivalenceEncoding {
        // (exists (i) (= (select expected i) (select actual i))
        override fun <T : KSort> KContext.mayBeEqual(expected: KExpr<T>, actual: KExpr<T>): KExpr<KBoolSort> =
            compareAtFreshIndex(expected, actual) { l, r -> l eq r }

        // (exists (i) (/= (select expected i) (select actual i))
        override fun <T : KSort> KContext.differ(expected: KExpr<T>, actual: KExpr<T>): KExpr<KBoolSort> =
            compareAtFreshIndex(expected, actual) { l, r -> l neq r }

        private inline fun <T : KSort> KContext.compareAtFreshIndex(
            expected: KExpr<T>,
            actual: KExpr<T>,
            compare: (KExpr<KSort>, KExpr<KSort>) -> KExpr<KBoolSort>
        ): KExpr<KBoolSort> {
            val sort = expected.sort
            if (sort !is KArraySortBase<*>) return compare(expected.uncheckedCast(), actual.uncheckedCast())

            val indices = sort.domainSorts.mapIndexed { i, srt -> mkFreshConst("i_${i}", srt) }
            val expectedValue = mkSelect(expected.asBv8Array()) { indices }
            val actualValue = mkSelect(actual.asBv8Array()) { indices }
            return compare(expectedValue.uncheckedCast(), actualValue.uncheckedCast())
        }

        private fun KExpr<*>.asBv8Array(): KExpr<KArraySortBase<KBv8Sort>> = uncheckedCast()
    }

    private fun <A : KArraySortBase<KBv8Sort>> KContext.mkArrayExpressions(sort: A): List<KExpr<KSort>> {
        var arrayExpressions = listOfNotNull(
            mkConst(sort),
//            mkAsArray(sort), // disable as-array because it is too hard to check equality
            mkArrayConst(sort) { mkConst("cv", bv8Sort) },
            mkLambda(sort) { mkConst("lv", bv8Sort) }
        )

        arrayExpressions = arrayExpressions + arrayExpressions.map {
            mkStore(it) { mkConst("v", bv8Sort) }
        }

        arrayExpressions = arrayExpressions + arrayExpressions.flatMap { first ->
            arrayExpressions.map { second ->
                mkIte(mkConst("cond", boolSort), first, second)
            }
        }

        val arrayEq = arrayExpressions.crossProduct { first, second -> first eq second }

        var arraySelects = arrayExpressions.map { mkSelect(it) }

        val arrayValues = arraySelects + listOf(mkConst("x", bv8Sort))

        arrayExpressions = arrayExpressions + arrayExpressions.map { array ->
            mkLambda(sort) { indices -> mkSelect(array) { indices.uncheckedCast() } }
        }

        arrayExpressions = arrayExpressions + arrayValues.flatMap { value ->
            listOf(
                mkArrayConst(sort) { value },
                mkLambda(sort) { value },
            )
        }

        arrayExpressions = arrayExpressions + arrayExpressions.flatMap { array ->
            arrayValues.map { value ->
                mkStore(array) { value }
            }
        }

        arraySelects = arraySelects + arrayExpressions.map { mkSelect(it) }

        return listOf(
            arrayExpressions,
            arraySelects,
            arrayEq
        ).flatten().uncheckedCast()
    }

    private inline fun <T, R> List<T>.crossProduct(transform: (T, T) -> R): List<R> {
        val result = mutableListOf<R>()
        for (i in indices) {
            for (j in i until size) {
                result += transform(get(i), get(j))
            }
        }
        return result
    }

    private fun <A : KArraySortBase<KBv8Sort>> KContext.mkConst(sort: A): KExpr<A> =
        mkFreshConst("c", sort)

    private fun <A : KArraySortBase<KBv8Sort>> KContext.mkArrayConst(
        sort: A,
        value: () -> KExpr<KBv8Sort>
    ): KExpr<A> = mkArrayConst(sort, value())

    private fun <A : KArraySortBase<KBv8Sort>> KContext.mkAsArray(sort: A): KExpr<A> {
        val function = mkFreshFuncDecl("f", sort.range, sort.domainSorts)
        return mkFunctionAsArray(sort, function)
    }

    private fun <A : KArraySortBase<KBv8Sort>> KContext.mkLambda(
        sort: A,
        mkBody: (List<KExpr<KBvSort>>) -> KExpr<KBv8Sort>
    ): KExpr<A> {
        val indices = sort.domainSorts.map { mkFreshConst("i", it) }
        val body = mkBody(indices.uncheckedCast())
        return when (indices.size) {
            KArraySort.DOMAIN_SIZE -> mkArrayLambda(indices.single().decl, body)
            KArray2Sort.DOMAIN_SIZE -> mkArrayLambda(indices.first().decl, indices.last().decl, body)
            KArray3Sort.DOMAIN_SIZE -> {
                val (i0, i1, i2) = indices
                mkArrayLambda(i0.decl, i1.decl, i2.decl, body)
            }

            else -> mkArrayNLambda(indices.map { it.decl }, body)
        }.uncheckedCast()
    }

    private fun <A : KArraySortBase<KBv8Sort>> KContext.mkStore(
        array: KExpr<A>,
        mkValue: () -> KExpr<KBv8Sort>
    ): KExpr<A> {
        val indices = array.sort.domainSorts.map { mkFreshConst("i", it) }
        val value = mkValue()
        return when (indices.size) {
            KArraySort.DOMAIN_SIZE -> mkArrayStore(array.uncheckedCast(), indices.single(), value)
            KArray2Sort.DOMAIN_SIZE -> mkArrayStore(array.uncheckedCast(), indices.first(), indices.last(), value)
            KArray3Sort.DOMAIN_SIZE -> {
                val (i0, i1, i2) = indices
                mkArrayStore(array.uncheckedCast(), i0, i1, i2, value)
            }

            else -> mkArrayNStore(array.uncheckedCast(), indices, value)
        }.uncheckedCast()
    }

    companion object {
        private val CHECK_TIMEOUT = 10.seconds

        private val oracleManager = KSolverRunnerManager(
            workerPoolSize = 2,
            hardTimeout = 1.minutes
        )

        @AfterAll
        @JvmStatic
        fun cleanup() {
            oracleManager.close()
        }
    }
}

private fun <A : KArraySortBase<KBv8Sort>> KContext.mkSelect(
    array: KExpr<A>,
    mkIndices: KContext.(A) -> List<KExpr<KSort>> = { sort ->
        sort.domainSorts.map { mkFreshConst("i", it) }
    }
): KExpr<KBv8Sort> {
    val indices = mkIndices(array.sort)
    return when (indices.size) {
        KArraySort.DOMAIN_SIZE -> mkArraySelect(array.uncheckedCast(), indices.single())
        KArray2Sort.DOMAIN_SIZE -> mkArraySelect(array.uncheckedCast(), indices.first(), indices.last())
        KArray3Sort.DOMAIN_SIZE -> {
            val (i0, i1, i2) = indices
            mkArraySelect(array.uncheckedCast(), i0, i1, i2)
        }

        else -> mkArrayNSelect(array.uncheckedCast(), indices)
    }
}
