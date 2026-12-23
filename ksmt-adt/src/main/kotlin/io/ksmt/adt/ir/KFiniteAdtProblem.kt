package io.ksmt.adt.ir

import io.ksmt.KContext
import io.ksmt.expr.KApp
import io.ksmt.expr.KExpr
import io.ksmt.sort.KBoolSort
import java.util.Collections

internal enum class KRootRole { ASSERTION, TRACKED, ASSUMPTION }

internal data class KAdtRoot(val id: Int, val role: KRootRole, val formula: KExpr<KBoolSort>)

/** A post-order view of the shared KSMT application DAG, independent of any encoding. */
internal class KFiniteAdtProblem private constructor(
    val ctx: KContext,
    val roots: List<KAdtRoot>,
    val terms: List<KApp<*, *>>
) {
    companion object {
        fun normalize(
            ctx: KContext,
            assertions: List<KExpr<KBoolSort>>,
            tracked: List<KExpr<KBoolSort>> = emptyList(),
            assumptions: List<KExpr<KBoolSort>> = emptyList()
        ): KFiniteAdtProblem? {
            val roots = roots(ctx, assertions, tracked, assumptions)
            val terms = linkedSetOf<KApp<*, *>>()
            val stack = ArrayDeque<KExpr<*>>()
            roots.asReversed().forEach { stack.addLast(it.formula) }
            while (stack.isNotEmpty()) {
                val term = stack.removeLast() as? KApp<*, *> ?: return null
                if (term in terms) continue
                if (term.args.all { it in terms }) {
                    terms.add(term)
                } else {
                    stack.addLast(term)
                    stack.addAll(term.args.asReversed().filterNot { it in terms })
                }
            }
            return KFiniteAdtProblem(
                ctx, Collections.unmodifiableList(roots), Collections.unmodifiableList(terms.toList())
            )
        }

        /** A problem without ADT terms, which may contain non-ground formulas. */
        fun core(
            ctx: KContext,
            assertions: List<KExpr<KBoolSort>>,
            tracked: List<KExpr<KBoolSort>>,
            assumptions: List<KExpr<KBoolSort>>
        ): KFiniteAdtProblem = KFiniteAdtProblem(
            ctx, Collections.unmodifiableList(roots(ctx, assertions, tracked, assumptions)), emptyList()
        )

        private fun roots(
            ctx: KContext,
            assertions: List<KExpr<KBoolSort>>,
            tracked: List<KExpr<KBoolSort>>,
            assumptions: List<KExpr<KBoolSort>>
        ): List<KAdtRoot> {
            val roots = arrayListOf<KAdtRoot>()
            fun append(role: KRootRole, formulas: List<KExpr<KBoolSort>>) {
                formulas.forEach {
                    require(it.ctx === ctx)
                    roots.add(KAdtRoot(roots.size, role, it))
                }
            }
            append(KRootRole.ASSERTION, assertions)
            append(KRootRole.TRACKED, tracked)
            append(KRootRole.ASSUMPTION, assumptions)
            return roots
        }
    }
}
