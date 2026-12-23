package io.ksmt.adt.cegar

import io.ksmt.KContext
import io.ksmt.adt.transform.KAdtToCoreTransformer
import io.ksmt.decl.KAdtCtorDecl
import io.ksmt.decl.KAdtUpdateFieldDecl
import io.ksmt.expr.KAdtConstructorApp
import io.ksmt.expr.KExpr
import io.ksmt.expr.rewrite.simplify.KExprSimplifier
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.uncheckedCast

internal class KAdtAxiomGenerator(
    val ctx: KContext,
    val lowering: KAdtToCoreTransformer = KAdtToCoreTransformer(ctx)
) {
    private val simplifier = KExprSimplifier(ctx)

    fun exhaustiveness(value: KExpr<KAdtSort>): KAdtLemma? {
        if (value is KAdtConstructorApp) return null

        val testers = value.sort.constructors.map { tester(it, value) }
        return mkLemma(KAdtLemmaKind.Exhaustiveness, ctx.mkOrNoSimplify(testers))
    }

    fun constructorSplits(value: KExpr<KAdtSort>): List<KAdtLemma> {
        if (value is KAdtConstructorApp) return emptyList()

        return value.sort.constructors.mapNotNull { constructor ->
            val split = ctx.mkImpliesNoSimplify(
                tester(constructor, value),
                eq(value, constructorInstance(constructor, value))
            )
            mkLemma(KAdtLemmaKind.ConstructorSplit, split)
        }
    }

    fun groundConstructorLemmas(value: KAdtConstructorApp): List<KAdtLemma> {
        val constructors = value.sort.constructors
        val lemmas = arrayListOf<KAdtLemma>()

        constructors.forEachIndexed { index, constructor ->
            val testerApp = tester(constructor, value)
            val lemma = if (index == value.decl.constructorIndex) testerApp else ctx.mkNotNoSimplify(testerApp)
            mkLemma(KAdtLemmaKind.GroundConstructor, lemma)?.let { lemmas += it }
        }

        value.decl.selectors.forEachIndexed { fieldIndex, selector ->
            val selectorApp = ctx.mkAdtSelectorAppNoSimplify(selector, value)
            mkLemma(KAdtLemmaKind.GroundConstructor, eq(selectorApp, value.args[fieldIndex]))
                ?.let { lemmas += it }
        }

        return lemmas
    }

    fun testerDisjointness(value: KExpr<KAdtSort>): List<KAdtLemma> {
        if (value is KAdtConstructorApp) return emptyList()

        val constructors = value.sort.constructors
        val lemmas = arrayListOf<KAdtLemma>()

        for (i in constructors.indices) {
            for (j in i + 1 until constructors.size) {
                val bothTesters = ctx.mkAndNoSimplify(tester(constructors[i], value), tester(constructors[j], value))
                mkLemma(KAdtLemmaKind.TesterDisjointness, ctx.mkNotNoSimplify(bothTesters))?.let { lemmas += it }
            }
        }

        return lemmas
    }

    fun injectivity(lhs: KExpr<KAdtSort>, rhs: KExpr<KAdtSort>): KAdtLemma? {
        val lhsConstructor = lhs as? KAdtConstructorApp ?: return null
        val rhsConstructor = rhs as? KAdtConstructorApp ?: return null
        if (lhsConstructor.decl != rhsConstructor.decl) return null
        if (lhsConstructor.args.isEmpty()) return null

        val argsEq = lhsConstructor.args.zip(rhsConstructor.args).map { (lhsArg, rhsArg) -> eq(lhsArg, rhsArg) }
        return mkLemma(
            KAdtLemmaKind.Injectivity,
            ctx.mkImpliesNoSimplify(eq(lhsConstructor, rhsConstructor), ctx.mkAndNoSimplify(argsEq))
        )
    }

    fun constructorClash(lhs: KExpr<KAdtSort>, rhs: KExpr<KAdtSort>): KAdtLemma? {
        val lhsConstructor = lhs as? KAdtConstructorApp ?: return null
        val rhsConstructor = rhs as? KAdtConstructorApp ?: return null
        if (lhsConstructor.decl == rhsConstructor.decl) return null

        return mkLemma(KAdtLemmaKind.ConstructorClash, ctx.mkNotNoSimplify(eq(lhsConstructor, rhsConstructor)))
    }

    fun updateFieldSelector(
        updater: KAdtUpdateFieldDecl<*>,
        value: KExpr<KAdtSort>,
        fieldValue: KExpr<*>
    ): KAdtLemma? {
        val updated = updateField(updater, value, fieldValue)
        val constructor = ctx.mkAdtConstructorDecl(updater.adtSort, updater.constructorIndex)
        val fields = constructor.selectors.mapIndexed { index, selector ->
            if (index == updater.fieldIndex) fieldValue else ctx.mkAdtSelectorAppNoSimplify(selector, value)
        }
        val projections = constructor.selectors.mapIndexed { index, selector ->
            eq(ctx.mkAdtSelectorAppNoSimplify(selector, updated), fields[index])
        }
        val rebuilt = ctx.mkAdtConstructorAppNoSimplify(constructor, fields)
        val lemma = ctx.mkImpliesNoSimplify(
            tester(constructor, value),
            ctx.mkAndNoSimplify(projections + tester(constructor, updated) + eq(updated, rebuilt))
        )
        return mkLemma(KAdtLemmaKind.UpdateField, lemma)
    }

    fun updateFieldPreserve(
        updater: KAdtUpdateFieldDecl<*>,
        value: KExpr<KAdtSort>,
        fieldValue: KExpr<*>
    ): KAdtLemma? {
        val updated = updateField(updater, value, fieldValue)
        val constructor = ctx.mkAdtConstructorDecl(updater.adtSort, updater.constructorIndex)
        val foreignConstructor = ctx.mkNotNoSimplify(tester(constructor, value))
        val lemma = ctx.mkImpliesNoSimplify(foreignConstructor, eq(updated, value))
        return mkLemma(KAdtLemmaKind.UpdateField, lemma)
    }

    /**
     * Guarded ground acyclicity for recursion through array fields:
     * if [value] is built with [constructor], then a value read from its array field
     * cannot be [value] itself (finite datatype terms do not contain themselves).
     */
    fun guardedOccursCheck(
        constructor: KAdtCtorDecl,
        value: KExpr<KAdtSort>,
        subterm: KExpr<KAdtSort>
    ): KAdtLemma? {
        val lemma = ctx.mkImpliesNoSimplify(
            tester(constructor, value),
            ctx.mkNotNoSimplify(eq(value, subterm))
        )
        return mkLemma(KAdtLemmaKind.Acyclicity, lemma)
    }

    fun lemmasFor(value: KExpr<KAdtSort>): List<KAdtLemma> {
        val lemmas = arrayListOf<KAdtLemma>()
        exhaustiveness(value)?.let { lemmas += it }
        lemmas += constructorSplits(value)
        lemmas += testerDisjointness(value)
        return lemmas
    }

    fun definitionLemmas(value: KExpr<KAdtSort>): List<KAdtLemma> =
        if (value is KAdtConstructorApp) groundConstructorLemmas(value) else lemmasFor(value)

    /** Lemmas for [value] and its direct ADT selectors, which otherwise are discovered one per refinement round. */
    fun saturationLemmas(value: KExpr<KAdtSort>): List<KAdtLemma> {
        val lemmas = definitionLemmas(value)
        if (value is KAdtConstructorApp) return lemmas
        return lemmas + value.sort.constructors.flatMap { it.selectors }
            .filter { it.sort is KAdtSort }
            .flatMap { lemmasFor(ctx.mkAdtSelectorAppNoSimplify(it, value).uncheckedCast()) }
    }

    fun groundLemmas(lhs: KExpr<KAdtSort>, rhs: KExpr<KAdtSort>): List<KAdtLemma> =
        listOfNotNull(injectivity(lhs, rhs), constructorClash(lhs, rhs))

    private fun mkLemma(
        kind: KAdtLemmaKind,
        expr: KExpr<KBoolSort>
    ): KAdtLemma? {
        val lowered = simplifier.apply(lowering.lower(expr))
        if (lowered == ctx.trueExpr) return null
        check(lowered != ctx.falseExpr) { "generated lemma is not a valid ADT consequence: $expr" }
        return KAdtLemma(expr, lowered, kind)
    }

    private fun tester(constructor: KAdtCtorDecl, value: KExpr<KAdtSort>): KExpr<KBoolSort> =
        ctx.mkAdtTesterAppNoSimplify(constructor.tester, value)

    private fun constructorInstance(constructor: KAdtCtorDecl, value: KExpr<KAdtSort>): KExpr<KAdtSort> =
        ctx.mkAdtConstructorAppNoSimplify(
            constructor,
            constructor.selectors.map { ctx.mkAdtSelectorAppNoSimplify(it, value) }
        )

    private fun updateField(
        updater: KAdtUpdateFieldDecl<*>,
        value: KExpr<KAdtSort>,
        fieldValue: KExpr<*>
    ): KExpr<KAdtSort> {
        val typedUpdater: KAdtUpdateFieldDecl<KSort> = updater.uncheckedCast()
        val typedFieldValue: KExpr<KSort> = fieldValue.uncheckedCast()
        return ctx.mkAdtUpdateFieldAppNoSimplify(typedUpdater, value, typedFieldValue)
    }

    private fun eq(lhs: KExpr<*>, rhs: KExpr<*>): KExpr<KBoolSort> {
        val lhsSort: KExpr<KSort> = lhs.uncheckedCast()
        val rhsSort: KExpr<KSort> = rhs.uncheckedCast()
        return ctx.mkEqNoSimplify(lhsSort, rhsSort)
    }
}
