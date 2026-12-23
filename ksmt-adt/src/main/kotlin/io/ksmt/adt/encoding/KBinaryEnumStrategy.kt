package io.ksmt.adt.encoding

import io.ksmt.KContext
import io.ksmt.adt.ir.KFiniteAdtProblem
import io.ksmt.adt.ir.KRootRole
import io.ksmt.expr.KAdtConstructorApp
import io.ksmt.expr.KAdtTesterApp
import io.ksmt.expr.KAndExpr
import io.ksmt.expr.KApp
import io.ksmt.expr.KBitVecValue
import io.ksmt.expr.KConst
import io.ksmt.expr.KDistinctExpr
import io.ksmt.expr.KEqExpr
import io.ksmt.expr.KExpr
import io.ksmt.expr.KFalse
import io.ksmt.expr.KImpliesExpr
import io.ksmt.expr.KIteExpr
import io.ksmt.expr.KNotExpr
import io.ksmt.expr.KOrExpr
import io.ksmt.expr.KTrue
import io.ksmt.expr.KXorExpr
import io.ksmt.solver.KModel
import io.ksmt.solver.model.KFuncInterpVarsFree
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KBvSort
import io.ksmt.sort.KSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.uncheckedCast

internal class KBinaryEnumStrategy : KAdtEncodingStrategy {
    override fun encode(problem: KFiniteAdtProblem, cancelled: () -> Boolean): KAdtEncodingResult =
        Translation(problem.ctx, cancelled).run(problem)

    private class Translation(private val ctx: KContext, private val cancelled: () -> Boolean) {
        private val translated = hashMapOf<KExpr<*>, KExpr<KSort>>()
        private val variables = linkedMapOf<KConst<*>, KExpr<KSort>>()
        private val guards = arrayListOf<Formula>()

        fun run(problem: KFiniteAdtProblem): KAdtEncodingResult {
            for (term in problem.terms) {
                val sort = term.sort
                if (sort is KAdtSort && sort.constructors.any { it.argSorts.isNotEmpty() }) {
                    return KAdtEncodingResult.NotApplicable
                }
                translated[term] = translate(term)?.uncheckedCast() ?: return KAdtEncodingResult.NotApplicable
            }
            val roots = problem.roots.associate {
                it.id to translated.getValue(it.formula).uncheckedCast<KExpr<*>, Formula>()
            }
            // Guards are asserted unconditionally, so only permanent assertions may
            // justify a cardinality conflict independent of the core markers.
            val mandatory = problem.roots.filter { it.role == KRootRole.ASSERTION }.map { it.formula }
            val hasConflict = KEnumCardinalityConflict(cancelled).detect(mandatory)
            val constraints = if (hasConflict) listOf(ctx.falseExpr) else guards
            return KAdtEncodingResult.Encoded(constraints, roots) { base -> decode(base)?.let { KAdtModelParts(it) } }
        }

        private fun decode(base: KModel): List<KFuncInterpVarsFree<KSort>>? = variables.map { (term, variable) ->
            val sort = term.sort
            val value = base.eval(variable, isComplete = true)
            val result = if (sort is KAdtSort) {
                val index = (value as? KBitVecValue<*>)?.stringValue?.toIntOrNull(2) ?: return null
                ctx.mkAdtConstructorApp(sort.constructors.getOrNull(index) ?: return null, emptyList())
            } else {
                value
            }
            KFuncInterpVarsFree(term.decl.uncheckedCast(), emptyList(), result.uncheckedCast())
        }

        private fun translate(term: KApp<*, *>): KExpr<*>? {
            val args = term.args.map { translated.getValue(it) }
            val sort = term.sort
            return when (term) {
                is KTrue, is KFalse -> term
                is KConst<*> -> when (sort) {
                    is KAdtSort -> tag(sort.constructors.size)
                    is KBoolSort -> term
                    else -> null
                }?.also { variables[term] = it.uncheckedCast() }
                is KAdtConstructorApp -> literal(term.sort, term.decl.constructorIndex)
                is KAdtTesterApp ->
                    ctx.mkEq(args.single(), literal(term.value.sort, term.decl.constructorIndex).uncheckedCast())
                is KEqExpr<*> -> ctx.mkEq(args.first(), args.last())
                is KDistinctExpr<*> -> ctx.mkDistinct(args)
                is KIteExpr<*> -> ctx.mkIte(args[0].uncheckedCast(), args[1], args[2])
                is KAndExpr, is KOrExpr, is KNotExpr, is KXorExpr, is KImpliesExpr -> term.decl.apply(args)
                else -> null
            }
        }

        private fun tag(count: Int): KExpr<KBvSort> {
            val tag = ctx.mkFreshConst("tag", ctx.mkBvSort(enumTagWidth(count)))
            enumTagRangeGuard(ctx, tag, count)?.let { guards += it }
            return tag
        }

        private fun literal(sort: KAdtSort, index: Int): KExpr<KBvSort> =
            ctx.mkBv(index, enumTagWidth(sort.constructors.size))
    }
}
