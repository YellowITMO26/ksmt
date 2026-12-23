import io.ksmt.KContext
import io.ksmt.expr.KExpr
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.KBoolSort
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.seconds

/**
 * Every scenario of [Scenarios.kt] runs on Z3 and on cvc5.
 * Scenarios check their own results, so a clean exit means that both solvers agree with the expected answers.
 * */
private val solvers: List<Pair<String, (KContext) -> KSolver<*>>> = listOf(
    "Z3" to { ctx -> KZ3Solver(ctx) },
    // cvc5 uses its default logic, ALL, which includes sequences. Scenario 1 shows how to pick a narrower one.
    "cvc5" to { ctx -> KCvc5Solver(ctx) },
)

private val scenarios: List<Pair<String, KContext.(KSolver<*>) -> Unit>> = listOf(
    "1. Basics (cvc5 sequences example)" to KContext::basics,
    "2. Sequence values and the simplifier" to KContext::valuesAndSimplifier,
    "3. Point update by splicing (Z3 guide)" to KContext::pointUpdate,
    "4. Extract vs nth (cvc5 docs)" to KContext::extractVsNth,
    "5. Prefix + suffix + length make the whole (Programming Z3)" to KContext::prefixSuffixSplit,
    "6. Shift equations (Programming Z3)" to KContext::shiftEquations,
    "7. Byte stuffing: search and replace over bytes" to KContext::byteStuffing,
    "8. Element sorts" to KContext::elementSorts,
    "9. Models and underspecified nth" to KContext::modelsAndUnderspecification,
)

fun main() {
    val ctx = KContext()
    var failures = 0
    for ((title, scenario) in scenarios) {
        println("== $title ==")
        for ((solverName, mkSolver) in solvers) {
            println("[$solverName]")
            try {
                mkSolver(ctx).use { solver -> ctx.scenario(solver) }
            } catch (e: Exception) {
                failures++
                println("  FAILED: $e")
            }
        }
        println()
    }
    if (failures > 0) {
        println("$failures scenario run(s) failed")
        exitProcess(1)
    }
    println("All scenarios passed on Z3 and cvc5")
}

val timeout = 10.seconds

/** Checks the assertions and fails unless the solver answers [expected]. */
fun KSolver<*>.checkExpecting(expected: KSolverStatus) {
    val status = check(timeout)
    if (status != expected) error("expected $expected, but the solver answered $status (${reasonOfUnknown()})")
}

/** Fails unless every one of [assertions] evaluates to `true` in the current model. */
fun KContext.checkModel(solver: KSolver<*>, assertions: List<KExpr<KBoolSort>>) {
    val model = solver.model()
    for (assertion in assertions) {
        val value = model.eval(assertion, isComplete = true)
        if (value != trueExpr) error("model doesn't satisfy $assertion, it evaluates to $value")
    }
}

/** Asserts every one of [assertions], expects SAT and checks the model against them. */
fun KContext.solveAndCheck(solver: KSolver<*>, assertions: List<KExpr<KBoolSort>>) {
    solver.assert(assertions)
    solver.checkExpecting(KSolverStatus.SAT)
    checkModel(solver, assertions)
}

/** Proves that [property] holds: its negation must be UNSAT on top of the current assertions. */
fun KContext.prove(solver: KSolver<*>, name: String, property: KExpr<KBoolSort>) {
    solver.push()
    solver.assert(mkNot(property))
    solver.checkExpecting(KSolverStatus.UNSAT)
    solver.pop()
    println("  proved: $name")
}
