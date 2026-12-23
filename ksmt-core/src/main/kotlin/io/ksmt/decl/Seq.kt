package io.ksmt.decl

import io.ksmt.KContext
import io.ksmt.cache.hash
import io.ksmt.expr.KApp
import io.ksmt.expr.KExpr
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KIntSort
import io.ksmt.sort.KSeqSort
import io.ksmt.sort.KSort

class KSeqEmptyDecl<E : KSort> internal constructor(
    ctx: KContext,
    sort: KSeqSort<E>
) : KConstDecl<KSeqSort<E>>(ctx, "seq.empty", sort) {
    override fun apply(args: List<KExpr<*>>): KApp<KSeqSort<E>, *> {
        checkArgSorts(args)
        return ctx.mkSeqEmptyNoSimplify(sort)
    }

    override fun <R> accept(visitor: KDeclVisitor<R>): R = visitor.visit(this)
}

class KSeqUnitDecl<E : KSort> internal constructor(
    ctx: KContext,
    elementSort: E
) : KFuncDecl1<KSeqSort<E>, E>(ctx, "seq.unit", ctx.mkSeqSort(elementSort), elementSort) {
    override fun KContext.apply(arg: KExpr<E>): KApp<KSeqSort<E>, E> = mkSeqUnitNoSimplify(arg)

    override fun <R> accept(visitor: KDeclVisitor<R>): R = visitor.visit(this)
}

class KSeqConcatDecl<E : KSort> internal constructor(
    ctx: KContext,
    sort: KSeqSort<E>
) : KFuncDeclChain<KSeqSort<E>, KSeqSort<E>>(ctx, "seq.++", sort, sort) {
    override fun KContext.applyChain(args: List<KExpr<KSeqSort<E>>>): KApp<KSeqSort<E>, KSeqSort<E>> =
        mkSeqConcatNoSimplify(args)

    override fun <R> accept(visitor: KDeclVisitor<R>): R = visitor.visit(this)
}

class KSeqLengthDecl<E : KSort> internal constructor(
    ctx: KContext,
    sort: KSeqSort<E>
) : KFuncDecl1<KIntSort, KSeqSort<E>>(ctx, "seq.len", ctx.intSort, sort) {
    override fun KContext.apply(arg: KExpr<KSeqSort<E>>): KApp<KIntSort, KSeqSort<E>> = mkSeqLengthNoSimplify(arg)

    override fun <R> accept(visitor: KDeclVisitor<R>): R = visitor.visit(this)
}

/**
 * Declaration of a sequence value with the given [elements].
 * */
class KSeqValueDecl<E : KSort> internal constructor(
    ctx: KContext,
    sort: KSeqSort<E>,
    val elements: List<KExpr<E>>
) : KConstDecl<KSeqSort<E>>(ctx, "seq.value", sort) {
    override fun apply(args: List<KExpr<*>>): KApp<KSeqSort<E>, *> {
        checkArgSorts(args)
        return ctx.mkSeqValue(sort, elements)
    }

    override fun <R> accept(visitor: KDeclVisitor<R>): R = visitor.visit(this)

    override fun equals(other: Any?): Boolean =
        super.equals(other) && elements == (other as KSeqValueDecl<*>).elements

    override fun hashCode(): Int = hash(super.hashCode(), elements)
}

class KSeqExtractDecl<E : KSort> internal constructor(
    ctx: KContext,
    sort: KSeqSort<E>
) : KFuncDecl3<KSeqSort<E>, KSeqSort<E>, KIntSort, KIntSort>(
    ctx, "seq.extract", sort, sort, ctx.intSort, ctx.intSort
) {
    override fun KContext.apply(
        arg0: KExpr<KSeqSort<E>>,
        arg1: KExpr<KIntSort>,
        arg2: KExpr<KIntSort>
    ): KApp<KSeqSort<E>, *> = mkSeqExtractNoSimplify(arg0, arg1, arg2)

    override fun <R> accept(visitor: KDeclVisitor<R>): R = visitor.visit(this)
}

class KSeqAtDecl<E : KSort> internal constructor(
    ctx: KContext,
    sort: KSeqSort<E>
) : KFuncDecl2<KSeqSort<E>, KSeqSort<E>, KIntSort>(ctx, "seq.at", sort, sort, ctx.intSort) {
    override fun KContext.apply(arg0: KExpr<KSeqSort<E>>, arg1: KExpr<KIntSort>): KApp<KSeqSort<E>, *> =
        mkSeqAtNoSimplify(arg0, arg1)

    override fun <R> accept(visitor: KDeclVisitor<R>): R = visitor.visit(this)
}

class KSeqNthDecl<E : KSort> internal constructor(
    ctx: KContext,
    sort: KSeqSort<E>
) : KFuncDecl2<E, KSeqSort<E>, KIntSort>(ctx, "seq.nth", sort.elementSort, sort, ctx.intSort) {
    override fun KContext.apply(arg0: KExpr<KSeqSort<E>>, arg1: KExpr<KIntSort>): KApp<E, *> =
        mkSeqNthNoSimplify(arg0, arg1)

    override fun <R> accept(visitor: KDeclVisitor<R>): R = visitor.visit(this)
}

class KSeqContainsDecl<E : KSort> internal constructor(
    ctx: KContext,
    sort: KSeqSort<E>
) : KFuncDecl2<KBoolSort, KSeqSort<E>, KSeqSort<E>>(ctx, "seq.contains", ctx.boolSort, sort, sort) {
    override fun KContext.apply(arg0: KExpr<KSeqSort<E>>, arg1: KExpr<KSeqSort<E>>): KApp<KBoolSort, *> =
        mkSeqContainsNoSimplify(arg0, arg1)

    override fun <R> accept(visitor: KDeclVisitor<R>): R = visitor.visit(this)
}

class KSeqPrefixOfDecl<E : KSort> internal constructor(
    ctx: KContext,
    sort: KSeqSort<E>
) : KFuncDecl2<KBoolSort, KSeqSort<E>, KSeqSort<E>>(ctx, "seq.prefixof", ctx.boolSort, sort, sort) {
    override fun KContext.apply(arg0: KExpr<KSeqSort<E>>, arg1: KExpr<KSeqSort<E>>): KApp<KBoolSort, *> =
        mkSeqPrefixOfNoSimplify(arg0, arg1)

    override fun <R> accept(visitor: KDeclVisitor<R>): R = visitor.visit(this)
}

class KSeqSuffixOfDecl<E : KSort> internal constructor(
    ctx: KContext,
    sort: KSeqSort<E>
) : KFuncDecl2<KBoolSort, KSeqSort<E>, KSeqSort<E>>(ctx, "seq.suffixof", ctx.boolSort, sort, sort) {
    override fun KContext.apply(arg0: KExpr<KSeqSort<E>>, arg1: KExpr<KSeqSort<E>>): KApp<KBoolSort, *> =
        mkSeqSuffixOfNoSimplify(arg0, arg1)

    override fun <R> accept(visitor: KDeclVisitor<R>): R = visitor.visit(this)
}

class KSeqIndexOfDecl<E : KSort> internal constructor(
    ctx: KContext,
    sort: KSeqSort<E>
) : KFuncDecl3<KIntSort, KSeqSort<E>, KSeqSort<E>, KIntSort>(
    ctx, "seq.indexof", ctx.intSort, sort, sort, ctx.intSort
) {
    override fun KContext.apply(
        arg0: KExpr<KSeqSort<E>>,
        arg1: KExpr<KSeqSort<E>>,
        arg2: KExpr<KIntSort>
    ): KApp<KIntSort, *> = mkSeqIndexOfNoSimplify(arg0, arg1, arg2)

    override fun <R> accept(visitor: KDeclVisitor<R>): R = visitor.visit(this)
}

class KSeqReplaceDecl<E : KSort> internal constructor(
    ctx: KContext,
    sort: KSeqSort<E>
) : KFuncDecl3<KSeqSort<E>, KSeqSort<E>, KSeqSort<E>, KSeqSort<E>>(
    ctx, "seq.replace", sort, sort, sort, sort
) {
    override fun KContext.apply(
        arg0: KExpr<KSeqSort<E>>,
        arg1: KExpr<KSeqSort<E>>,
        arg2: KExpr<KSeqSort<E>>
    ): KApp<KSeqSort<E>, *> = mkSeqReplaceNoSimplify(arg0, arg1, arg2)

    override fun <R> accept(visitor: KDeclVisitor<R>): R = visitor.visit(this)
}

class KSeqReplaceAllDecl<E : KSort> internal constructor(
    ctx: KContext,
    sort: KSeqSort<E>
) : KFuncDecl3<KSeqSort<E>, KSeqSort<E>, KSeqSort<E>, KSeqSort<E>>(
    ctx, "seq.replace_all", sort, sort, sort, sort
) {
    override fun KContext.apply(
        arg0: KExpr<KSeqSort<E>>,
        arg1: KExpr<KSeqSort<E>>,
        arg2: KExpr<KSeqSort<E>>
    ): KApp<KSeqSort<E>, *> = mkSeqReplaceAllNoSimplify(arg0, arg1, arg2)

    override fun <R> accept(visitor: KDeclVisitor<R>): R = visitor.visit(this)
}
