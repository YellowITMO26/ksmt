package io.ksmt.adt.refutation

import io.ksmt.KContext
import io.ksmt.adt.cegar.KAdtAxiomGenerator
import io.ksmt.adt.cegar.KAdtLemma
import io.ksmt.adt.model.KAdtModel
import io.ksmt.adt.transform.KAdtToCoreTransformer
import io.ksmt.decl.KDecl
import io.ksmt.expr.KAdtConstructorApp
import io.ksmt.expr.KAdtSelectorApp
import io.ksmt.expr.KApp
import io.ksmt.expr.KExpr
import io.ksmt.expr.KFunctionApp
import io.ksmt.expr.transformer.KNonRecursiveTransformer
import io.ksmt.solver.KModel
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.uncheckedCast

/**
 * Distinct backend values may denote the same ADT value, so a function that is
 * congruent in the backend model may be not congruent in the reconstructed one.
 */
internal class KAdtCongruenceRefuter(
    private val generator: KAdtAxiomGenerator,
    private val maxValues: Int
) : KAdtModelRefuter {
    override fun refute(candidate: KAdtCandidate): List<KAdtLemma>? = when (candidate.verdict) {
        is KAdtVerdict.Satisfied, is KAdtVerdict.Violated ->
            CongruenceCheck(generator.ctx, generator.lowering, generator, candidate.model, maxValues)
                .conflictLemmas(candidate.formulas)
        else -> emptyList()
    }
}

private class CongruenceCheck(
    private val ctx: KContext,
    private val transformer: KAdtToCoreTransformer,
    private val generator: KAdtAxiomGenerator,
    private val base: KModel,
    private val maxValues: Int
) {
    private val model = KAdtModel(ctx, base, transformer, maxValues)

    fun conflictLemmas(formulas: List<KExpr<KBoolSort>>): List<KAdtLemma>? {
        val collector = ApplicationCollector()
        formulas.forEach { collector.apply(it) }

        val lemmas = linkedSetOf<KAdtLemma>()
        var hasConflict = false
        for (applications in collector.applications.values) {
            if (applications.size < 2) continue
            val representatives = hashMapOf<List<KExpr<*>>, Pair<KApp<*, *>, KExpr<*>>>()
            for (application in applications) {
                val args = application.args.map { model.tryEval(it, isComplete = false) ?: return null }
                val value = valueOf(application) ?: return null
                val (other, otherValue) = representatives.getOrPut(args) { application to value }
                if (value == otherValue) continue
                hasConflict = true
                other.args.zip(application.args).forEach { (lhs, rhs) ->
                    merge(lhs.uncheckedCast(), rhs.uncheckedCast(), lemmas)
                }
            }
        }
        return lemmas.toList().takeUnless { hasConflict && it.isEmpty() }
    }

    private fun valueOf(application: KApp<*, *>): KExpr<*>? {
        val expr: KExpr<KSort> = application.uncheckedCast()
        return if (isLowered(expr)) model.tryEval(expr, isComplete = false) else baseValue(expr)
    }

    private fun isLowered(expr: KExpr<KSort>): Boolean = transformer.lower(expr).sort != expr.sort

    private fun baseValue(expr: KExpr<KSort>): KExpr<KSort> = base.eval(transformer.lower(expr), isComplete = true)

    private fun merge(lhs: KExpr<KSort>, rhs: KExpr<KSort>, lemmas: MutableSet<KAdtLemma>) {
        var remaining = maxValues
        val pending = arrayListOf(lhs to rhs)
        while (pending.isNotEmpty() && remaining-- > 0) {
            val (left, right) = pending.removeAt(pending.lastIndex)
            if (left.sort is KAdtSort && baseValue(left) != baseValue(right)) {
                pending += mergeFields(left.uncheckedCast(), right.uncheckedCast(), lemmas)
            }
        }
    }

    private fun mergeFields(
        lhs: KExpr<KAdtSort>,
        rhs: KExpr<KAdtSort>,
        lemmas: MutableSet<KAdtLemma>
    ): List<Pair<KExpr<KSort>, KExpr<KSort>>> {
        lemmas += generator.definitionLemmas(lhs)
        lemmas += generator.definitionLemmas(rhs)
        val value = model.tryEval(lhs, isComplete = false) as? KAdtConstructorApp ?: return emptyList()
        return value.decl.selectors.map { selector ->
            val lhsField: KExpr<KSort> = ctx.mkAdtSelectorAppNoSimplify(selector, lhs).uncheckedCast()
            val rhsField: KExpr<KSort> = ctx.mkAdtSelectorAppNoSimplify(selector, rhs).uncheckedCast()
            lhsField to rhsField
        }
    }

    private inner class ApplicationCollector : KNonRecursiveTransformer(ctx) {
        val applications = linkedMapOf<KDecl<*>, MutableSet<KApp<*, *>>>()

        override fun <T : KSort> transform(expr: KFunctionApp<T>): KExpr<T> {
            register(expr)
            return super.transform(expr)
        }

        override fun <T : KSort> transform(expr: KAdtSelectorApp<T>): KExpr<T> {
            register(expr)
            return super.transform(expr)
        }

        private fun register(expr: KApp<*, *>) {
            if (expr.args.any { isLowered(it.uncheckedCast()) }) {
                applications.getOrPut(expr.decl) { linkedSetOf() } += expr
            }
        }
    }
}
