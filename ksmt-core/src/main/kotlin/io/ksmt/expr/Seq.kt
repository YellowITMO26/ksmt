package io.ksmt.expr

import io.ksmt.KContext
import io.ksmt.cache.hash
import io.ksmt.cache.structurallyEqual
import io.ksmt.decl.KSeqAtDecl
import io.ksmt.decl.KSeqConcatDecl
import io.ksmt.decl.KSeqContainsDecl
import io.ksmt.decl.KSeqEmptyDecl
import io.ksmt.decl.KSeqExtractDecl
import io.ksmt.decl.KSeqIndexOfDecl
import io.ksmt.decl.KSeqLengthDecl
import io.ksmt.decl.KSeqNthDecl
import io.ksmt.decl.KSeqPrefixOfDecl
import io.ksmt.decl.KSeqReplaceAllDecl
import io.ksmt.decl.KSeqReplaceDecl
import io.ksmt.decl.KSeqSuffixOfDecl
import io.ksmt.decl.KSeqUnitDecl
import io.ksmt.decl.KSeqValueDecl
import io.ksmt.expr.printer.ExpressionPrinter
import io.ksmt.expr.transformer.KTransformerBase
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KIntSort
import io.ksmt.sort.KSeqSort
import io.ksmt.sort.KSort
import io.ksmt.utils.uncheckedCast

/**
 * Print `(as seq.empty [sort])`.
 * */
private fun ExpressionPrinter.appendSeqEmpty(sort: KSeqSort<*>) {
    append("(as seq.empty ")
    append(buildString { sort.print(this) })
    append(")")
}

/**
 * The empty sequence of the [sort].
 * */
class KSeqEmptyExpr<E : KSort> internal constructor(
    ctx: KContext,
    override val sort: KSeqSort<E>
) : KApp<KSeqSort<E>, KSort>(ctx) {
    override val decl: KSeqEmptyDecl<E>
        get() = ctx.mkSeqEmptyDecl(sort)

    override val args: List<KExpr<KSort>>
        get() = emptyList()

    override fun print(printer: ExpressionPrinter) = printer.appendSeqEmpty(sort)

    override fun accept(transformer: KTransformerBase): KExpr<KSeqSort<E>> = transformer.transform(this)

    override fun internHashCode(): Int = hash(sort)
    override fun internEquals(other: Any): Boolean = structurallyEqual(other) { sort }
}

/**
 * The one-element sequence that contains the [element].
 * */
class KSeqUnitExpr<E : KSort> internal constructor(
    ctx: KContext,
    val element: KExpr<E>
) : KApp<KSeqSort<E>, E>(ctx) {
    override val sort: KSeqSort<E> = ctx.mkSeqSort(element.sort)

    override val decl: KSeqUnitDecl<E>
        get() = ctx.mkSeqUnitDecl(element.sort)

    override val args: List<KExpr<E>>
        get() = listOf(element)

    override fun accept(transformer: KTransformerBase): KExpr<KSeqSort<E>> = transformer.transform(this)

    override fun internHashCode(): Int = hash(element)
    override fun internEquals(other: Any): Boolean = structurallyEqual(other) { element }
}

/**
 * N-ary concatenation of the sequences in [args].
 * */
class KSeqConcatExpr<E : KSort> internal constructor(
    ctx: KContext,
    override val args: List<KExpr<KSeqSort<E>>>
) : KApp<KSeqSort<E>, KSeqSort<E>>(ctx) {
    init {
        require(args.isNotEmpty()) { "seq.++ requires at least a single argument" }
    }

    override val sort: KSeqSort<E> = args.first().sort

    override val decl: KSeqConcatDecl<E>
        get() = ctx.mkSeqConcatDecl(sort)

    override fun accept(transformer: KTransformerBase): KExpr<KSeqSort<E>> = transformer.transform(this)

    override fun internHashCode(): Int = hash(args)
    override fun internEquals(other: Any): Boolean = structurallyEqual(other) { args }
}

/**
 * The length of the sequence [arg].
 * */
class KSeqLengthExpr<E : KSort> internal constructor(
    ctx: KContext,
    val arg: KExpr<KSeqSort<E>>
) : KApp<KIntSort, KSeqSort<E>>(ctx) {
    override val sort: KIntSort
        get() = ctx.intSort

    override val decl: KSeqLengthDecl<E>
        get() = ctx.mkSeqLengthDecl(arg.sort)

    override val args: List<KExpr<KSeqSort<E>>>
        get() = listOf(arg)

    override fun accept(transformer: KTransformerBase): KExpr<KIntSort> = transformer.transform(this)

    override fun internHashCode(): Int = hash(arg)
    override fun internEquals(other: Any): Boolean = structurallyEqual(other) { arg }
}

/**
 * A sequence value: a concrete sequence whose every element is an interpreted value.
 *
 * Sequence value is the canonical form of a sequence in models and after evaluation.
 * */
class KSeqValue<E : KSort> internal constructor(
    ctx: KContext,
    override val sort: KSeqSort<E>,
    val elements: List<KExpr<E>>
) : KInterpretedValue<KSeqSort<E>>(ctx) {
    override val decl: KSeqValueDecl<E>
        get() = ctx.mkSeqValueDecl(sort, elements)

    override fun print(printer: ExpressionPrinter): Unit = with(printer) {
        when (elements.size) {
            0 -> appendSeqEmpty(sort)
            1 -> appendUnit(elements.single())
            else -> {
                append("(seq.++")
                for (element in elements) {
                    append(" ")
                    appendUnit(element)
                }
                append(")")
            }
        }
    }

    private fun ExpressionPrinter.appendUnit(element: KExpr<E>) {
        append("(seq.unit ")
        append(element)
        append(")")
    }

    override fun accept(transformer: KTransformerBase): KExpr<KSeqSort<E>> = transformer.transform(this)

    override fun internHashCode(): Int = hash(sort, elements)
    override fun internEquals(other: Any): Boolean = structurallyEqual(other, { sort }, { elements })
}

/**
 * The subsequence of [arg] that starts at [offset] and has at most [length] elements (seq.extract).
 *
 * The result is empty when [offset] is out of bounds or [length] is not positive.
 * */
class KSeqExtractExpr<E : KSort> internal constructor(
    ctx: KContext,
    val arg: KExpr<KSeqSort<E>>,
    val offset: KExpr<KIntSort>,
    val length: KExpr<KIntSort>
) : KApp<KSeqSort<E>, KSort>(ctx) {
    override val sort: KSeqSort<E>
        get() = arg.sort

    override val decl: KSeqExtractDecl<E>
        get() = ctx.mkSeqExtractDecl(arg.sort)

    override val args: List<KExpr<KSort>>
        get() = listOf(arg, offset, length).uncheckedCast()

    override fun accept(transformer: KTransformerBase): KExpr<KSeqSort<E>> = transformer.transform(this)

    override fun internHashCode(): Int = hash(arg, offset, length)
    override fun internEquals(other: Any): Boolean = structurallyEqual(other, { arg }, { offset }, { length })
}

/**
 * The one-element subsequence of [arg] at the [index] (seq.at).
 *
 * The result is empty when the [index] is out of bounds.
 * */
class KSeqAtExpr<E : KSort> internal constructor(
    ctx: KContext,
    val arg: KExpr<KSeqSort<E>>,
    val index: KExpr<KIntSort>
) : KApp<KSeqSort<E>, KSort>(ctx) {
    override val sort: KSeqSort<E>
        get() = arg.sort

    override val decl: KSeqAtDecl<E>
        get() = ctx.mkSeqAtDecl(arg.sort)

    override val args: List<KExpr<KSort>>
        get() = listOf(arg, index).uncheckedCast()

    override fun accept(transformer: KTransformerBase): KExpr<KSeqSort<E>> = transformer.transform(this)

    override fun internHashCode(): Int = hash(arg, index)
    override fun internEquals(other: Any): Boolean = structurallyEqual(other, { arg }, { index })
}

/**
 * The element of [arg] at the [index] (seq.nth).
 *
 * The result is underspecified when the [index] is out of bounds.
 * */
class KSeqNthExpr<E : KSort> internal constructor(
    ctx: KContext,
    val arg: KExpr<KSeqSort<E>>,
    val index: KExpr<KIntSort>
) : KApp<E, KSort>(ctx) {
    override val sort: E
        get() = arg.sort.elementSort

    override val decl: KSeqNthDecl<E>
        get() = ctx.mkSeqNthDecl(arg.sort)

    override val args: List<KExpr<KSort>>
        get() = listOf(arg, index).uncheckedCast()

    override fun accept(transformer: KTransformerBase): KExpr<E> = transformer.transform(this)

    override fun internHashCode(): Int = hash(arg, index)
    override fun internEquals(other: Any): Boolean = structurallyEqual(other, { arg }, { index })
}

/**
 * Whether [arg] contains [subsequence] (seq.contains).
 *
 * Every sequence contains the empty sequence.
 * */
class KSeqContainsExpr<E : KSort> internal constructor(
    ctx: KContext,
    val arg: KExpr<KSeqSort<E>>,
    val subsequence: KExpr<KSeqSort<E>>
) : KApp<KBoolSort, KSeqSort<E>>(ctx) {
    override val sort: KBoolSort
        get() = ctx.boolSort

    override val decl: KSeqContainsDecl<E>
        get() = ctx.mkSeqContainsDecl(arg.sort)

    override val args: List<KExpr<KSeqSort<E>>>
        get() = listOf(arg, subsequence)

    override fun accept(transformer: KTransformerBase): KExpr<KBoolSort> = transformer.transform(this)

    override fun internHashCode(): Int = hash(arg, subsequence)
    override fun internEquals(other: Any): Boolean = structurallyEqual(other, { arg }, { subsequence })
}

/**
 * Whether [prefix] is a prefix of [arg] (seq.prefixof).
 * */
class KSeqPrefixOfExpr<E : KSort> internal constructor(
    ctx: KContext,
    val prefix: KExpr<KSeqSort<E>>,
    val arg: KExpr<KSeqSort<E>>
) : KApp<KBoolSort, KSeqSort<E>>(ctx) {
    override val sort: KBoolSort
        get() = ctx.boolSort

    override val decl: KSeqPrefixOfDecl<E>
        get() = ctx.mkSeqPrefixOfDecl(arg.sort)

    override val args: List<KExpr<KSeqSort<E>>>
        get() = listOf(prefix, arg)

    override fun accept(transformer: KTransformerBase): KExpr<KBoolSort> = transformer.transform(this)

    override fun internHashCode(): Int = hash(prefix, arg)
    override fun internEquals(other: Any): Boolean = structurallyEqual(other, { prefix }, { arg })
}

/**
 * Whether [suffix] is a suffix of [arg] (seq.suffixof).
 * */
class KSeqSuffixOfExpr<E : KSort> internal constructor(
    ctx: KContext,
    val suffix: KExpr<KSeqSort<E>>,
    val arg: KExpr<KSeqSort<E>>
) : KApp<KBoolSort, KSeqSort<E>>(ctx) {
    override val sort: KBoolSort
        get() = ctx.boolSort

    override val decl: KSeqSuffixOfDecl<E>
        get() = ctx.mkSeqSuffixOfDecl(arg.sort)

    override val args: List<KExpr<KSeqSort<E>>>
        get() = listOf(suffix, arg)

    override fun accept(transformer: KTransformerBase): KExpr<KBoolSort> = transformer.transform(this)

    override fun internHashCode(): Int = hash(suffix, arg)
    override fun internEquals(other: Any): Boolean = structurallyEqual(other, { suffix }, { arg })
}

/**
 * The index of the first occurrence of [subsequence] in [arg] at or after [start] (seq.indexof).
 *
 * The result is -1 when [start] is outside `[0, (seq.len arg)]` or there is no such occurrence.
 * The empty [subsequence] occurs at every in-range [start].
 * */
class KSeqIndexOfExpr<E : KSort> internal constructor(
    ctx: KContext,
    val arg: KExpr<KSeqSort<E>>,
    val subsequence: KExpr<KSeqSort<E>>,
    val start: KExpr<KIntSort>
) : KApp<KIntSort, KSort>(ctx) {
    override val sort: KIntSort
        get() = ctx.intSort

    override val decl: KSeqIndexOfDecl<E>
        get() = ctx.mkSeqIndexOfDecl(arg.sort)

    override val args: List<KExpr<KSort>>
        get() = listOf(arg, subsequence, start).uncheckedCast()

    override fun accept(transformer: KTransformerBase): KExpr<KIntSort> = transformer.transform(this)

    override fun internHashCode(): Int = hash(arg, subsequence, start)
    override fun internEquals(other: Any): Boolean = structurallyEqual(other, { arg }, { subsequence }, { start })
}

/**
 * [arg] with the first occurrence of [pattern] replaced by [replacement] (seq.replace).
 *
 * The result is [arg] when [pattern] does not occur in it.
 * The empty [pattern] occurs at the start: the result is [replacement] followed by [arg].
 * */
class KSeqReplaceExpr<E : KSort> internal constructor(
    ctx: KContext,
    val arg: KExpr<KSeqSort<E>>,
    val pattern: KExpr<KSeqSort<E>>,
    val replacement: KExpr<KSeqSort<E>>
) : KApp<KSeqSort<E>, KSeqSort<E>>(ctx) {
    override val sort: KSeqSort<E>
        get() = arg.sort

    override val decl: KSeqReplaceDecl<E>
        get() = ctx.mkSeqReplaceDecl(arg.sort)

    override val args: List<KExpr<KSeqSort<E>>>
        get() = listOf(arg, pattern, replacement)

    override fun accept(transformer: KTransformerBase): KExpr<KSeqSort<E>> = transformer.transform(this)

    override fun internHashCode(): Int = hash(arg, pattern, replacement)
    override fun internEquals(other: Any): Boolean = structurallyEqual(other, { arg }, { pattern }, { replacement })
}

/**
 * [arg] with all non-overlapping occurrences of [pattern], found left to right,
 * replaced by [replacement] (seq.replace_all).
 *
 * The result is [arg] when [pattern] is empty.
 * */
class KSeqReplaceAllExpr<E : KSort> internal constructor(
    ctx: KContext,
    val arg: KExpr<KSeqSort<E>>,
    val pattern: KExpr<KSeqSort<E>>,
    val replacement: KExpr<KSeqSort<E>>
) : KApp<KSeqSort<E>, KSeqSort<E>>(ctx) {
    override val sort: KSeqSort<E>
        get() = arg.sort

    override val decl: KSeqReplaceAllDecl<E>
        get() = ctx.mkSeqReplaceAllDecl(arg.sort)

    override val args: List<KExpr<KSeqSort<E>>>
        get() = listOf(arg, pattern, replacement)

    override fun accept(transformer: KTransformerBase): KExpr<KSeqSort<E>> = transformer.transform(this)

    override fun internHashCode(): Int = hash(arg, pattern, replacement)
    override fun internEquals(other: Any): Boolean = structurallyEqual(other, { arg }, { pattern }, { replacement })
}
