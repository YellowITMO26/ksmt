package io.ksmt.adt.encoding

import io.ksmt.KContext
import io.ksmt.adt.cegar.KAdtAxiomGenerator
import io.ksmt.adt.cegar.KAdtLemma
import io.ksmt.adt.ir.KFiniteAdtProblem
import io.ksmt.adt.refutation.KAdtReconstructedModelValidator
import io.ksmt.adt.transform.KAdtAnalyzer
import io.ksmt.adt.transform.KAdtToCoreTransformer
import io.ksmt.expr.KAdtConstructorApp
import io.ksmt.expr.KAdtSelectorApp
import io.ksmt.expr.KAdtTesterApp
import io.ksmt.expr.KAdtUpdateFieldApp
import io.ksmt.expr.KApp
import io.ksmt.expr.KArraySelectBase
import io.ksmt.expr.KConst
import io.ksmt.expr.KExpr
import io.ksmt.expr.KFunctionApp
import io.ksmt.expr.transformer.KNonRecursiveTransformer
import io.ksmt.solver.KAdtSolverOptions
import io.ksmt.solver.KTheory
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.KExprTheoryRequirement
import io.ksmt.utils.uncheckedCast

internal class KGroundEufAdtStrategy(
    private val maxValues: Int = KAdtSolverOptions.DEFAULT_MAX_ADT_VALUES.toInt()
) : KAdtEncodingStrategy {
    private val finiteLeafTheories = setOf(KTheory.DT, KTheory.BV, KTheory.UF)

    override fun encode(problem: KFiniteAdtProblem, cancelled: () -> Boolean): KAdtEncodingResult {
        val ctx = problem.ctx
        val transformer = KAdtToCoreTransformer(ctx)
        val budget = EncodingBudget()
        val constraints = arrayListOf<Formula>()

        val flatten = FlattenUfArgs(transformer, budget)
        val roots = problem.roots.map { root -> root to flatten.apply(root.formula) }
        constraints += flatten.constraints.map { transformer.lower(it) }

        var hasAdt = false
        for ((_, formula) in roots) {
            if (cancelled()) return KAdtEncodingResult.NotApplicable
            val collector = GroundAdtCollector(ctx)
            collector.apply(formula)
            val observations = collector.observations
            if (observations.values.isEmpty()) continue
            hasAdt = true
            budget.charge(observations.values.size.toLong())
            val requirements = KExprTheoryRequirement(ctx).also { it.apply(formula) }
            val recursive = KAdtAnalyzer().analyzeSorts(observations.values.map { it.sort }).isRecursive
            if (!recursive && requirements.usedTheories.all { it in finiteLeafTheories }) {
                constraints += KFiniteAdtEncoding(ctx, transformer).encode(observations.values)
            } else {
                val generator = KAdtAxiomGenerator(ctx, transformer)
                constraints += eagerLemmas(observations, generator, budget, cancelled)
                    .map { it.loweredExpr }
            }
        }
        if (!hasAdt) return KAdtEncodingResult.NotApplicable

        return KAdtEncodingResult.Ground(
            constraints,
            roots.associate { (root, formula) -> root.id to transformer.lower(formula) },
            KAdtReconstructedModelValidator(ctx, transformer, maxValues)
        )
    }

    private class FlattenUfArgs(
        private val transformer: KAdtToCoreTransformer,
        private val budget: EncodingBudget
    ) : KNonRecursiveTransformer(transformer.ctx) {
        val constraints = arrayListOf<Formula>()
        private val flattened = hashMapOf<KExpr<KSort>, KExpr<KSort>>()

        override fun <T : KSort> transform(expr: KFunctionApp<T>): KExpr<T> =
            transformExprAfterTransformedDefault(expr, expr.args, ::transformApp) { args ->
                val flat = args.map(::flattenArgument)
                if (flat == args) expr else expr.decl.apply(flat)
            }

        private fun flattenArgument(arg: KExpr<KSort>): KExpr<KSort> {
            if (arg is KConst<*> || arg.sort !is KAdtSort) return arg
            flattened[arg]?.let { return it }
            budget.charge(1L)
            val fresh = ctx.mkFreshConst("flat", arg.sort)
            transformer.declLowering.markInternal(fresh.decl)
            constraints += ctx.mkEq<KSort>(fresh, arg)
            flattened[arg] = fresh
            return fresh
        }
    }

    private fun eagerLemmas(
        observations: GroundObservations,
        generator: KAdtAxiomGenerator,
        budget: EncodingBudget,
        cancelled: () -> Boolean
    ): List<KAdtLemma> {
        val lemmas = arrayListOf<KAdtLemma>()
        val values = observations.values.asSequence().takeWhile { !cancelled() }
        values.filter { it !is KAdtConstructorApp }.flatMapTo(lemmas, generator::saturationLemmas)
        observations.constructors.flatMapTo(lemmas, generator::groundConstructorLemmas)
        values.mapNotNullTo(lemmas) { arrayAcyclicity(it, generator) }
        observations.updates.forEach { update ->
            generator.updateFieldSelector(update.decl, update.value, update.fieldValue)?.let { lemmas += it }
            generator.updateFieldPreserve(update.decl, update.value, update.fieldValue)?.let { lemmas += it }
        }
        lemmas += constructorPairLemmas(observations.constructors.toList(), generator, budget, cancelled)
        return lemmas
    }

    private fun arrayAcyclicity(value: KExpr<KAdtSort>, generator: KAdtAxiomGenerator): KAdtLemma? {
        val select = value as? KArraySelectBase<*, *> ?: return null
        val field = select.array as? KAdtSelectorApp<*> ?: return null
        if (field.value.sort != value.sort) return null
        val constructor = value.sort.constructors[field.decl.constructorIndex]
        return generator.guardedOccursCheck(constructor, field.value.uncheckedCast(), value)
    }

    private fun constructorPairLemmas(
        constructors: List<KAdtConstructorApp>,
        generator: KAdtAxiomGenerator,
        budget: EncodingBudget,
        cancelled: () -> Boolean
    ): List<KAdtLemma> {
        budget.pairs(constructors.size)
        val lemmas = arrayListOf<KAdtLemma>()
        for ((i, constructor) in constructors.withIndex()) {
            if (cancelled()) break
            constructors.subList(i + 1, constructors.size)
                .filter { it.sort == constructor.sort }
                .flatMapTo(lemmas) { generator.groundLemmas(constructor, it) }
        }
        return lemmas
    }

    private class GroundObservations {
        val values = linkedSetOf<KExpr<KAdtSort>>()
        val constructors = linkedSetOf<KAdtConstructorApp>()
        val updates = linkedSetOf<KAdtUpdateFieldApp<*>>()
    }

    private class GroundAdtCollector(ctx: KContext) : KNonRecursiveTransformer(ctx) {
        val observations = GroundObservations()

        override fun <T : KSort, A : KSort> transformApp(expr: KApp<T, A>): KExpr<T> {
            register(expr)
            return super.transformApp(expr)
        }

        override fun transform(expr: KAdtConstructorApp): KExpr<KAdtSort> {
            register(expr)
            observations.constructors += expr
            return super.transform(expr)
        }

        override fun <T : KSort> transform(expr: KAdtSelectorApp<T>): KExpr<T> {
            register(expr.value)
            register(expr)
            return super.transform(expr)
        }

        override fun transform(expr: KAdtTesterApp): KExpr<KBoolSort> {
            register(expr.value)
            return super.transform(expr)
        }

        override fun <T : KSort> transform(expr: KAdtUpdateFieldApp<T>): KExpr<KAdtSort> {
            register(expr)
            observations.updates += expr
            return super.transform(expr)
        }

        private fun register(expr: KExpr<*>) {
            if (expr.sort is KAdtSort) {
                val adtExpr: KExpr<KAdtSort> = expr.uncheckedCast()
                observations.values += adtExpr
            }
        }
    }
}
