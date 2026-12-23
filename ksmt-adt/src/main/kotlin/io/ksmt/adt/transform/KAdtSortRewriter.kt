package io.ksmt.adt.transform
import io.ksmt.KContext
import io.ksmt.sort.KArray2Sort
import io.ksmt.sort.KArray3Sort
import io.ksmt.sort.KArrayNSort
import io.ksmt.sort.KArraySort
import io.ksmt.sort.KArraySortBase
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KBvSort
import io.ksmt.sort.KFpRoundingModeSort
import io.ksmt.sort.KFpSort
import io.ksmt.sort.KIntSort
import io.ksmt.sort.KRealSort
import io.ksmt.sort.KSort
import io.ksmt.sort.KSortVisitor
import io.ksmt.sort.KUninterpretedSort
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.sort.adt.KAdtTypeParameterSort
class KAdtSortRewriter(private val ctx: KContext) : KSortVisitor<KSort> {
    private val cache = hashMapOf<KSort, KSort>()
    private val loweredAdtSorts = linkedMapOf<KAdtSort, KUninterpretedSort>()
    private val usedNames = hashMapOf<String, KAdtSort>()
    val loweredSorts: Map<KAdtSort, KUninterpretedSort>
        get() = loweredAdtSorts
    fun lowerSort(sort: KSort): KSort = cache.getOrPut(sort) { sort.accept(this) }
    fun requiresLowering(sort: KSort): Boolean = lowerSort(sort) !== sort
    override fun visit(sort: KBoolSort): KSort = sort
    override fun visit(sort: KIntSort): KSort = sort
    override fun visit(sort: KRealSort): KSort = sort
    override fun <S : KBvSort> visit(sort: S): KSort = sort
    override fun <S : KFpSort> visit(sort: S): KSort = sort
    override fun visit(sort: KFpRoundingModeSort): KSort = sort
    override fun visit(sort: KUninterpretedSort): KSort = sort
    override fun visit(sort: KAdtTypeParameterSort): KSort = error(
        "ADT type parameter $sort is not expected outside of datatype definitions"
    )
    override fun visit(sort: KAdtSort): KSort = loweredAdtSort(sort)
    override fun <D : KSort, R : KSort> visit(sort: KArraySort<D, R>): KSort =
        rebuildArraySort(sort) { domainSorts, range -> ctx.mkArraySort(domainSorts.single(), range) }
    override fun <D0 : KSort, D1 : KSort, R : KSort> visit(sort: KArray2Sort<D0, D1, R>): KSort =
        rebuildArraySort(sort) { domainSorts, range ->
            ctx.mkArraySort(domainSorts[0], domainSorts[1], range)
        }
    override fun <D0 : KSort, D1 : KSort, D2 : KSort, R : KSort> visit(
        sort: KArray3Sort<D0, D1, D2, R>
    ): KSort = rebuildArraySort(sort) { domainSorts, range ->
        ctx.mkArraySort(domainSorts[0], domainSorts[1], domainSorts[2], range)
    }
    override fun <R : KSort> visit(sort: KArrayNSort<R>): KSort =
        rebuildArraySort(sort) { domainSorts, range -> ctx.mkArrayNSort(domainSorts, range) }
    private fun loweredAdtSort(sort: KAdtSort): KUninterpretedSort =
        loweredAdtSorts.getOrPut(sort) { ctx.mkUninterpretedSort(freshSortName(sort)) }
    private fun rebuildArraySort(
        sort: KArraySortBase<*>,
        builder: (domainSorts: List<KSort>, range: KSort) -> KSort
    ): KSort {
        val domainSorts = sort.domainSorts.map { lowerSort(it) }
        val range = lowerSort(sort.range)
        val unchanged = domainSorts == sort.domainSorts && range === sort.range
        if (unchanged) return sort
        return builder(domainSorts, range)
    }
    private fun freshSortName(sort: KAdtSort): String {
        val baseName = buildString {
            append(LOWERED_SORT_PREFIX)
            append(sanitizeName(sort.definition.name))
            sort.args.forEach {
                append('!')
                append(sanitizeName(it.toString()))
            }
        }
        return freshName(baseName, sort)
    }
    private fun freshName(baseName: String, sort: KAdtSort): String {
        val knownSort = usedNames.getOrPut(baseName) { sort }
        if (knownSort === sort) return baseName
        var index = 1
        while (true) {
            val candidate = "$baseName!$index"
            val known = usedNames.getOrPut(candidate) { sort }
            if (known === sort) return candidate
            index += 1
        }
    }
    private fun sanitizeName(name: String): String =
        name.map { if (it.isLetterOrDigit() || it == '_') it else '_' }.joinToString("")
    companion object {
        const val LOWERED_SORT_PREFIX: String = "adt!"
    }
}
