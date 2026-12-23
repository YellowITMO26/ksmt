package io.ksmt.adt.encoding

import io.ksmt.expr.KAndExpr
import io.ksmt.expr.KDistinctExpr
import io.ksmt.expr.KEqExpr
import io.ksmt.expr.KExpr
import io.ksmt.expr.KNotExpr
import io.ksmt.sort.adt.KAdtSort

/** Only positive conjuncts of permanent assertions are unconditional assumptions. */
internal class KEnumCardinalityConflict(private val cancelled: () -> Boolean) {
    private val graphs = hashMapOf<KAdtSort, Graph>()
    private val visited = hashSetOf<KExpr<*>>()

    fun detect(formulas: List<KExpr<*>>): Boolean {
        if (formulas.any(::collect)) return true
        return graphs.any { (sort, graph) -> graph.exceeds(sort.constructors.size) }
    }

    private fun collect(formula: KExpr<*>): Boolean {
        val pending = arrayListOf(formula)
        while (pending.isNotEmpty() && !cancelled()) {
            val term = pending.removeAt(pending.lastIndex)
            if (!visited.add(term)) continue
            if (term is KAndExpr) pending.addAll(term.args) else if (exceedsCardinality(term)) return true
        }
        return false
    }

    private fun exceedsCardinality(term: KExpr<*>): Boolean {
        val args = when {
            term is KDistinctExpr<*> -> term.args
            term is KNotExpr -> (term.args.single() as? KEqExpr<*>)?.args
            else -> null
        } ?: return false
        val sort = args.firstOrNull()?.sort as? KAdtSort ?: return false
        if (args.size > sort.constructors.size) return true
        if (args.size == 2) graphs.getOrPut(sort) { Graph() }.connect(args.first(), args.last())
        return false
    }

    private inner class Graph {
        private val edges = linkedMapOf<KExpr<*>, MutableSet<KExpr<*>>>()

        fun connect(a: KExpr<*>, b: KExpr<*>) {
            if (a == b) return
            edges.getOrPut(a) { hashSetOf() }.add(b)
            edges.getOrPut(b) { hashSetOf() }.add(a)
        }

        fun exceeds(limit: Int): Boolean {
            val candidates = edges.filterValues { it.size >= limit }.keys.toMutableSet()
            val clique = arrayListOf<KExpr<*>>()
            while (candidates.size + clique.size > limit && !cancelled()) {
                val vertex = candidates.maxByOrNull { v ->
                    edges.getValue(v).count { it in candidates }
                } ?: break
                clique.add(vertex)
                if (clique.size > limit) {
                    return clique.all { a -> clique.all { b -> a == b || b in edges.getValue(a) } }
                }
                candidates.retainAll(edges.getValue(vertex))
            }
            return false
        }
    }
}
