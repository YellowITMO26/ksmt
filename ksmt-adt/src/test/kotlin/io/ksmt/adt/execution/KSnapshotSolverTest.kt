package io.ksmt.adt.execution

import io.ksmt.KContext
import io.ksmt.adt.contract.KAdtEncodingLimit
import io.ksmt.adt.contract.KAdtUnknownReason
import io.ksmt.adt.encoding.KAdtEncodingResult
import io.ksmt.adt.encoding.KAdtEncodingStrategy
import io.ksmt.adt.encoding.KBinaryEnumStrategy
import io.ksmt.adt.solver.KSnapshotSolver
import io.ksmt.solver.KAdtSolverOptions
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.z3.KZ3Solver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class KSnapshotSolverTest {
    @Test
    fun encodingLimitFallsThroughToNextStrategy() {
        KContext().use { ctx ->
            val sort = ctx.mkAdtDefinition("Color") {
                addConstructor("red")
                addConstructor("blue")
            }.selfSort
            val x = ctx.mkConst("x", sort)
            val red = ctx.mkAdtConstructorApp(sort.constructors.first(), emptyList())
            val limited = KAdtEncodingStrategy { _, _ -> throw KAdtEncodingLimit() }
            val notApplicable = KAdtEncodingStrategy { _, _ -> KAdtEncodingResult.NotApplicable }

            val fallback = listOf(limited, notApplicable, KBinaryEnumStrategy())
            KSnapshotSolver(KZ3Solver(ctx), ctx, KAdtSolverOptions.Default, fallback).use { solver ->
                solver.assert(ctx.mkEq(x, red))
                assertEquals(KSolverStatus.SAT, solver.check())
                assertEquals(red, solver.model().eval(x))
                solver.assert(ctx.mkNot(ctx.mkEq(x, red)))
                assertEquals(KSolverStatus.UNSAT, solver.check())
            }
            val exhausted = listOf(limited, notApplicable)
            KSnapshotSolver(KZ3Solver(ctx), ctx, KAdtSolverOptions.Default, exhausted).use { solver ->
                solver.assert(ctx.mkEq(x, red))
                assertEquals(KSolverStatus.UNKNOWN, solver.check())
                assertEquals(KAdtUnknownReason.ENCODING_BUDGET, solver.reasonOfUnknown())
            }
        }
    }

    @Test
    fun interruptDuringEncodingAndRetry() {
        KContext().use { ctx ->
            val sort = ctx.mkAdtDefinition("Color") {
                addConstructor("red")
                addConstructor("blue")
            }.selfSort
            val x = ctx.mkConst("x", sort)
            val red = ctx.mkAdtConstructorApp(sort.constructors.first(), emptyList())
            var cancel: (() -> Unit)? = null
            val strategy = KAdtEncodingStrategy { problem, _ ->
                cancel?.invoke()
                KBinaryEnumStrategy().encode(problem) { false }
            }
            val solver = KSnapshotSolver(KZ3Solver(ctx), ctx, KAdtSolverOptions.Default, listOf(strategy))
            solver.use {
                solver.assert(ctx.mkEq(x, red))
                cancel = solver::interrupt
                assertEquals(KSolverStatus.UNKNOWN, solver.check())
                assertEquals("adt:interrupted", solver.reasonOfUnknown())
                cancel = null
                assertEquals(KSolverStatus.SAT, solver.check())
                assertEquals(red, solver.model().eval(x))
                solver.push()
                assertFailsWith<IllegalStateException> { solver.model() }
                solver.pop()
            }
            assertFailsWith<IllegalStateException> { solver.check() }
        }
    }
}
