package io.ksmt.adt.solver

import io.ksmt.KContext
import io.ksmt.adt.cegar.mkEnumDefinition
import io.ksmt.adt.cegar.mkPairDefinition
import io.ksmt.adt.contract.KAdtUnknownReason
import io.ksmt.decl.KAdtSelectorDecl
import io.ksmt.expr.KExpr
import io.ksmt.solver.KAdtSolverOptions
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KBvSort
import io.ksmt.utils.uncheckedCast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class KAdtRefinementAdapterTest {
    @Test
    fun validatedModelIsReturnedAndCheckCanRepeat() = withContext { ctx ->
        val enumSort = ctx.mkEnumDefinition("RepeatColor").selfSort
        val color = ctx.mkConst("color", enumSort)
        val red = ctx.mkAdtConstructorApp(enumSort.constructors.first(), emptyList())
        KZ3Solver(ctx).use { base ->
            adapter(ctx, base).use { solver ->
                solver.assert(ctx.mkEq(color, red))
                assertEquals(KSolverStatus.SAT, solver.check())
                assertEquals(red, solver.model().detach().eval(color, true))
                assertEquals(KSolverStatus.SAT, solver.check())
            }
        }
    }

    @Test
    fun satPushUnsatPopSat() = withContext { ctx ->
        val enumSort = ctx.mkEnumDefinition("ScopeColor").selfSort
        val color = ctx.mkConst("color", enumSort)
        val red = ctx.mkAdtConstructorApp(enumSort.constructors.first(), emptyList())
        KZ3Solver(ctx).use { base ->
            adapter(ctx, base).use { solver ->
                solver.assert(ctx.mkEq(color, red))
                assertEquals(KSolverStatus.SAT, solver.check())
                solver.push()
                solver.assert(ctx.mkNot(ctx.mkEq(color, red)))
                assertEquals(KSolverStatus.UNSAT, solver.check())
                solver.pop()
                assertEquals(KSolverStatus.SAT, solver.check())
            }
        }
    }

    @Test
    fun timeoutBeforeSat() = withContext { ctx ->
        KZ3Solver(ctx).use { base ->
            adapter(ctx, base).use { solver ->
                val enumSort = ctx.mkEnumDefinition("TimeoutColor").selfSort
                val color = ctx.mkConst("color", enumSort)
                solver.assert(ctx.mkEq(color, color))
                assertEquals(KSolverStatus.UNKNOWN, solver.check(Duration.ZERO))
                assertEquals(KAdtUnknownReason.TIMEOUT, solver.reasonOfUnknown())
            }
        }
    }

    @Test
    fun valueBudgetProducesUnknown() = withContext { ctx ->
        val enumSort = ctx.mkEnumDefinition("BudgetColor").selfSort
        val color = ctx.mkConst("color", enumSort)
        val options = KAdtSolverOptions(maxAdtValues = 0u, totalBudget = 1.seconds)
        KZ3Solver(ctx).use { base ->
            adapter(ctx, base, options).use { solver ->
                solver.assert(ctx.mkEq(color, color))
                assertEquals(KSolverStatus.UNKNOWN, solver.check())
                assertEquals(KAdtUnknownReason.REFINEMENT_BUDGET, solver.reasonOfUnknown())
            }
        }
    }

    @Test
    fun assumptionsContainOnlyUserExpressions() = withContext { ctx ->
        val enumSort = ctx.mkEnumDefinition("AssumptionColor").selfSort
        val color = ctx.mkConst("color", enumSort)
        // The enum fixture may have more than two constructors: exclude all of them.
        val exclusions = enumSort.constructors.map { constructor ->
            val value = ctx.mkAdtConstructorApp(constructor, emptyList())
            ctx.mkNot(ctx.mkEq(color, value))
        }
        val assumptions = exclusions + ctx.mkFreshConst("a", ctx.boolSort)
        KZ3Solver(ctx).use { base ->
            adapter(ctx, base).use { solver ->
                solver.assert(ctx.mkEq(color, color))
                assertEquals(KSolverStatus.UNSAT, solver.checkWithAssumptions(assumptions))
                val core = solver.unsatCore()
                assertTrue(core.isNotEmpty())
                assertTrue(core.all { it in assumptions })
            }
        }
    }

    @Test
    fun nativeUnsatCoreContainsOnlyOriginalAssertions() = withContext { ctx ->
        val pairSort = ctx.mkPairDefinition("CorePair").selfSort
        val pair = ctx.mkConst("p", pairSort)
        val constructor = pairSort.constructors.single()
        val one = ctx.mkBv(1, 8u)
        val fstSelector: KAdtSelectorDecl<KBvSort> = constructor.selectors[0].uncheckedCast()
        val sndSelector: KAdtSelectorDecl<KBoolSort> = constructor.selectors[1].uncheckedCast()
        val constructed = ctx.mkAdtConstructorApp(constructor, listOf(one, ctx.trueExpr))
        val formulas = listOf(
            ctx.mkAdtTesterApp(constructor.tester, pair),
            ctx.mkEq(ctx.mkAdtSelectorApp(fstSelector, pair), one),
            ctx.mkEq(ctx.mkAdtSelectorApp(sndSelector, pair), ctx.trueExpr),
            ctx.mkNot(ctx.mkEq(pair, constructed))
        )

        KZ3Solver(ctx).use { base ->
            adapter(ctx, base).use { solver ->
                formulas.forEach { solver.assertAndTrack(it) }
                assertEquals(KSolverStatus.UNSAT, solver.check())
                val core = solver.unsatCore()
                assertTrue(core.isNotEmpty())
                assertTrue(core.all { it in formulas })

                KZ3Solver(ctx).use { native ->
                    native.assert(core)
                    assertEquals(KSolverStatus.UNSAT, native.check())
                }
            }
        }
    }

    @Test
    fun enumAssumptionReceivesEagerLemmas() = withContext { ctx ->
        val enumSort = ctx.mkEnumDefinition("AssumptionEnum").selfSort
        val color = ctx.mkConst("color", enumSort)
        val assumption = ctx.mkAnd(
            enumSort.constructors.map { constructor ->
                val value = ctx.mkAdtConstructorApp(constructor, emptyList())
                ctx.mkNot(ctx.mkEq(color, value))
            }
        )

        KZ3Solver(ctx).use { base ->
            adapter(ctx, base).use { solver ->
                assertEquals(KSolverStatus.UNSAT, solver.checkWithAssumptions(listOf(assumption)))
                assertEquals(listOf(assumption), solver.unsatCore())
            }
        }
    }

    @Test
    fun closedSolverRejectsNewChecks() = withContext { ctx ->
        KZ3Solver(ctx).use { base ->
            val solver = adapter(ctx, base)
            solver.close()
            assertFailsWith<IllegalStateException> { solver.check() }
        }
    }

    private fun <C : io.ksmt.solver.KSolverConfiguration> adapter(
        ctx: KContext,
        base: io.ksmt.solver.KSolver<C>,
        options: KAdtSolverOptions = KAdtSolverOptions.Default
    ) = KAdtRefinementAdapter(
        base, ctx, options
    )

    private fun withContext(body: (KContext) -> Unit) {
        KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY).use(body)
    }
}
