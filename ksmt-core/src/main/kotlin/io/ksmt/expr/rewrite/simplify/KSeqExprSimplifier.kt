package io.ksmt.expr.rewrite.simplify

import io.ksmt.expr.KEqExpr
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
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KIntSort
import io.ksmt.sort.KSeqSort
import io.ksmt.sort.KSort

internal interface KSeqExprSimplifier : KExprSimplifierBase {

    fun <E : KSort> simplifyEqSeq(lhs: KExpr<KSeqSort<E>>, rhs: KExpr<KSeqSort<E>>): KExpr<KBoolSort> = with(ctx) {
        if (lhs == rhs) return trueExpr
        if (lhs is KSeqValue<E> && rhs is KSeqValue<E>) {
            evalEqSeqValues(lhs, rhs)?.let { return it.expr }
        }
        // Distinct terms without known pieces, e.g. sequence constants, have nothing to compare
        if (lhs.hasKnownPieces() || rhs.hasKnownPieces()) {
            rewriteEqSeqPieces(lhs, rhs)?.let { return rewrite(it) }
        }
        return withExpressionsOrdered(lhs, rhs, ::mkEqNoSimplify)
    }

    /**
     * Compare top-level pieces of both sides:
     * 1. Cancel identical heads and tails: `(= (seq.++ x y) (seq.++ x z)) ==> (= y z)`
     * 2. Split aligned elements of heads and tails:
     *    `(= (seq.++ (seq.unit a) x) (seq.++ [1 2] y)) ==> (and (= a 1) (= x (seq.++ [2] y)))`,
     *    definitely distinct elements give `false`
     * 3. Lengths that can't be equal give `false`: `(= (seq.++ [1 2] x) [1]) ==> false`
     * 4. A side that becomes empty makes every remaining piece of the other side empty:
     *    `(= x (seq.++ x y)) ==> (= y [])`, `(= (seq.++ x y) []) ==> (and (= x []) (= y []))`
     *
     * Returns null when nothing changes. The result is an auxiliary expression, so it has to be rewritten.
     * */
    private fun <E : KSort> rewriteEqSeqPieces(
        lhs: KExpr<KSeqSort<E>>,
        rhs: KExpr<KSeqSort<E>>
    ): KExpr<KBoolSort>? = with(ctx) {
        val lhsPieces = lhs.seqPieces()
        val rhsPieces = rhs.seqPieces()
        val piecesCount = lhsPieces.size + rhsPieces.size

        val elementEqs = mutableListOf<KExpr<KBoolSort>>()

        fun matchElements(l: KExpr<E>, r: KExpr<E>): SeqPieceMatch {
            return when {
                l == r -> SeqPieceMatch.STRIP
                areDefinitelyDistinct(l, r) -> SeqPieceMatch.CONFLICT
                else -> {
                    // The elements are equal under this condition
                    elementEqs += KEqExpr(ctx, l, r)
                    SeqPieceMatch.STRIP
                }
            }
        }

        if (!stripCommonEnds(lhsPieces, rhsPieces, ::matchElements)) return falseExpr
        if (lhsPieces.lengthBound().excludesEqualLength(rhsPieces.lengthBound())) return falseExpr

        val isStripped = lhsPieces.size + rhsPieces.size < piecesCount
        val remainingEqs = when {
            lhsPieces.isEmpty() || rhsPieces.isEmpty() -> {
                // Lengths are compatible, so the non-empty side has only terms
                val remaining = lhsPieces.ifEmpty { rhsPieces }
                if (!isStripped && remaining.size <= 1) return null
                remaining.map { mkSeqEmptyEqAuxExpr((it as SeqPiece.Term<E>).term) }
            }
            !isStripped -> return null
            else -> listOf(KEqExpr(ctx, mkSeqFromPieces(lhs.sort, lhsPieces), mkSeqFromPieces(rhs.sort, rhsPieces)))
        }
        return mkAndAuxExpr(elementEqs + remainingEqs)
    }

    private fun KExpr<*>.hasKnownPieces(): Boolean =
        this is KSeqConcatExpr<*> || this is KSeqValue<*> || this is KSeqUnitExpr<*> || this is KSeqEmptyExpr<*>

    fun <E : KSort> areDefinitelyDistinctSeq(lhs: KExpr<KSeqSort<E>>, rhs: KExpr<KSeqSort<E>>): Boolean =
        lhs is KSeqValue<E> && rhs is KSeqValue<E> && evalEqSeqValues(lhs, rhs) == false

    /**
     * Compare sequence values element-wise.
     * Return null if equality of some elements can't be decided.
     *
     * Values are interned, so values with the same elements are identical.
     * */
    private fun <E : KSort> evalEqSeqValues(lhs: KSeqValue<E>, rhs: KSeqValue<E>): Boolean? {
        if (lhs == rhs) return true
        if (lhs.elements.size != rhs.elements.size) return false
        if (areDefinitelyDistinct(lhs.elements, rhs.elements)) return false
        return null
    }

    /**
     * Containment rules may produce `(= s [])`, which the sequence equality rules can simplify further.
     * */
    private fun rewriteEq(expr: KExpr<KBoolSort>): KExpr<KBoolSort> =
        if (expr is KEqExpr<*>) rewrite(expr) else expr

    override fun <E : KSort> transform(expr: KSeqEmptyExpr<E>): KExpr<KSeqSort<E>> =
        simplifyExpr(expr, preprocess = { simplifySeqEmpty(it.sort) })

    override fun <E : KSort> transform(expr: KSeqUnitExpr<E>): KExpr<KSeqSort<E>> =
        simplifyExpr(expr, expr.element) { element -> simplifySeqUnit(element) }

    override fun <E : KSort> transform(expr: KSeqConcatExpr<E>): KExpr<KSeqSort<E>> =
        simplifyExpr(expr, expr.args) { args -> simplifySeqConcat(args) }

    /**
     * Nested concatenation lengths are not rewritten recursively, since nested concatenations can share subterms.
     * */
    override fun <E : KSort> transform(expr: KSeqLengthExpr<E>): KExpr<KIntSort> =
        simplifyExpr(expr, expr.arg) { arg -> simplifySeqLength(arg) }

    override fun <E : KSort> transform(expr: KSeqExtractExpr<E>): KExpr<KSeqSort<E>> =
        simplifyExpr(expr, expr.arg, expr.offset, expr.length) { arg, offset, length ->
            simplifySeqExtract(arg, offset, length)
        }

    override fun <E : KSort> transform(expr: KSeqAtExpr<E>): KExpr<KSeqSort<E>> =
        simplifyExpr(expr, expr.arg, expr.index) { arg, index -> simplifySeqAt(arg, index) }

    override fun <E : KSort> transform(expr: KSeqNthExpr<E>): KExpr<E> =
        simplifyExpr(expr, expr.arg, expr.index) { arg, index -> simplifySeqNth(arg, index) }

    override fun <E : KSort> transform(expr: KSeqContainsExpr<E>): KExpr<KBoolSort> =
        simplifyExpr(expr, expr.arg, expr.subsequence) { arg, subsequence ->
            rewriteEq(simplifySeqContains(arg, subsequence))
        }

    override fun <E : KSort> transform(expr: KSeqPrefixOfExpr<E>): KExpr<KBoolSort> =
        simplifyExpr(expr, expr.prefix, expr.arg) { prefix, arg -> rewriteEq(simplifySeqPrefixOf(prefix, arg)) }

    override fun <E : KSort> transform(expr: KSeqSuffixOfExpr<E>): KExpr<KBoolSort> =
        simplifyExpr(expr, expr.suffix, expr.arg) { suffix, arg -> rewriteEq(simplifySeqSuffixOf(suffix, arg)) }

    override fun <E : KSort> transform(expr: KSeqIndexOfExpr<E>): KExpr<KIntSort> =
        simplifyExpr(expr, expr.arg, expr.subsequence, expr.start) { arg, subsequence, start ->
            simplifySeqIndexOf(arg, subsequence, start)
        }

    override fun <E : KSort> transform(expr: KSeqReplaceExpr<E>): KExpr<KSeqSort<E>> =
        simplifyExpr(expr, expr.arg, expr.pattern, expr.replacement) { arg, pattern, replacement ->
            simplifySeqReplace(arg, pattern, replacement)
        }

    override fun <E : KSort> transform(expr: KSeqReplaceAllExpr<E>): KExpr<KSeqSort<E>> =
        simplifyExpr(expr, expr.arg, expr.pattern, expr.replacement) { arg, pattern, replacement ->
            simplifySeqReplaceAll(arg, pattern, replacement)
        }
}
