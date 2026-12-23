package io.ksmt.adt.model

import io.ksmt.KContext
import io.ksmt.adt.transform.KAdtLoweredDeclInfo
import io.ksmt.adt.transform.KAdtToCoreTransformer
import io.ksmt.decl.KAdtSelectorDecl
import io.ksmt.decl.KDecl
import io.ksmt.expr.KExpr
import io.ksmt.expr.KUninterpretedSortValue
import io.ksmt.solver.KModel
import io.ksmt.solver.model.KFuncInterp
import io.ksmt.solver.model.KFuncInterpEntryVarsFree
import io.ksmt.solver.model.KFuncInterpEntryWithVars
import io.ksmt.solver.model.KFuncInterpVarsFree
import io.ksmt.solver.model.KFuncInterpWithVars
import io.ksmt.sort.KSort
import io.ksmt.sort.KUninterpretedSort
import io.ksmt.utils.uncheckedCast
import io.ksmt.utils.mkFreshConstDecl

interface KAdtSelectorModel : KModel {
    fun selectorInterpretations(): List<KFuncInterp<*>>
}

internal class KAdtModel(
    private val ctx: KContext,
    private val base: KModel,
    private val transformer: KAdtToCoreTransformer,
    private val maxValues: Int,
    private val observations: MutableMap<KAdtSelectorDecl<*>, MutableMap<KExpr<*>, KExpr<*>>> =
        linkedMapOf()
) : KAdtSelectorModel {
    private val reconstructor = KAdtModelReconstructor(ctx, transformer, base, maxValues)
    private val completeEvaluator by lazy { KAdtModelEvaluator(ctx, this, transformer, base, reconstructor, true) }
    private val partialEvaluator by lazy { KAdtModelEvaluator(ctx, this, transformer, base, reconstructor, false) }
    private val loweredUis = transformer.loweredSorts.values.toSet()

    internal fun recordSelector(decl: KAdtSelectorDecl<*>, argument: KExpr<*>, value: KExpr<*>) {
        observations.getOrPut(decl) { linkedMapOf() }.putIfAbsent(argument, value)
    }

    override fun selectorInterpretations(): List<KFuncInterp<*>> = observations.map { (decl, entries) ->
        KFuncInterpVarsFree<KSort>(
            decl.uncheckedCast(),
            entries.map { (arg, result) -> KFuncInterpEntryVarsFree.create(listOf(arg), result.uncheckedCast()) },
            null
        )
    }

    override val declarations: Set<KDecl<*>> by lazy {
        base.declarations.mapNotNullTo(hashSetOf()) { decl ->
            val lowering = transformer.declLowering
            if (lowering.isInternal(decl)) return@mapNotNullTo null
            when (val info = transformer.infoOf(decl)) {
                null -> decl
                is KAdtLoweredDeclInfo.Plain -> info.originalDecl.takeUnless(lowering::isInternal)
                else -> null
            }
        }
    }
    override val uninterpretedSorts: Set<KUninterpretedSort>
        get() = base.uninterpretedSorts.filterTo(hashSetOf()) { it !in loweredUis }

    val reconstructionFailureReason: String get() = reconstructor.failureReason

    internal fun <T : KSort> tryEval(expr: KExpr<T>, isComplete: Boolean): KExpr<T>? {
        val evaluator = if (isComplete) completeEvaluator else partialEvaluator
        evaluator.reset()
        val result = evaluator.eval(expr)
        return if (evaluator.failed) null else result
    }

    override fun <T : KSort> eval(expr: KExpr<T>, isComplete: Boolean): KExpr<T> =
        tryEval(expr, isComplete) ?: error("ADT model value cannot be reconstructed: $expr")

    override fun <T : KSort> interpretation(decl: KDecl<T>): KFuncInterp<T>? {
        if (transformer.infoOf(decl) != null) return null
        val lowered = transformer.declLowering.lower(decl)
        val interp = base.interpretation(lowered) ?: return null
        return when (interp) {
            is KFuncInterpVarsFree<*> -> KFuncInterpVarsFree(
                decl,
                interp.entries.map { entry ->
                    KFuncInterpEntryVarsFree.create(
                        decl.argSorts.zip(entry.args).map { (s, a) ->
                            reconstructor.reconstruct(s, a) ?: return null
                        },
                        reconstructor.reconstruct(decl.sort, entry.value) ?: return null
                    )
                },
                interp.default?.let { reconstructDefault(decl, it) ?: return null }
            )
            is KFuncInterpWithVars<*> -> {
                val vars = decl.argSorts.map { it.mkFreshConstDecl("x") }
                val substitutions = hashMapOf<KExpr<*>, KExpr<*>>()
                interp.vars.zip(vars).forEach { (loweredVar, original) ->
                    substitutions[loweredVar.apply(emptyList())] = original.apply(emptyList())
                }
                KFuncInterpWithVars(
                    decl, vars,
                    interp.entries.map { entry ->
                        KFuncInterpEntryWithVars.create(
                            decl.argSorts.zip(entry.args).map { (s, a) ->
                                reconstructor.reconstruct(s, a, substitutions) ?: return null
                            },
                            reconstructor.reconstruct(decl.sort, entry.value, substitutions) ?: return null
                        )
                    },
                    interp.default?.let { reconstructor.reconstruct(decl.sort, it, substitutions) ?: return null }
                )
            }
        }
    }

    // The value of a constant is constrained by the formulas, unlike an unread function default.
    private fun <T : KSort> reconstructDefault(decl: KDecl<T>, default: KExpr<*>): KExpr<T>? =
        if (decl.argSorts.isEmpty()) {
            reconstructor.reconstruct(decl.sort, default)
        } else {
            reconstructor.reconstructDefault(decl.sort, default)
        }

    override fun uninterpretedSortUniverse(sort: KUninterpretedSort): Set<KUninterpretedSortValue>? =
        if (sort in loweredUis) null else base.uninterpretedSortUniverse(sort)

    /**
     * Detaches the underlying solver model and wraps the independent copy.
     * Observed selector interpretations are part of the public model value, so
     * they are copied into the detached instance (RPC export relies on them).
     */
    override fun detach(): KModel = KAdtModel(
        ctx,
        base.detach(),
        transformer,
        maxValues,
        linkedMapOf<KAdtSelectorDecl<*>, MutableMap<KExpr<*>, KExpr<*>>>().also { copy ->
            observations.forEach { (decl, entries) ->
                copy[decl] = linkedMapOf<KExpr<*>, KExpr<*>>().also { it.putAll(entries) }
            }
        }
    )

    override fun close() = base.close()
}
