@file:Suppress("ComplexMethod", "MaxLineLength")

package io.ksmt.adt.model

import io.ksmt.KContext
import io.ksmt.adt.contract.KAdtUnknownReason
import io.ksmt.adt.transform.KAdtLoweredDeclInfo
import io.ksmt.adt.transform.KAdtToCoreTransformer
import io.ksmt.decl.KAdtUpdateFieldDecl
import io.ksmt.expr.KApp
import io.ksmt.expr.KExpr
import io.ksmt.expr.KArrayConst
import io.ksmt.expr.KArrayLambdaBase
import io.ksmt.expr.KArrayStoreBase
import io.ksmt.expr.KFunctionAsArray
import io.ksmt.expr.KIteExpr
import io.ksmt.expr.rewrite.KExprSubstitutor
import io.ksmt.solver.KModel
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KBvSort
import io.ksmt.sort.KIntSort
import io.ksmt.sort.KRealSort
import io.ksmt.sort.KSort
import io.ksmt.sort.KUninterpretedSort
import io.ksmt.sort.KArraySortBase
import io.ksmt.sort.KArraySort
import io.ksmt.sort.KArray2Sort
import io.ksmt.sort.KArray3Sort
import io.ksmt.sort.KArrayNSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.uncheckedCast
import io.ksmt.utils.mkFreshConstDecl

internal class KAdtModelReconstructor(
    private val ctx: KContext,
    private val transformer: KAdtToCoreTransformer,
    private val baseModel: KModel,
    private val maxValues: Int = 1024
) {
    private val active = hashSetOf<Pair<KAdtSort, KExpr<*>>>()
    private val cache = hashMapOf<Pair<KSort, KExpr<*>>, KExpr<*>>()
    private val sortDefaults = hashMapOf<KSort, KExpr<*>>()
    private val sortDefaultsInProgress = hashSetOf<KSort>()
    private var values = 0
    private var depth = 0

    var failureReason: String = KAdtUnknownReason.MODEL_INCOMPLETE
        private set

    private inline fun <T> budgeted(block: () -> T?): T? {
        if (depth++ == 0) {
            values = 0
            failureReason = KAdtUnknownReason.MODEL_INCOMPLETE
        }
        try {
            return block()
        } finally {
            depth--
        }
    }

    fun <T : KSort> reconstruct(sort: T, expr: KExpr<*>): KExpr<T>? = budgeted {
        reconstruct(sort, expr, emptyMap())
    }

    fun <T : KSort> reconstruct(sort: T, expr: KExpr<*>, substitutions: Map<KExpr<*>, KExpr<*>>): KExpr<T>? = budgeted {
        reconstructInternal(sort, expr, substitutions)
    }

    /**
     * A backend model may interpret a default cyclically through a recursive datatype
     * constructor. Such a default cannot be materialized, but it does not affect the
     * arguments the formulas actually read: complete it with a canonical value and
     * let the formula check decide.
     */
    fun <T : KSort> reconstructDefault(
        sort: T,
        expr: KExpr<*>,
        substitutions: Map<KExpr<*>, KExpr<*>> = emptyMap()
    ): KExpr<T>? = reconstruct(sort, expr, substitutions) ?: defaultValue(sort)?.uncheckedCast()

    private fun <T : KSort> reconstructInternal(
        sort: T,
        expr: KExpr<*>,
        substitutions: Map<KExpr<*>, KExpr<*>>
    ): KExpr<T>? {
        substitutions[expr]?.let { return it.uncheckedCast() }
        if (sort !is KAdtSort && expr.sort == sort) {
            if (substitutions.isEmpty()) return expr.uncheckedCast()
            val substitutor = KExprSubstitutor(ctx)
            substitutions.forEach { (from, to) ->
                val typedFrom: KExpr<KSort> = from.uncheckedCast()
                val typedTo: KExpr<KSort> = to.uncheckedCast()
                substitutor.substitute(typedFrom, typedTo)
            }
            return substitutor.apply(expr).uncheckedCast()
        }
        if (sort is KAdtSort) return reconstructAdt(sort, expr, substitutions)?.uncheckedCast()
        if (sort is KArraySortBase<*>) return reconstructArray(sort, expr, substitutions)?.uncheckedCast()
        return null
    }

    private fun reconstructAdt(
        sort: KAdtSort,
        expr: KExpr<*>,
        substitutions: Map<KExpr<*>, KExpr<*>>
    ): KExpr<KAdtSort>? {
        if (expr is KIteExpr<*>) {
            val condition = reconstruct(ctx.boolSort, expr.condition, substitutions) ?: return null
            val trueBranch = reconstruct(sort, expr.trueBranch, substitutions) ?: return null
            val falseBranch = reconstruct(sort, expr.falseBranch, substitutions) ?: return null
            return ctx.mkIte(condition, trueBranch, falseBranch)
        }
        val key = sort to expr
        cache[key]?.let { return it.uncheckedCast() }
        if (!active.add(key)) return null
        if (++values > maxValues) {
            active.remove(key)
            failureReason = KAdtUnknownReason.REFINEMENT_BUDGET
            return null
        }
        try {
            val app = expr as? KApp<*, *>
            val info = app?.let { transformer.infoOf(it.decl) }
            val direct = info as? KAdtLoweredDeclInfo.Constructor
            val result = when {
                direct != null -> constructor(sort, direct, app.args, substitutions) ?: return null
                info is KAdtLoweredDeclInfo.Plain && info.originalDecl.sort is KAdtSort && app.args.isNotEmpty() -> {
                    val args = info.originalDecl.argSorts.zip(app.args).map { (s, a) ->
                        reconstruct(s, a, substitutions) ?: return null
                    }
                    info.originalDecl.apply(args).uncheckedCast()
                }
                info is KAdtLoweredDeclInfo.Selector && info.originalDecl.sort is KAdtSort -> {
                    val value = reconstruct(info.originalDecl.adtSort, app.args.single(), substitutions) ?: return null
                    ctx.mkAdtSelectorAppNoSimplify(info.originalDecl, value).uncheckedCast()
                }
                info is KAdtLoweredDeclInfo.Updater -> {
                    val updater: KAdtUpdateFieldDecl<KSort> = info.originalDecl.uncheckedCast()
                    val value = reconstruct(updater.adtSort, app.args[0], substitutions) ?: return null
                    val field = reconstruct(updater.selector.sort, app.args[1], substitutions) ?: return null
                    ctx.mkAdtUpdateFieldAppNoSimplify(updater, value, field)
                }
                else -> fromTesters(sort, expr, substitutions) ?: return null
            }
            cache[key] = result
            return result
        } finally {
            active.remove(key)
        }
    }

    private fun fromTesters(
        sort: KAdtSort,
        expr: KExpr<*>,
        substitutions: Map<KExpr<*>, KExpr<*>>
    ): KExpr<KAdtSort>? {
        var result: KExpr<KAdtSort>? = null
        for (ctor in sort.constructors) {
            val tester = transformer.declLowering.lower(ctor.tester).apply(listOf(expr))
            when (baseModel.eval(tester, true)) {
                ctx.falseExpr -> Unit
                ctx.trueExpr -> {
                    if (result != null) return null
                    result = constructorFromModel(sort, expr, ctor.constructorIndex, substitutions) ?: return null
                }
                else -> return null
            }
        }
        return result ?: constructorFromModel(sort, expr, sort.constructors.first().constructorIndex, substitutions)
    }

    private fun constructorFromModel(
        sort: KAdtSort,
        expr: KExpr<*>,
        constructorIndex: Int,
        substitutions: Map<KExpr<*>, KExpr<*>>
    ): KExpr<KAdtSort>? {
        val ctor = sort.constructors[constructorIndex]
        val info = transformer.infoOf(transformer.declLowering.lower(ctor)) as KAdtLoweredDeclInfo.Constructor
        val args = ctor.selectors.map { selector ->
            val lowered = transformer.declLowering.lower(selector).apply(listOf(expr))
            baseModel.eval(lowered, true)
        }
        return constructor(sort, info, args, substitutions)
    }

    private fun constructor(
        sort: KAdtSort,
        info: KAdtLoweredDeclInfo.Constructor,
        args: List<KExpr<*>>,
        substitutions: Map<KExpr<*>, KExpr<*>>
    ): KExpr<KAdtSort>? {
        val fields = sort.fieldSorts(info.constructorIndex).zip(args).map { (fieldSort, arg) ->
            if (arg is KApp<*, *> && transformer.infoOf(arg.decl) is KAdtLoweredDeclInfo.Selector) return null
            reconstruct(fieldSort, arg, substitutions) ?: return null
        }
        return ctx.mkAdtConstructorAppNoSimplify(info.originalDecl, fields)
    }

    private fun <R : KSort> reconstructArray(
        sort: KArraySortBase<R>,
        expr: KExpr<*>,
        substitutions: Map<KExpr<*>, KExpr<*>>
    ): KExpr<KArraySortBase<R>>? {
        if (expr is KArrayConst<*, *>) {
            val value = reconstructDefault(sort.range, expr.value, substitutions) ?: return null
            return ctx.mkArrayConst(sort, value)
        }
        if (expr is KArrayStoreBase<*, *>) {
            val array = reconstructArray(sort, expr.array, substitutions) ?: return null
            val indices = sort.domainSorts.zip(expr.indices).map { (s, i) ->
                reconstruct(s, i, substitutions) ?: return null
            }
            val value = reconstruct(sort.range, expr.value, substitutions) ?: return null
            return when (sort) {
                is KArraySort<*, *> -> ctx.mkArrayStore(array.uncheckedCast(), indices.single(), value)
                is KArray2Sort<*, *, *> -> { val (a, b) = indices; ctx.mkArrayStore(array.uncheckedCast(), a, b, value) }
                is KArray3Sort<*, *, *, *> -> { val (a, b, c) = indices; ctx.mkArrayStore(array.uncheckedCast(), a, b, c, value) }
                is KArrayNSort<*> -> ctx.mkArrayNStore(array.uncheckedCast(), indices, value)
            }.uncheckedCast()
        }
        if (expr is KArrayLambdaBase<*, *>) {
            val subst = substitutions.toMutableMap()
            val vars = expr.indexVarDeclarations.zip(sort.domainSorts).map { (decl, domain) ->
                domain.mkFreshConstDecl(decl.name).also { subst[decl.apply(emptyList())] = it.apply(emptyList()) }
            }
            val body = reconstruct(sort.range, expr.body, subst) ?: return null
            return when (sort) {
                is KArraySort<*, *> -> ctx.mkArrayLambda(vars.single(), body)
                is KArray2Sort<*, *, *> -> { val (a, b) = vars; ctx.mkArrayLambda(a, b, body) }
                is KArray3Sort<*, *, *, *> -> { val (a, b, c) = vars; ctx.mkArrayLambda(a, b, c, body) }
                is KArrayNSort<*> -> ctx.mkArrayNLambda(vars, body)
            }.uncheckedCast()
        }
        if (expr is KFunctionAsArray<*, *>) {
            val evaluated = baseModel.eval(expr, true)
            if (evaluated == expr) return null
            return reconstructArray(sort, evaluated, substitutions)
        }
        return null
    }

    private fun defaultValue(sort: KSort): KExpr<*>? {
        sortDefaults[sort]?.let { return it }
        if (!sortDefaultsInProgress.add(sort)) return null
        try {
            val value = when (sort) {
                is KBoolSort -> ctx.falseExpr
                is KBvSort -> ctx.mkBv(0, sort.sizeBits)
                is KIntSort -> ctx.mkIntNum(0)
                is KRealSort -> ctx.mkRealNum(0)
                is KUninterpretedSort -> ctx.mkUninterpretedSortValue(sort, 0)
                is KAdtSort -> defaultAdtValue(sort)
                else -> null
            }
            if (value != null) sortDefaults[sort] = value
            return value
        } finally {
            sortDefaultsInProgress.remove(sort)
        }
    }

    private fun defaultAdtValue(sort: KAdtSort): KExpr<*>? {
        for (constructor in sort.constructors) {
            val fields = arrayListOf<KExpr<*>>()
            var complete = true
            for (fieldSort in constructor.argSorts) {
                val value = defaultValue(fieldSort)
                if (value == null) {
                    complete = false
                    break
                }
                fields += value
            }
            if (complete) return ctx.mkAdtConstructorAppNoSimplify(constructor, fields)
        }
        return null
    }
}
