package io.ksmt.adt.execution

import io.ksmt.KContext
import io.ksmt.adt.encoding.KBinaryEnumStrategy
import io.ksmt.adt.encoding.KStructuralAdtStrategy
import io.ksmt.adt.ir.KFiniteAdtProblem
import io.ksmt.solver.z3.KZ3Solver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

internal class KAdtExecutorTest {
    @Test
    fun interchangeableRepresentations() {
        KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY).use { ctx ->
            val sort = ctx.mkAdtDefinition("Color") {
                addConstructor("red")
                addConstructor("green")
                addConstructor("blue")
            }.selfSort
            val x = ctx.mkConst("x", sort)
            val colors = sort.constructors.map { ctx.mkAdtConstructorApp(it, emptyList()) }
            val exclude = colors.map { ctx.mkNot(ctx.mkEq(x, it)) }
            val sat = checkNotNull(KFiniteAdtProblem.normalize(ctx, exclude.take(2)))
            val unsat = checkNotNull(KFiniteAdtProblem.normalize(
                ctx, exclude.take(1), listOf(exclude[1]), listOf(exclude[2])
            ))
            val executor = KAdtTestExecutor { KZ3Solver(ctx) }
            val binary = KBinaryEnumStrategy()
            for (strategy in listOf(binary, KStructuralAdtStrategy(), binary)) {
                val model = assertIs<KAdtOutcome.Sat>(executor.execute(sat, strategy, 5.seconds)).model
                model.use { assertEquals(colors.last(), it.eval(x)) }
                val core = assertIs<KAdtOutcome.Unsat>(executor.execute(unsat, strategy, 5.seconds)).core
                assertEquals(unsat.roots.drop(1).toSet(), core.toSet())
            }
        }
    }
}
