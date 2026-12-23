package io.ksmt.expr.rewrite.simplify

import io.ksmt.KContext
import io.ksmt.expr.KAddArithExpr
import io.ksmt.expr.KEqExpr
import io.ksmt.expr.KExpr
import io.ksmt.expr.KIntNumExpr
import io.ksmt.expr.KInterpretedValue
import io.ksmt.expr.KRealNumExpr
import io.ksmt.expr.KSeqConcatExpr
import io.ksmt.expr.KSeqEmptyExpr
import io.ksmt.expr.KSeqLengthExpr
import io.ksmt.expr.KSeqUnitExpr
import io.ksmt.expr.KSeqValue
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KIntSort
import io.ksmt.sort.KSeqSort
import io.ksmt.sort.KSort
import io.ksmt.utils.ArithUtils.bigIntegerValue
import io.ksmt.utils.ArithUtils.toRealValue
import io.ksmt.utils.uncheckedCast
import java.math.BigInteger
import java.util.Collections

/**
 * `(as seq.empty S) ==> []`: the empty sequence value of S
 * */
fun <E : KSort> KContext.simplifySeqEmpty(sort: KSeqSort<E>): KExpr<KSeqSort<E>> =
    mkSeqValue(sort, emptyList())

/**
 * `(seq.unit v) ==> [v]`, when v is a value
 *
 * Also used by solver converters to fold native sequence values back into [KSeqValue].
 * */
fun <E : KSort> KContext.simplifySeqUnit(element: KExpr<E>): KExpr<KSeqSort<E>> =
    if (element is KInterpretedValue<E>) {
        mkSeqValue(mkSeqSort(element.sort), listOf(element))
    } else {
        mkSeqUnitNoSimplify(element)
    }

/**
 * Upper bound on the number of arguments that nested concatenations may contribute when flattened.
 * Nested concatenations can share subterms, so unbounded flattening can grow exponentially.
 * */
private const val MAX_FLATTENED_CONCAT_ARGS = 256

/**
 * 1. Flatten nested concatenations: `(seq.++ a (seq.++ b c)) ==> (seq.++ a b c)`,
 *    as long as at most [MAX_FLATTENED_CONCAT_ARGS] arguments are inlined
 * 2. Drop empty sequences: `(seq.++ a [] b) ==> (seq.++ a b)`
 * 3. Eval adjacent sequence values: `(seq.++ a [1] [2 3]) ==> (seq.++ a [1 2 3])`
 * */
fun <E : KSort> KContext.simplifySeqConcat(args: List<KExpr<KSeqSort<E>>>): KExpr<KSeqSort<E>> {
    require(args.isNotEmpty()) { "seq.++ requires at least a single argument" }
    return SeqConcatBuilder(this, args.first().sort).apply { args.forEach { add(it) } }.build()
}

/**
 * A sequence of [elements], with adjacent value elements merged into sequence values
 * as by [simplifySeqConcat]: `[1 2]` when all elements are values, `(seq.++ [1] (seq.unit x))` otherwise.
 *
 * Also used by solver converters to fold native sequence values back into [KSeqValue].
 * */
fun <E : KSort> KContext.simplifySeqOfElements(sort: KSeqSort<E>, elements: List<KExpr<E>>): KExpr<KSeqSort<E>> =
    SeqConcatBuilder(this, sort).apply { elements.forEach { addElement(it) } }.build()

/**
 * Concatenation of the added sequences and elements, with the rules of [simplifySeqConcat].
 * Value elements are merged without intermediate sequence values.
 * */
private class SeqConcatBuilder<E : KSort>(private val ctx: KContext, private val sort: KSeqSort<E>) {
    private val args = mutableListOf<KExpr<KSeqSort<E>>>()
    private val pendingValueElements = mutableListOf<KExpr<E>>()
    private val argsToProcess = mutableListOf<KExpr<KSeqSort<E>>>()
    private var flattenedArgs = 0

    fun add(seq: KExpr<KSeqSort<E>>) {
        argsToProcess += seq
        while (argsToProcess.isNotEmpty()) {
            val arg = argsToProcess.removeLast()
            when {
                arg is KSeqConcatExpr<E> && flattenedArgs + arg.args.size <= MAX_FLATTENED_CONCAT_ARGS -> {
                    flattenedArgs += arg.args.size
                    argsToProcess.addAll(arg.args.asReversed())
                }

                arg is KSeqEmptyExpr<E> -> {}
                arg is KSeqValue<E> -> pendingValueElements.addAll(arg.elements)
                else -> addArg(arg)
            }
        }
    }

    fun addElement(element: KExpr<E>) {
        if (element is KInterpretedValue<E>) {
            pendingValueElements += element
        } else {
            addArg(ctx.mkSeqUnitNoSimplify(element))
        }
    }

    fun build(): KExpr<KSeqSort<E>> {
        flushPendingValue()
        return when (args.size) {
            0 -> ctx.mkSeqValue(sort, emptyList())
            1 -> args.single()
            else -> ctx.mkSeqConcatNoSimplify(args)
        }
    }

    private fun addArg(arg: KExpr<KSeqSort<E>>) {
        flushPendingValue()
        args += arg
    }

    private fun flushPendingValue() {
        if (pendingValueElements.isEmpty()) return
        args += ctx.mkSeqValue(sort, pendingValueElements.toList())
        pendingValueElements.clear()
    }
}

/**
 * 1. Eval constants: `(seq.len [a b c]) ==> 3`
 * 2. `(seq.len (seq.unit x)) ==> 1`
 * 3. `(seq.len (seq.++ a b)) ==> (+ (seq.len a) (seq.len b))`
 *
 * Nested concatenations are not expanded (see [simplifySeqConcat]), since they can share subterms.
 * */
internal fun <E : KSort> KContext.simplifySeqLength(arg: KExpr<KSeqSort<E>>): KExpr<KIntSort> {
    constSeqLengthOrNull(arg)?.let { return it }
    if (arg !is KSeqConcatExpr<E>) return mkSeqLengthNoSimplify(arg)
    return simplifyArithAdd(arg.args.map { constSeqLengthOrNull(it) ?: mkSeqLengthNoSimplify(it) })
}

private fun <E : KSort> KContext.constSeqLengthOrNull(arg: KExpr<KSeqSort<E>>): KExpr<KIntSort>? =
    arg.knownElements()?.let { mkIntNum(it.size) }

/**
 * 1. `(seq.extract [] i n) ==> []`
 * 2. Negative offset or non-positive length: `(seq.extract s -1 n) ==> []`, `(seq.extract s i 0) ==> []`
 * 3. Eval constants with clamped bounds:
 *    `(seq.extract [a b c] 1 5) ==> [b c]`, `(seq.extract [a b c] 3 2) ==> []`
 * 4. A constant range inside the known head: `(seq.extract (seq.++ [a b c] x) 1 2) ==> [b c]`
 * 5. `(seq.extract s 0 (seq.len s)) ==> s`
 * */
internal fun <E : KSort> KContext.simplifySeqExtract(
    arg: KExpr<KSeqSort<E>>,
    offset: KExpr<KIntSort>,
    length: KExpr<KIntSort>
): KExpr<KSeqSort<E>> {
    val isNegativeOffset = offset is KIntNumExpr && offset.bigIntegerValue.signum() < 0
    val isNonPositiveLength = length is KIntNumExpr && length.bigIntegerValue.signum() <= 0
    if (arg.isEmptySeq() || isNegativeOffset || isNonPositiveLength) {
        return mkSeqValue(arg.sort, emptyList())
    }
    if (offset is KIntNumExpr && length is KIntNumExpr) {
        simplifySeqExtractConstRange(arg, offset.bigIntegerValue, length.bigIntegerValue)?.let { return it }
    }
    if (isWholeSequenceRange(arg, offset, length)) {
        return arg
    }
    return mkSeqExtractNoSimplify(arg, offset, length)
}

/**
 * Extract with a non-negative [offset] and a positive [length]. Null when the range is not known.
 * */
private fun <E : KSort> KContext.simplifySeqExtractConstRange(
    arg: KExpr<KSeqSort<E>>,
    offset: BigInteger,
    length: BigInteger
): KExpr<KSeqSort<E>>? {
    if (arg is KSeqValue<E>) {
        val size = arg.elements.size.toBigInteger()
        if (offset >= size) {
            return mkSeqValue(arg.sort, emptyList())
        }
        val end = (offset + length).min(size)
        return mkSeqValue(arg.sort, arg.elements.subList(offset.toInt(), end.toInt()))
    }
    val start = offset.toSmallIntOrNull() ?: return null
    val count = length.toSmallIntOrNull() ?: return null
    if (start + count.toLong() > Int.MAX_VALUE) return null
    val head = arg.knownHead(start + count) ?: return null
    return simplifySeqOfElements(arg.sort, head.subList(start, start + count))
}

/**
 * `(seq.extract s 0 (seq.len s))`
 * */
private fun <E : KSort> KContext.isWholeSequenceRange(
    arg: KExpr<KSeqSort<E>>,
    offset: KExpr<KIntSort>,
    length: KExpr<KIntSort>
): Boolean {
    if (offset !is KIntNumExpr || offset.bigIntegerValue.signum() != 0) return false
    if (length is KSeqLengthExpr<*> && length.arg == arg) return true
    // Length construction expands a concat into a sum before extract sees it.
    return arg is KSeqConcatExpr<E> && length == simplifySeqLength(arg)
}

/**
 * 1. `(seq.at [] i) ==> []`, `(seq.at s -1) ==> []`
 * 2. Eval constants: `(seq.at [a b c] 1) ==> [b]`, out of range index gives `[]`
 * 3. A constant index inside the known head: `(seq.at (seq.++ [a b] x) 1) ==> [b]`
 * */
internal fun <E : KSort> KContext.simplifySeqAt(arg: KExpr<KSeqSort<E>>, index: KExpr<KIntSort>): KExpr<KSeqSort<E>> {
    if (arg.isEmptySeq()) {
        return mkSeqValue(arg.sort, emptyList())
    }
    if (index is KIntNumExpr) {
        if (index.bigIntegerValue.signum() < 0) {
            return mkSeqValue(arg.sort, emptyList())
        }
        arg.knownHeadElementAt(index)?.let { return simplifySeqUnit(it) }
        // The index is past the end of a value
        if (arg is KSeqValue<E>) {
            return mkSeqValue(arg.sort, emptyList())
        }
    }
    return mkSeqAtNoSimplify(arg, index)
}

/**
 * 1. Eval constants: `(seq.nth [a b c] 1) ==> b`
 * 2. A constant index inside the known head: `(seq.nth (seq.++ (seq.unit a) x) 0) ==> a`
 *
 * An out-of-bounds index is an underspecified application and stays unevaluated.
 * */
internal fun <E : KSort> KContext.simplifySeqNth(arg: KExpr<KSeqSort<E>>, index: KExpr<KIntSort>): KExpr<E> {
    if (index is KIntNumExpr) {
        arg.knownHeadElementAt(index)?.let { return it }
    }
    return mkSeqNthNoSimplify(arg, index)
}

/**
 * The first [count] elements of a sequence, taken from its leading top-level values and units.
 * Null when they have fewer elements.
 * */
private fun <E : KSort> KExpr<KSeqSort<E>>.knownHead(count: Int): List<KExpr<E>>? {
    val head = mutableListOf<KExpr<E>>()
    for (arg in topLevelArgs()) {
        // Arguments after the head may be unknown
        if (head.size == count) break
        val elements = arg.knownElements() ?: return null
        head += elements.subList(0, minOf(count - head.size, elements.size))
    }
    return head.takeIf { it.size == count }
}

/**
 * The element at [index] of a sequence, taken from its leading top-level values and units.
 * Null when they have fewer elements.
 * */
private fun <E : KSort> KExpr<KSeqSort<E>>.knownHeadElementAt(index: KIntNumExpr): KExpr<E>? {
    var idx = index.bigIntegerValue.toSmallIntOrNull() ?: return null
    for (arg in topLevelArgs()) {
        val elements = arg.knownElements() ?: return null
        if (idx < elements.size) return elements[idx]
        idx -= elements.size
    }
    return null
}

/**
 * Elements of a value, a unit or an empty sequence. Null for any other term.
 * */
private fun <E : KSort> KExpr<KSeqSort<E>>.knownElements(): List<KExpr<E>>? = when (this) {
    is KSeqValue<E> -> elements
    is KSeqUnitExpr<E> -> listOf(element)
    is KSeqEmptyExpr<E> -> emptyList()
    else -> null
}

/**
 * Arguments of a concatenation, or the sequence itself.
 * */
private fun <E : KSort> KExpr<KSeqSort<E>>.topLevelArgs(): List<KExpr<KSeqSort<E>>> =
    if (this is KSeqConcatExpr<E>) args else listOf(this)

/**
 * The value as a non-negative [Int], or null when it is negative or too large.
 * */
private fun BigInteger.toSmallIntOrNull(): Int? =
    if (signum() >= 0 && bitLength() < Int.SIZE_BITS) toInt() else null

/**
 * 1. `(seq.contains s []) ==> true`, `(seq.contains s s) ==> true`
 * 2. Eval constants: `(seq.contains [a b c] [b c]) ==> true`
 * 3. `(seq.contains (seq.++ a s b) s) ==> true`
 * 4. `(seq.contains [] s) ==> (= s [])`
 * 5. Lengths: `(seq.contains [a] (seq.++ (seq.unit x) [b])) ==> false`
 * */
internal fun <E : KSort> KContext.simplifySeqContains(
    arg: KExpr<KSeqSort<E>>,
    subsequence: KExpr<KSeqSort<E>>
): KExpr<KBoolSort> {
    if (subsequence.isEmptySeq() || arg == subsequence) {
        return trueExpr
    }
    if (arg is KSeqValue<E> && subsequence is KSeqValue<E>) {
        return mkBool(Collections.indexOfSubList(arg.elements, subsequence.elements) >= 0)
    }
    if (arg is KSeqConcatExpr<E> && subsequence in arg.args) {
        return trueExpr
    }
    if (arg.isEmptySeq()) {
        return mkEq(subsequence, mkSeqValue(arg.sort, emptyList()))
    }
    if (arg.seqPieces().lengthBound().excludesContaining(subsequence.seqPieces().lengthBound())) {
        return falseExpr
    }
    return mkSeqContainsNoSimplify(arg, subsequence)
}

/**
 * See [simplifySeqAffixOf], e.g. `(seq.prefixof [a b] [a b c]) ==> true`.
 * */
internal fun <E : KSort> KContext.simplifySeqPrefixOf(
    prefix: KExpr<KSeqSort<E>>,
    arg: KExpr<KSeqSort<E>>
): KExpr<KBoolSort> = simplifySeqAffixOf(prefix, arg, fromHead = true, ::mkSeqPrefixOfNoSimplify)

/**
 * See [simplifySeqAffixOf] with common tails instead of heads, e.g. `(seq.suffixof [b c] [a b c]) ==> true`.
 * */
internal fun <E : KSort> KContext.simplifySeqSuffixOf(
    suffix: KExpr<KSeqSort<E>>,
    arg: KExpr<KSeqSort<E>>
): KExpr<KBoolSort> = simplifySeqAffixOf(suffix, arg, fromHead = false, ::mkSeqSuffixOfNoSimplify)

/**
 * Rules for a prefix ([fromHead]) or a suffix [affix] of [arg], over their top-level pieces:
 * 1. Strip common heads (tails for a suffix), which also evaluates constants:
 *    `(seq.prefixof [a b] (seq.++ [a] x)) ==> (seq.prefixof [b] x)`, `(seq.prefixof x (seq.++ x y)) ==> true`,
 *    `(seq.prefixof [] s) ==> true`, `(seq.prefixof s s) ==> true`, distinct elements give `false`
 * 2. Lengths: `(seq.prefixof (seq.++ [a b] x) [a]) ==> false`
 * 3. `(seq.prefixof s []) ==> (= s [])`
 * */
private inline fun <E : KSort> KContext.simplifySeqAffixOf(
    affix: KExpr<KSeqSort<E>>,
    arg: KExpr<KSeqSort<E>>,
    fromHead: Boolean,
    mkAffixOf: (KExpr<KSeqSort<E>>, KExpr<KSeqSort<E>>) -> KExpr<KBoolSort>
): KExpr<KBoolSort> {
    val affixPieces = affix.seqPieces()
    val argPieces = arg.seqPieces()
    val piecesCount = affixPieces.size + argPieces.size

    if (!stripCommonEnd(affixPieces, argPieces, fromHead, ::matchSeqElementValues)) return falseExpr
    if (affixPieces.isEmpty()) return trueExpr
    if (argPieces.lengthBound().excludesContaining(affixPieces.lengthBound())) return falseExpr

    if (argPieces.isEmpty()) return mkEq(mkSeqFromPieces(affix.sort, affixPieces), mkSeqValue(arg.sort, emptyList()))
    if (affixPieces.size + argPieces.size == piecesCount) return mkAffixOf(affix, arg)
    return mkAffixOf(mkSeqFromPieces(affix.sort, affixPieces), mkSeqFromPieces(arg.sort, argPieces))
}

/**
 * Elements are compared without a simplifier: distinct interpreted values are distinct.
 * Real values are compared as numbers, since elements of units are not reduced.
 * */
private fun <E : KSort> matchSeqElementValues(lhs: KExpr<E>, rhs: KExpr<E>): SeqPieceMatch = when {
    lhs == rhs -> SeqPieceMatch.STRIP
    lhs is KRealNumExpr && rhs is KRealNumExpr && lhs.toRealValue() == rhs.toRealValue() -> SeqPieceMatch.STRIP
    lhs is KInterpretedValue<E> && rhs is KInterpretedValue<E> -> SeqPieceMatch.CONFLICT
    else -> SeqPieceMatch.STOP
}

/**
 * 1. `(seq.indexof s t -1) ==> -1`: a negative start is never found
 * 2. `(seq.indexof s s 0) ==> 0`
 * 3. Eval constants:
 * `(seq.indexof [a b a b] [a b] 1) ==> 2`, `(seq.indexof [a b] [c] 0) ==> -1`,
 * `(seq.indexof [a b] [] 2) ==> 2`, `(seq.indexof [a b] [] 3) ==> -1`
 *
 * The result is -1 when the start is outside `[0, (seq.len s)]` or there is no occurrence at or after it.
 * */
internal fun <E : KSort> KContext.simplifySeqIndexOf(
    arg: KExpr<KSeqSort<E>>,
    subsequence: KExpr<KSeqSort<E>>,
    start: KExpr<KIntSort>
): KExpr<KIntSort> {
    val startValue = (start as? KIntNumExpr)?.bigIntegerValue
    if (startValue != null && startValue.signum() < 0) {
        return mkIntNum(-1)
    }
    if (arg == subsequence && startValue?.signum() == 0) {
        return mkIntNum(0)
    }
    if (arg is KSeqValue<E> && subsequence is KSeqValue<E> && startValue != null) {
        if (startValue > arg.elements.size.toBigInteger()) {
            return mkIntNum(-1)
        }
        val from = startValue.toInt()
        val found = Collections.indexOfSubList(arg.elements.subList(from, arg.elements.size), subsequence.elements)
        return mkIntNum(if (found < 0) -1 else from + found)
    }
    return mkSeqIndexOfNoSimplify(arg, subsequence, start)
}

/**
 * 1. `(seq.replace s [] r) ==> (seq.++ r s)`
 * 2. `(seq.replace s p p) ==> s`, `(seq.replace s s r) ==> r`
 * 3. Eval constants: `(seq.replace [a b a b] [a b] r) ==> (seq.++ r [a b])`, `(seq.replace [a b] [c] r) ==> [a b]`
 * */
internal fun <E : KSort> KContext.simplifySeqReplace(
    arg: KExpr<KSeqSort<E>>,
    pattern: KExpr<KSeqSort<E>>,
    replacement: KExpr<KSeqSort<E>>
): KExpr<KSeqSort<E>> {
    if (pattern.isEmptySeq()) {
        return simplifySeqConcat(listOf(replacement, arg))
    }
    if (pattern == replacement) {
        return arg
    }
    if (arg == pattern) {
        return replacement
    }
    if (arg is KSeqValue<E> && pattern is KSeqValue<E>) {
        return replaceOccurrences(arg, pattern, replacement, limit = 1)
    }
    return mkSeqReplaceNoSimplify(arg, pattern, replacement)
}

/**
 * 1. `(seq.replace_all s [] r) ==> s`, `(seq.replace_all [] p r) ==> []`, `(seq.replace_all s p p) ==> s`
 * 2. Eval constants, replacing non-overlapping occurrences left to right:
 *    `(seq.replace_all [a a a] [a a] r) ==> (seq.++ r [a])`, `(seq.replace_all [a b] [c] r) ==> [a b]`
 * */
internal fun <E : KSort> KContext.simplifySeqReplaceAll(
    arg: KExpr<KSeqSort<E>>,
    pattern: KExpr<KSeqSort<E>>,
    replacement: KExpr<KSeqSort<E>>
): KExpr<KSeqSort<E>> {
    if (pattern.isEmptySeq() || arg.isEmptySeq() || pattern == replacement) {
        return arg
    }
    if (arg is KSeqValue<E> && pattern is KSeqValue<E>) {
        // Keep the compact term if fully materializing the result would grow superlinearly.
        val replacementSize = (replacement as? KSeqValue<E>)?.elements?.size ?: 1
        val growth = replacementSize - pattern.elements.size
        val budget = maxOf(MAX_FLATTENED_CONCAT_ARGS, arg.elements.size, replacementSize)
        val limit = if (growth > 0) budget / growth else Int.MAX_VALUE
        return replaceOccurrences(arg, pattern, replacement, limit = Int.MAX_VALUE, maxMatches = limit)
    }
    return mkSeqReplaceAllNoSimplify(arg, pattern, replacement)
}

/**
 * Replace at most [limit] non-overlapping occurrences of the non-empty [pattern] in [arg], found left to right.
 * */
private fun <E : KSort> KContext.replaceOccurrences(
    arg: KSeqValue<E>,
    pattern: KSeqValue<E>,
    replacement: KExpr<KSeqSort<E>>,
    limit: Int,
    maxMatches: Int = Int.MAX_VALUE
): KExpr<KSeqSort<E>> {
    val elements = arg.elements
    val parts = mutableListOf<KExpr<KSeqSort<E>>>()
    var pos = 0
    var replaced = 0
    while (replaced < limit) {
        val found = Collections.indexOfSubList(elements.subList(pos, elements.size), pattern.elements)
        if (found < 0) break
        if (replaced >= maxMatches) return mkSeqReplaceAllNoSimplify(arg, pattern, replacement)
        parts += mkSeqValue(arg.sort, elements.subList(pos, pos + found))
        parts += replacement
        pos += found + pattern.elements.size
        replaced++
    }
    if (replaced == 0) return arg
    parts += mkSeqValue(arg.sort, elements.subList(pos, elements.size))
    return simplifySeqConcat(parts)
}

/**
 * Length equalities, where [lhs] or [rhs] is an integer constant `n`
 * and the other side is a sum of integer constants and sequence lengths:
 * 1. `(= (seq.len s) 0) ==> (= s [])`
 * 2. `(= (+ 2 (seq.len s) (seq.len t)) 2) ==> (and (= s []) (= t []))`
 * 3. `(= (+ 2 (seq.len s)) 1) ==> false`, since lengths are non-negative
 *
 * Returns null when no rule applies. The result is an auxiliary expression, so it has to be rewritten.
 * */
internal fun KContext.rewriteSeqLengthEq(lhs: KExpr<KIntSort>, rhs: KExpr<KIntSort>): KExpr<KBoolSort>? {
    if (lhs is KIntNumExpr) return rewriteSeqLengthEqConst(rhs, lhs)
    if (rhs is KIntNumExpr) return rewriteSeqLengthEqConst(lhs, rhs)
    return null
}

private fun KContext.rewriteSeqLengthEqConst(lengthSum: KExpr<KIntSort>, value: KIntNumExpr): KExpr<KBoolSort>? {
    val terms = if (lengthSum is KAddArithExpr<KIntSort>) lengthSum.args else listOf(lengthSum)
    var lowerBound = BigInteger.ZERO
    val sequences = mutableListOf<KExpr<KSeqSort<KSort>>>()
    for (term in terms) {
        when (term) {
            is KIntNumExpr -> lowerBound += term.bigIntegerValue
            is KSeqLengthExpr<*> -> sequences += term.arg.uncheckedCast<_, KExpr<KSeqSort<KSort>>>()
            else -> return null
        }
    }
    if (sequences.isEmpty()) return null

    val cmp = value.bigIntegerValue.compareTo(lowerBound)
    return when {
        cmp < 0 -> falseExpr
        cmp == 0 -> mkAndAuxExpr(sequences.map { mkSeqEmptyEqAuxExpr(it) })
        else -> null
    }
}

/**
 * A top-level piece of a sequence: a single [Element] (from a unit or a sequence value), or any other [Term].
 * Only the top-level arguments of a concatenation are split into pieces.
 * */
internal sealed class SeqPiece<E : KSort> {
    class Element<E : KSort>(val element: KExpr<E>) : SeqPiece<E>()
    class Term<E : KSort>(val term: KExpr<KSeqSort<E>>) : SeqPiece<E>()
}

internal fun <E : KSort> KExpr<KSeqSort<E>>.seqPieces(): MutableList<SeqPiece<E>> {
    // Stripping a common prefix needs constant-time removal from the front.
    val pieces: MutableList<SeqPiece<E>> = ArrayDeque()
    for (arg in topLevelArgs()) {
        val elements = arg.knownElements()
        if (elements != null) {
            elements.mapTo(pieces) { SeqPiece.Element(it) }
        } else {
            pieces += SeqPiece.Term(arg)
        }
    }
    return pieces
}

internal fun <E : KSort> KContext.mkSeqFromPieces(sort: KSeqSort<E>, pieces: List<SeqPiece<E>>): KExpr<KSeqSort<E>> =
    SeqConcatBuilder(this, sort).apply {
        for (piece in pieces) {
            when (piece) {
                is SeqPiece.Element -> addElement(piece.element)
                is SeqPiece.Term -> add(piece.term)
            }
        }
    }.build()

/**
 * Lower bound on the length of a sequence. It is the exact length when [isExact] is set.
 * */
internal class SeqLengthBound(val lowerBound: Int, val isExact: Boolean) {
    /**
     * Sequences with these bounds can't have the same length.
     * */
    fun excludesEqualLength(other: SeqLengthBound): Boolean =
        isExact && lowerBound < other.lowerBound || other.isExact && other.lowerBound < lowerBound

    /**
     * A sequence with this bound can't contain a sequence with the [subsequence] bound.
     * */
    fun excludesContaining(subsequence: SeqLengthBound): Boolean = isExact && lowerBound < subsequence.lowerBound
}

/**
 * Elements count towards the length, terms only clear the exact flag.
 * */
internal fun <E : KSort> Collection<SeqPiece<E>>.lengthBound(): SeqLengthBound =
    SeqLengthBound(count { it is SeqPiece.Element }, all { it is SeqPiece.Element })

/**
 * What [stripCommonEnd] does with an aligned pair of pieces.
 * */
internal enum class SeqPieceMatch {
    /** Remove the pair: the pieces are equal, or equal under a condition recorded by the matcher. */
    STRIP,

    /** The pieces are definitely distinct. */
    CONFLICT,

    /** Keep the pair, since it can't be matched. */
    STOP
}

internal inline fun <E : KSort> stripCommonEnds(
    lhs: MutableList<SeqPiece<E>>,
    rhs: MutableList<SeqPiece<E>>,
    matchElements: (KExpr<E>, KExpr<E>) -> SeqPieceMatch
): Boolean = stripCommonEnd(lhs, rhs, fromHead = true, matchElements) &&
    stripCommonEnd(lhs, rhs, fromHead = false, matchElements)

/**
 * Remove aligned pieces from the heads (when [fromHead] is set) or the tails of [lhs] and [rhs]
 * while they are identical terms, or elements that [matchElements] reports as [SeqPieceMatch.STRIP].
 *
 * Returns false when [matchElements] reports a [SeqPieceMatch.CONFLICT], and true otherwise,
 * even if nothing is removed.
 * */
private inline fun <E : KSort> stripCommonEnd(
    lhs: MutableList<SeqPiece<E>>,
    rhs: MutableList<SeqPiece<E>>,
    fromHead: Boolean,
    matchElements: (KExpr<E>, KExpr<E>) -> SeqPieceMatch
): Boolean {
    while (lhs.isNotEmpty() && rhs.isNotEmpty()) {
        val match = if (fromHead) {
            matchPieces(lhs.first(), rhs.first(), matchElements)
        } else {
            matchPieces(lhs.last(), rhs.last(), matchElements)
        }
        when (match) {
            SeqPieceMatch.CONFLICT -> return false
            SeqPieceMatch.STOP -> return true
            SeqPieceMatch.STRIP -> if (fromHead) {
                lhs.removeFirst()
                rhs.removeFirst()
            } else {
                lhs.removeLast()
                rhs.removeLast()
            }
        }
    }
    return true
}

private inline fun <E : KSort> matchPieces(
    lhs: SeqPiece<E>,
    rhs: SeqPiece<E>,
    matchElements: (KExpr<E>, KExpr<E>) -> SeqPieceMatch
): SeqPieceMatch = when {
    lhs is SeqPiece.Term && rhs is SeqPiece.Term ->
        if (lhs.term == rhs.term) SeqPieceMatch.STRIP else SeqPieceMatch.STOP
    lhs is SeqPiece.Element && rhs is SeqPiece.Element -> matchElements(lhs.element, rhs.element)
    else -> SeqPieceMatch.STOP
}

/**
 * `(= s [])`, built as an auxiliary expression that has to be rewritten.
 * */
internal fun <E : KSort> KContext.mkSeqEmptyEqAuxExpr(seq: KExpr<KSeqSort<E>>): KExpr<KBoolSort> =
    KEqExpr(this, seq, mkSeqValue(seq.sort, emptyList()))

private fun <E : KSort> KExpr<KSeqSort<E>>.isEmptySeq(): Boolean =
    this is KSeqEmptyExpr<E> || (this is KSeqValue<E> && elements.isEmpty())
