import io.ksmt.KContext
import io.ksmt.expr.KExpr
import io.ksmt.expr.KSeqNthExpr
import io.ksmt.expr.KSeqValue
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KIntSort
import io.ksmt.sort.KSort
import io.ksmt.utils.getValue

/**
 * 1. Basics, translated from cvc5's `examples/api/{cpp,java,python,smtlib}/sequences`.
 *
 * ```
 * (assert (> (seq.len (seq.++ x y (as seq.empty (Seq Int)))) 1))
 * (assert (= x (seq.unit 1)))
 * ```
 * */
fun KContext.basics(solver: KSolver<*>) {
    // cvc5 decides sequences inside its strings theory, so a logic you pick yourself must include strings
    if (solver is KCvc5Solver) solver.configure { setCvc5Logic("QF_SLIA") }

    val intSeq = mkSeqSort(intSort) // (Seq Int)
    val x by intSeq
    val y by intSeq

    val concat = mkSeqConcat(x, y, mkSeqEmpty(intSeq)) // n-ary seq.++; the simplifier drops the empty operand
    val lengthIsGreaterThanOne = mkSeqLength(concat) gt 1.expr
    val xIsUnitOne = x eq mkSeqUnit(1.expr)

    // Like the cvc5 example, check the two formulas as assumptions
    val status = solver.checkWithAssumptions(listOf(lengthIsGreaterThanOne, xIsUnitOne), timeout)
    if (status != KSolverStatus.SAT) error("expected SAT, but the solver answered $status")
    checkModel(solver, listOf(lengthIsGreaterThanOne, xIsUnitOne))

    val model = solver.model()
    val xValue = model.eval(x, isComplete = true) as KSeqValue<*>
    val yValue = model.eval(y, isComplete = true) as KSeqValue<*>
    println("  x = ${xValue.elements}, y = ${yValue.elements}, len(x + y) = ${model.eval((x + y).len)}")
}

/**
 * 2. Sequence values and the simplifier.
 *
 * In simplify mode every operation over sequence values is computed when the term is built. The `...NoSimplify`
 * factories build exactly the term you wrote. Each solver then proves that the folded value is right, so every
 * sequence operation goes through both solver bridges.
 * */
fun KContext.valuesAndSimplifier(solver: KSolver<*>) {
    val intSeq = mkSeqSort(intSort)
    fun seq(vararg elements: Int): KSeqValue<KIntSort> = mkSeqValue(intSeq, elements.map { it.expr })
    val s = seq(1, 2, 3, 2, 3)
    val empty = mkSeqEmpty(intSeq)
    val twoThree = seq(2, 3)
    val nine = seq(9)

    val facts = mutableListOf<KExpr<KBoolSort>>()
    fun <T : KSort> fold(raw: KExpr<T>, simplified: KExpr<T>) {
        println("  $raw  ~>  $simplified")
        // Keep the equality unsimplified too, otherwise the simplifier would decide it before any solver sees it
        facts += mkEqNoSimplify(raw, simplified)
    }

    fold(mkSeqUnitNoSimplify(7.expr), mkSeqUnit(7.expr))
    fold(mkSeqConcatNoSimplify(listOf(s, empty, nine)), s + empty + nine)
    fold(mkSeqLengthNoSimplify(s), s.len)
    fold(mkSeqExtractNoSimplify(s, 1.expr, 2.expr), mkSeqExtract(s, 1.expr, 2.expr))
    fold(mkSeqExtractNoSimplify(s, 3.expr, 100.expr), mkSeqExtract(s, 3.expr, 100.expr)) // clamped to the end
    fold(mkSeqExtractNoSimplify(s, (-1).expr, 2.expr), mkSeqExtract(s, (-1).expr, 2.expr)) // negative offset: empty
    fold(mkSeqAtNoSimplify(s, 2.expr), mkSeqAt(s, 2.expr))
    fold(mkSeqAtNoSimplify(s, 10.expr), mkSeqAt(s, 10.expr)) // out of bounds: empty
    fold(mkSeqNthNoSimplify(s, 0.expr), s[0.expr])
    fold(mkSeqContainsNoSimplify(s, seq(3, 2)), mkSeqContains(s, seq(3, 2)))
    fold(mkSeqContainsNoSimplify(s, seq(3, 1)), mkSeqContains(s, seq(3, 1)))
    fold(mkSeqContainsNoSimplify(s, empty), mkSeqContains(s, empty)) // every sequence contains the empty one
    fold(mkSeqPrefixOfNoSimplify(seq(1, 2), s), mkSeqPrefixOf(seq(1, 2), s))
    fold(mkSeqSuffixOfNoSimplify(seq(1, 2), s), mkSeqSuffixOf(seq(1, 2), s))
    fold(mkSeqIndexOfNoSimplify(s, twoThree, 0.expr), mkSeqIndexOf(s, twoThree, 0.expr))
    fold(mkSeqIndexOfNoSimplify(s, twoThree, 2.expr), mkSeqIndexOf(s, twoThree, 2.expr)) // search from offset 2
    fold(mkSeqIndexOfNoSimplify(s, nine, 0.expr), mkSeqIndexOf(s, nine, 0.expr)) // not found: -1
    fold(mkSeqReplaceNoSimplify(s, twoThree, nine), mkSeqReplace(s, twoThree, nine)) // first occurrence only
    fold(mkSeqReplaceNoSimplify(s, empty, nine), mkSeqReplace(s, empty, nine)) // empty pattern: prepend
    fold(mkSeqReplaceAllNoSimplify(s, twoThree, nine), mkSeqReplaceAll(s, twoThree, nine))

    for (fact in facts) {
        solver.push()
        solver.assert(mkNotNoSimplify(fact))
        solver.checkExpecting(KSolverStatus.UNSAT)
        solver.pop()
    }
    println("  the solver confirmed all ${facts.size} folds")
}

/**
 * 3. Point update by splicing, from the Z3 guide (Sequences, "Sequence Examples").
 *
 * `t` is `s` with `b` written at position `j`. Three properties of the update must hold.
 * */
fun KContext.pointUpdate(solver: KSolver<*>) {
    val intSeq = mkSeqSort(intSort)
    val s by intSeq
    val t by intSeq
    val j by intSort
    val b by intSort

    solver.assert(10.expr le s.len)
    solver.assert(8.expr le j)
    solver.assert(j lt s.len)
    solver.assert(t eq mkSeqExtract(s, 0.expr, j) + mkSeqUnit(b) + mkSeqExtract(s, j + 1.expr, s.len - j - 1.expr))

    prove(solver, "t at j is [b]", mkSeqAt(t, j) eq mkSeqUnit(b))
    prove(solver, "the update keeps the length", t.len eq s.len)
    prove(
        solver,
        "position 8 or position 9 is unchanged",
        (mkSeqAt(s, 8.expr) eq mkSeqAt(t, 8.expr)) or (mkSeqAt(s, 9.expr) eq mkSeqAt(t, 9.expr))
    )
}

/**
 * 4. Extract vs nth, from the cvc5 sequences theory docs.
 *
 * A one-element slice of `a` at `i` holds the `i`-th element of `a`.
 * */
fun KContext.extractVsNth(solver: KSolver<*>) {
    val intSeq = mkSeqSort(intSort)
    val a by intSeq
    val slice by intSeq
    val i by intSort

    solver.assert(slice eq mkSeqExtract(a, i, 1.expr))
    solver.assert(0.expr le i)
    solver.assert(i lt a.len - 1.expr)

    // `slice[0]` is `seq.nth` through the indexing operator, `mkSeqNth` is the same operation
    prove(solver, "slice[0] == nth(a, i)", slice[0.expr] eq mkSeqNth(a, i))
}

/**
 * 5. From "Programming Z3", section "Sequences and Strings":
 * if `s` is a prefix of `t`, `u` is a suffix of `t` and their lengths add up, then `t = s ++ u`.
 * */
fun KContext.prefixSuffixSplit(solver: KSolver<*>) {
    val intSeq = mkSeqSort(intSort)
    val s by intSeq
    val t by intSeq
    val u by intSeq

    val premise = mkSeqPrefixOf(s, t) and mkSeqSuffixOf(u, t) and (t.len eq s.len + u.len)
    prove(solver, "prefixof(s, t) and suffixof(u, t) and |t| = |s| + |u| implies t = s ++ u", premise implies (t eq s + u))
}

/**
 * 6. Shift equations, from "Programming Z3".
 *
 * `s ++ [2] = [1] ++ t` is satisfiable. `s ++ [2] = [1] ++ s` is not: the elements of `s` would all be equal to
 * their neighbours, but the sequence starts with 1 and ends with 2. Proving that needs reasoning by induction.
 * */
fun KContext.shiftEquations(solver: KSolver<*>) {
    val intSeq = mkSeqSort(intSort)
    val s by intSeq
    val t by intSeq
    val one = mkSeqUnit(1.expr)
    val two = mkSeqUnit(2.expr)

    solver.push()
    solveAndCheck(solver, listOf(s + two eq one + t))
    val model = solver.model()
    println("  s ++ [2] = [1] ++ t: s = ${model.eval(s, isComplete = true)}, t = ${model.eval(t, isComplete = true)}")
    solver.pop()

    prove(solver, "s ++ [2] != [1] ++ s", s + two neq one + s)
}

/**
 * 7. Byte stuffing, a search-and-replace model of a framing protocol over `(Seq (_ BitVec 8))`.
 *
 * The flag byte 0x7E inside a payload is escaped as 0x7D 0x5E on the wire.
 * */
fun KContext.byteStuffing(solver: KSolver<*>) {
    val byteSeq = mkSeqSort(bv8Sort)
    fun bytes(vararg values: Int) = mkSeqValue(byteSeq, values.map { mkBv(it.toByte()) })
    val flag = bytes(0x7E)
    val escape = bytes(0x7D, 0x5E)
    val frame = bytes(0x01, 0x02, 0x7D, 0x5E, 0x03)
    val expectedPayload = bytes(0x01, 0x02, 0x7E, 0x03)
    val b0 by bv8Sort
    val b1 by bv8Sort
    val b2 by bv8Sort
    val b3 by bv8Sort
    val fourBytes = mkSeqUnit(b0) + mkSeqUnit(b1) + mkSeqUnit(b2) + mkSeqUnit(b3)

    // Find a 4-byte payload from what we know about it, then stuff it with seq.replace_all in the model
    val payload by byteSeq
    solver.push()
    solveAndCheck(
        solver,
        listOf(
            payload eq fourBytes,
            mkSeqPrefixOf(bytes(0x01, 0x02), payload),
            mkSeqSuffixOf(bytes(0x03), payload),
            mkSeqContains(payload, flag),
            mkSeqIndexOf(payload, flag, 1.expr) eq 2.expr, // the first flag at or after offset 1 is at 2
            mkSeqReplace(payload, flag, mkSeqEmpty(byteSeq)).len eq 3.expr, // dropping the first flag leaves 3 bytes
        )
    )
    val model = solver.model()
    val payloadValue = model.eval(payload, isComplete = true)
    val stuffed = model.eval(mkSeqReplaceAll(payload, flag, escape), isComplete = true)
    if (payloadValue != expectedPayload || stuffed != frame) error("wrong payload $payloadValue, stuffed $stuffed")
    println("  payload = $payloadValue, on the wire = $stuffed")
    solver.pop()

    // Decode the frame by solving the stuffing equation for a symbolic payload.
    // Z3 (5.0.0) is incomplete for seq.replace_all over a symbolic sequence and answers UNKNOWN; cvc5 solves it.
    val decoded by byteSeq
    val stuffing = listOf(decoded eq fourBytes, mkSeqReplaceAll(decoded, flag, escape) eq frame)
    solver.assert(stuffing)
    when (val status = solver.check(timeout)) {
        KSolverStatus.SAT -> {
            checkModel(solver, stuffing)
            val decodedValue = solver.model().eval(decoded, isComplete = true)
            if (decodedValue != expectedPayload) error("wrong decoded payload $decodedValue")
            println("  decoded from the frame = $decodedValue")
        }
        KSolverStatus.UNKNOWN -> {
            if (solver !is KZ3Solver) error("expected SAT, but the solver answered UNKNOWN")
            println("  decoding with symbolic seq.replace_all: UNKNOWN (${solver.reasonOfUnknown()})")
        }
        KSolverStatus.UNSAT -> error("expected SAT, but the solver answered UNSAT")
    }
}

/**
 * 8. A sequence sort accepts any element sort.
 * For each one, find a sequence of two different elements.
 * */
fun KContext.elementSorts(solver: KSolver<*>) {
    val color = mkUninterpretedSort("Color")
    val elementSorts: List<KSort> = listOf(
        boolSort,
        realSort,
        bv32Sort,
        fp32Sort,
        mkArraySort(intSort, intSort),
        color,
    )
    for (elementSort in elementSorts) {
        solver.push()
        twoDifferentElements(solver, elementSort)
        solver.pop()
    }

    // Nested sequences. Z3 (5.0.0) answers UNKNOWN even for `len(nested) = 2`, but it solves an explicit
    // concatenation. Keep nested formulas simple, also because of Z3 bugs #11544, #11545, #11595.
    val intSeq = mkSeqSort(intSort)
    val nested by mkSeqSort(intSeq)
    val inner by intSeq
    solveAndCheck(
        solver,
        listOf(
            nested eq mkSeqUnit(mkSeqValue(intSeq, listOf(1.expr))) + mkSeqUnit(inner),
            inner.len eq 2.expr,
            inner[0.expr] neq inner[1.expr],
        )
    )
    println("  (Seq (Seq Int)): ${solver.model().eval(nested, isComplete = true)}")
}

private fun <E : KSort> KContext.twoDifferentElements(solver: KSolver<*>, elementSort: E) {
    val xs = mkConst("xs_$elementSort", mkSeqSort(elementSort))
    solveAndCheck(solver, listOf(xs.len eq 2.expr, xs[0.expr] neq xs[1.expr]))
    println("  (Seq $elementSort): ${solver.model().eval(xs, isComplete = true)}")
}

/**
 * 9. Models, model completion and underspecified `seq.nth`.
 * */
fun KContext.modelsAndUnderspecification(solver: KSolver<*>) {
    val intSeq = mkSeqSort(intSort)
    val x by intSeq
    val y by intSeq
    val unconstrained by intSeq
    val oneTwoThree = mkSeqValue(intSeq, listOf(1.expr, 2.expr, 3.expr))

    solveAndCheck(solver, listOf(x + y eq oneTwoThree, x.len eq 1.expr))
    val model = solver.model()

    // Evaluating compound sequence expressions gives sequence values
    println("  x = ${model.eval(x)}, y = ${model.eval(y)}")
    println("  y ++ x = ${model.eval(y + x)}, extract(y, 1, 5) = ${model.eval(mkSeqExtract(y, 1.expr, 5.expr))}")

    // Model completion: a sequence the solver never saw is the empty sequence
    val completed = model.eval(unconstrained, isComplete = true)
    if (completed != mkSeqValue(intSeq, emptyList())) error("expected the empty sequence, got $completed")
    println("  unconstrained (completed) = $completed")

    // seq.nth out of bounds is underspecified: KSMT never invents a value, the term stays unevaluated.
    // seq.at is total: out of bounds, it is the empty sequence.
    val nthOutOfBounds = oneTwoThree[10.expr]
    if (nthOutOfBounds !is KSeqNthExpr<*>) error("seq.nth out of bounds must stay unevaluated")
    println("  $oneTwoThree[10] stays $nthOutOfBounds, seq.at gives ${mkSeqAt(oneTwoThree, 10.expr)}")
}
