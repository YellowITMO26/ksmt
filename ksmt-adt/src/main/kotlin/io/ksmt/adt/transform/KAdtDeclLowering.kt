package io.ksmt.adt.transform
import io.ksmt.KContext
import io.ksmt.decl.KAdtCtorDecl
import io.ksmt.decl.KAdtSelectorDecl
import io.ksmt.decl.KAdtTesterDecl
import io.ksmt.decl.KAdtUpdateFieldDecl
import io.ksmt.decl.KDecl
import io.ksmt.sort.KSort
import io.ksmt.sort.KUninterpretedSort
import io.ksmt.sort.adt.KAdtSort
import java.util.Collections
import java.util.IdentityHashMap
sealed class KAdtLoweredDeclInfo {
    abstract val originalDecl: KDecl<*>
    class Constructor(
        override val originalDecl: KAdtCtorDecl,
        val instance: KAdtInstance,
        val constructorIndex: Int
    ) : KAdtLoweredDeclInfo()
    class Tester(
        override val originalDecl: KAdtTesterDecl,
        val instance: KAdtInstance,
        val constructorIndex: Int
    ) : KAdtLoweredDeclInfo()
    class Selector(
        override val originalDecl: KAdtSelectorDecl<*>,
        val instance: KAdtInstance,
        val constructorIndex: Int,
        val fieldIndex: Int
    ) : KAdtLoweredDeclInfo()
    class Updater(
        override val originalDecl: KAdtUpdateFieldDecl<*>,
        val instance: KAdtInstance,
        val constructorIndex: Int,
        val fieldIndex: Int
    ) : KAdtLoweredDeclInfo()
    class Plain(
        override val originalDecl: KDecl<*>
    ) : KAdtLoweredDeclInfo()
}
class KAdtDeclLowering(
    private val ctx: KContext,
    private val sortRewriter: KAdtSortRewriter = KAdtSortRewriter(ctx)
) {
    private class LoweredAdtSort(
        val ctorDecls: List<KDecl<*>>,
        val testerDecls: List<KDecl<*>>,
        val selectorDecls: List<List<KDecl<*>>>,
        val updaterDecls: List<List<KDecl<*>>>
    )
    private val loweredAdtSorts = hashMapOf<KAdtSort, LoweredAdtSort>()
    private val loweredByOriginal = IdentityHashMap<KDecl<*>, KDecl<*>>()
    private val infoByLowered = IdentityHashMap<KDecl<*>, KAdtLoweredDeclInfo>()
    private val internalDecls: MutableSet<KDecl<*>> = Collections.newSetFromMap(IdentityHashMap())

    /** Auxiliary declarations (e.g. flattening variables) must not leak into the public model. */
    fun markInternal(decl: KDecl<*>) {
        internalDecls.add(decl)
    }

    fun isInternal(decl: KDecl<*>): Boolean = decl in internalDecls
    val sorts: KAdtSortRewriter
        get() = sortRewriter
    val loweredSorts: Map<KAdtSort, KUninterpretedSort>
        get() = sortRewriter.loweredSorts
    fun requiresLowering(decl: KDecl<*>): Boolean =
        decl is KAdtCtorDecl ||
                decl is KAdtTesterDecl ||
                decl is KAdtSelectorDecl<*> ||
                decl is KAdtUpdateFieldDecl<*> ||
                requiresSortLowering(decl)
    fun lower(decl: KDecl<*>): KDecl<*> {
        loweredByOriginal[decl]?.let { return it }
        val lowered = when (decl) {
            is KAdtCtorDecl -> loweredAdtSort(decl.adtSort).ctorDecls[decl.constructorIndex]
            is KAdtTesterDecl -> loweredAdtSort(decl.adtSort).testerDecls[decl.constructorIndex]
            is KAdtSelectorDecl<*> -> loweredAdtSort(decl.adtSort)
                .selectorDecls[decl.constructorIndex][decl.fieldIndex]
            is KAdtUpdateFieldDecl<*> -> loweredAdtSort(decl.adtSort)
                .updaterDecls[decl.constructorIndex][decl.fieldIndex]
            else -> lowerPlainDecl(decl)
        }
        loweredByOriginal[decl] = lowered
        return lowered
    }
    fun infoOf(loweredDecl: KDecl<*>): KAdtLoweredDeclInfo? = infoByLowered[loweredDecl]
    fun loweredSort(sort: KAdtSort): KUninterpretedSort =
        sortRewriter.lowerSort(sort).uncheckedCastToUninterpretedSort()
    private fun KSort.uncheckedCastToUninterpretedSort(): KUninterpretedSort {
        check(this is KUninterpretedSort) { "Expected lowered uninterpreted sort, got $this" }
        return this
    }
    private fun requiresSortLowering(decl: KDecl<*>): Boolean =
        sortRewriter.requiresLowering(decl.sort) || decl.argSorts.any { sortRewriter.requiresLowering(it) }
    private fun lowerPlainDecl(decl: KDecl<*>): KDecl<*> {
        if (!requiresSortLowering(decl)) return decl
        val loweredSort = sortRewriter.lowerSort(decl.sort)
        val loweredArgSorts = decl.argSorts.map { sortRewriter.lowerSort(it) }
        val lowered = ctx.mkFuncDecl(decl.name, loweredSort, loweredArgSorts)
        infoByLowered[lowered] = KAdtLoweredDeclInfo.Plain(decl)
        return lowered
    }
    private fun loweredAdtSort(adtSort: KAdtSort): LoweredAdtSort =
        loweredAdtSorts.getOrPut(adtSort) { mkLoweredAdtSort(adtSort) }
    private fun mkLoweredAdtSort(adtSort: KAdtSort): LoweredAdtSort {
        val instance = KAdtInstance(adtSort.definition, adtSort.args)
        val uis = loweredSort(adtSort)
        val ctors = adtSort.constructors
        val ctorDecls = ctors.mapIndexed { ctorIdx, ctor ->
            val fieldSorts = adtSort.fieldSorts(ctorIdx).map { sortRewriter.lowerSort(it) }
            ctx.mkFuncDecl(memberName(uis, ctor.name), uis, fieldSorts).also {
                infoByLowered[it] = KAdtLoweredDeclInfo.Constructor(ctor, instance, ctorIdx)
            }
        }
        val testerDecls = ctors.mapIndexed { ctorIdx, ctor ->
            ctx.mkFuncDecl(memberName(uis, "is-${ctor.name}"), ctx.boolSort, listOf(uis)).also {
                infoByLowered[it] = KAdtLoweredDeclInfo.Tester(ctor.tester, instance, ctorIdx)
            }
        }
        val selectorDecls = ctors.mapIndexed { ctorIdx, ctor ->
            ctor.fields.indices.map { fieldIdx ->
                val fieldSort = sortRewriter.lowerSort(adtSort.fieldSort(ctorIdx, fieldIdx))
                val selectorDecl = ctor.selectors[fieldIdx]
                ctx.mkFuncDecl(
                    memberName(uis, "${ctor.name}!${selectorDecl.name}"),
                    fieldSort,
                    listOf(uis)
                ).also {
                    infoByLowered[it] = KAdtLoweredDeclInfo.Selector(selectorDecl, instance, ctorIdx, fieldIdx)
                }
            }
        }
        val updaterDecls = ctors.mapIndexed { ctorIdx, ctor ->
            ctor.fields.indices.map { fieldIdx ->
                val fieldSort = sortRewriter.lowerSort(adtSort.fieldSort(ctorIdx, fieldIdx))
                val updaterDecl = ctor.updaters[fieldIdx]
                ctx.mkFuncDecl(
                    memberName(uis, "${ctor.name}!${updaterDecl.name}"),
                    uis,
                    listOf(uis, fieldSort)
                ).also {
                    infoByLowered[it] = KAdtLoweredDeclInfo.Updater(updaterDecl, instance, ctorIdx, fieldIdx)
                }
            }
        }
        return LoweredAdtSort(ctorDecls, testerDecls, selectorDecls, updaterDecls)
    }
    private fun memberName(uis: KUninterpretedSort, suffix: String): String = "${uis.name}!$suffix"
}
