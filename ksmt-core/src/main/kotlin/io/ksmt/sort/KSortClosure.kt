package io.ksmt.sort

import io.ksmt.sort.adt.KAdtSort
import io.ksmt.sort.adt.KAdtTypeParameterSort

fun KSort.directSubSorts(): List<KSort> = accept(DirectSubSortsVisitor)

fun KSort.sortClosure(): Set<KSort> {
    val closure = linkedSetOf<KSort>()
    val visited = hashSetOf<KSort>()
    val pending = arrayListOf(this)

    while (pending.isNotEmpty()) {
        val sort = pending.removeAt(pending.lastIndex)
        if (!visited.add(sort)) continue

        closure += sort
        pending.addAll(sort.directSubSorts())
    }

    return closure
}

private object DirectSubSortsVisitor : KSortVisitor<List<KSort>> {
    override fun visit(sort: KBoolSort): List<KSort> = emptyList()

    override fun visit(sort: KIntSort): List<KSort> = emptyList()

    override fun visit(sort: KRealSort): List<KSort> = emptyList()

    override fun <S : KBvSort> visit(sort: S): List<KSort> = emptyList()

    override fun <S : KFpSort> visit(sort: S): List<KSort> = emptyList()

    override fun visit(sort: KFpRoundingModeSort): List<KSort> = emptyList()

    override fun visit(sort: KUninterpretedSort): List<KSort> = emptyList()

    override fun visit(sort: KAdtTypeParameterSort): List<KSort> = emptyList()

    override fun <D : KSort, R : KSort> visit(sort: KArraySort<D, R>): List<KSort> =
        sort.domainSorts + sort.range

    override fun <D0 : KSort, D1 : KSort, R : KSort> visit(sort: KArray2Sort<D0, D1, R>): List<KSort> =
        sort.domainSorts + sort.range

    override fun <D0 : KSort, D1 : KSort, D2 : KSort, R : KSort> visit(
        sort: KArray3Sort<D0, D1, D2, R>
    ): List<KSort> = sort.domainSorts + sort.range

    override fun <R : KSort> visit(sort: KArrayNSort<R>): List<KSort> =
        sort.domainSorts + sort.range

    override fun visit(sort: KAdtSort): List<KSort> = buildList {
        addAll(sort.args)
        for (constructorIdx in sort.definition.constructors.indices) {
            addAll(sort.fieldSorts(constructorIdx))
        }
    }
}
