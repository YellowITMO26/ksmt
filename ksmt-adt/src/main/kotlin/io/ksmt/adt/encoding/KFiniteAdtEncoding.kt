package io.ksmt.adt.encoding

import io.ksmt.KContext
import io.ksmt.adt.transform.KAdtToCoreTransformer
import io.ksmt.decl.KDecl
import io.ksmt.expr.KAdtConstructorApp
import io.ksmt.expr.KAdtUpdateFieldApp
import io.ksmt.expr.KExpr
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.utils.uncheckedCast

/**
 * A lowered constructor interns its tuple of active slots, so equality of records
 * is ordinary EUF equality, including at user function arguments.
 */
internal class KFiniteAdtEncoding(
    private val ctx: KContext,
    private val transformer: KAdtToCoreTransformer
) {
    private val constraints = linkedSetOf<KExpr<KBoolSort>>()
    private val expanded = hashSetOf<Pair<KAdtSort, KExpr<*>>>()
    private val enumValues = hashMapOf<KAdtSort, List<KExpr<KSort>>>()

    fun encode(terms: Set<KExpr<KAdtSort>>): List<KExpr<KBoolSort>> {
        terms.forEach { term ->
            val value = transformer.lower(term)
            expand(term.sort, value)
            if (term is KAdtConstructorApp) {
                constraints += tag(term.decl.tester, value)
                term.decl.selectors.zip(term.args).forEach { (selector, argument) ->
                    constraints += eq(app(selector, value), transformer.lower(argument))
                }
            }
            if (term is KAdtUpdateFieldApp<*>) encodeUpdate(term, value)
        }
        return constraints.toList()
    }

    private fun expand(sort: KAdtSort, value: KExpr<*>) {
        if (!expanded.add(sort to value)) return
        if (sort.constructors.all { it.fields.isEmpty() }) {
            expandEnum(sort, value)
            return
        }
        val tags = sort.constructors.map { tag(it.tester, value) }
        constraints += ctx.mkOr(tags)
        sort.constructors.forEachIndexed { i, ctor ->
            for (j in 0 until i) constraints += ctx.mkNot(ctx.mkAnd(tags[i], tags[j]))
            val fields = ctor.selectors.map { selector ->
                val slot = app(selector, value)
                val fieldSort = selector.sort
                if (fieldSort is KAdtSort) expand(fieldSort, slot)
                slot
            }
            val canonical = transformer.declLowering.lower(ctor).apply(fields)
            constraints += ctx.mkImplies(tags[i], eq(value, canonical))
        }
    }

    private fun expandEnum(sort: KAdtSort, value: KExpr<*>) {
        val constructors = enumValues.getOrPut(sort) {
            val values: List<KExpr<KSort>> = sort.constructors.map {
                transformer.declLowering.lower(it).apply(emptyList()).uncheckedCast()
            }
            if (values.size > 1) constraints += ctx.mkDistinct(values)
            values
        }
        val cases = constructors.map { eq(value, it) }
        constraints += ctx.mkOr(cases)
        sort.constructors.forEachIndexed { index, ctor ->
            constraints += ctx.mkEq(tag(ctor.tester, value), cases[index])
        }
    }

    private fun encodeUpdate(term: KAdtUpdateFieldApp<*>, result: KExpr<*>) {
        val input = transformer.lower(term.value)
        val ctor = term.sort.constructors[term.decl.constructorIndex]
        val matches = tag(ctor.tester, input)
        constraints += ctx.mkImplies(ctx.mkNot(matches), eq(result, input))
        constraints += ctx.mkImplies(matches, tag(ctor.tester, result))
        ctor.selectors.forEachIndexed { index, selector ->
            val field = if (index == term.decl.fieldIndex) transformer.lower(term.fieldValue) else app(selector, input)
            constraints += ctx.mkImplies(matches, eq(app(selector, result), field))
        }
    }

    private fun app(decl: KDecl<*>, arg: KExpr<*>): KExpr<*> = transformer.declLowering.lower(decl).apply(listOf(arg))
    private fun tag(decl: KDecl<*>, arg: KExpr<*>): KExpr<KBoolSort> = app(decl, arg).uncheckedCast()
    private fun eq(a: KExpr<*>, b: KExpr<*>): KExpr<KBoolSort> =
        ctx.mkEq<KSort>(a.uncheckedCast(), b.uncheckedCast())
}
