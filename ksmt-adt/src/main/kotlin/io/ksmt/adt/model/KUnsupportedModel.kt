package io.ksmt.adt.model

import io.ksmt.decl.KDecl
import io.ksmt.expr.KExpr
import io.ksmt.expr.KUninterpretedSortValue
import io.ksmt.solver.KModel
import io.ksmt.solver.KSolverUnsupportedFeatureException
import io.ksmt.solver.model.KFuncInterp
import io.ksmt.sort.KSort
import io.ksmt.sort.KUninterpretedSort

/** Model of a satisfiable problem for which the backend can't provide a model. */
internal class KUnsupportedModel(private val reason: KSolverUnsupportedFeatureException) : KModel {
    override val declarations: Set<KDecl<*>>
        get() = throw reason

    override val uninterpretedSorts: Set<KUninterpretedSort>
        get() = throw reason

    override fun <T : KSort> eval(expr: KExpr<T>, isComplete: Boolean): KExpr<T> = throw reason

    override fun <T : KSort> interpretation(decl: KDecl<T>): KFuncInterp<T>? = throw reason

    override fun uninterpretedSortUniverse(sort: KUninterpretedSort): Set<KUninterpretedSortValue>? = throw reason

    override fun detach(): KModel = throw reason

    override fun close() = Unit
}
