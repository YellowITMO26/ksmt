package io.ksmt.test.adt

import io.ksmt.KContext
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.bitwuzla.KBitwuzlaSolver
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.runner.KSolverRunnerManager
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.mkConst
import kotlin.random.Random
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

abstract class AdtFuzzTest : AdtConformanceTest() {
    @Test
    fun testDifferentialFuzzAgainstNativeOracles() {
        context().use { ctx ->
            val sort = ctx.mkAdtDefinition("FuzzEnum") {
                addConstructor("red")
                addConstructor("green")
                addConstructor("blue")
            }.selfSort

            val color = sort.mkConst("color")
            val red = ctx.mkAdtConstructorApp(sort.constructors[0], emptyList())
            val green = ctx.mkAdtConstructorApp(sort.constructors[1], emptyList())
            val blue = ctx.mkAdtConstructorApp(sort.constructors[2], emptyList())

            val random = Random(42)
            val formulas = (0 until FUZZ_CASES).map { index ->
                when (random.nextInt(4)) {
                    0 -> ctx.mkEq(color, red)
                    1 -> ctx.mkNot(ctx.mkEq(color, green))
                    2 -> ctx.mkAnd(
                        ctx.mkNot(ctx.mkEq(color, red)),
                        ctx.mkNot(ctx.mkEq(color, green)),
                        ctx.mkNot(ctx.mkEq(color, blue))
                    )
                    else -> ctx.mkEq(color, if (index % 2 == 0) blue else green)
                }
            }

            KSolverRunnerManager(workerPoolSize = 3).use { manager ->
                @Suppress("UNCHECKED_CAST")
                val subject = manager.createSolver(
                    ctx,
                    solverClass as KClass<out KSolver<KSolverConfiguration>>
                )
                val z3Oracle = manager.createSolver(ctx, KZ3Solver::class)
                val cvc5Oracle = manager.createSolver(ctx, KCvc5Solver::class)

                subject.use { solver ->
                    z3Oracle.use { z3 ->
                        cvc5Oracle.use { cvc5 ->
                            formulas.forEach { formula ->
                                listOf(solver, z3, cvc5).forEach { s ->
                                    s.push()
                                    s.assert(formula)
                                }

                                val subjectStatus = solver.check(10.seconds)
                                val z3Status = z3.check(10.seconds)
                                val cvc5Status = cvc5.check(10.seconds)

                                assertEquals(z3Status, subjectStatus)
                                assertEquals(cvc5Status, subjectStatus)

                                listOf(solver, z3, cvc5).forEach { it.pop() }
                            }
                        }
                    }
                }
            }
        }
    }

    private companion object {
        const val FUZZ_CASES = 20
    }
}

class Z3AdtFuzzTest : AdtFuzzTest() {
    override val solverClass: KClass<out KSolver<*>> = KZ3Solver::class
}

class Cvc5AdtFuzzTest : AdtFuzzTest() {
    override val solverClass: KClass<out KSolver<*>> = KCvc5Solver::class
}

class Yices2AdtFuzzTest : AdtFuzzTest() {
    override val solverClass: KClass<out KSolver<*>> = KYicesSolver::class
}

class BitwuzlaAdtFuzzTest : AdtFuzzTest() {
    override val solverClass: KClass<out KSolver<*>> = KBitwuzlaSolver::class
}
