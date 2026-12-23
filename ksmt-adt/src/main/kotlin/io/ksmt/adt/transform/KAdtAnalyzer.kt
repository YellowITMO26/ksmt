package io.ksmt.adt.transform

import io.ksmt.solver.KAdtFeature
import io.ksmt.sort.KArray2Sort
import io.ksmt.sort.KArray3Sort
import io.ksmt.sort.KArrayNSort
import io.ksmt.sort.KArraySort
import io.ksmt.sort.KBoolSort
import io.ksmt.sort.KBvSort
import io.ksmt.sort.KFpRoundingModeSort
import io.ksmt.sort.KFpSort
import io.ksmt.sort.KIntSort
import io.ksmt.sort.KRealSort
import io.ksmt.sort.KSort
import io.ksmt.sort.KSortVisitor
import io.ksmt.sort.KUninterpretedSort
import io.ksmt.sort.adt.KAdtDefinition
import io.ksmt.sort.adt.KAdtSort
import io.ksmt.sort.adt.KAdtTypeParameterSort
import io.ksmt.sort.directSubSorts
import io.ksmt.sort.sortClosure

data class KAdtInstance(
    val definition: KAdtDefinition,
    val typeArgs: List<KSort>
) {
    val adtSort: KAdtSort
        get() = definition.sort(typeArgs)

    override fun toString(): String = adtSort.toString()
}

class KAdtAnalysisResult(
    val instances: Set<KAdtInstance>,
    val recursiveDefinitions: Set<KAdtDefinition>,
    val mutuallyRecursiveDefinitions: Set<KAdtDefinition>,
    val features: Set<KAdtFeature>
) {
    val isRecursive: Boolean
        get() = recursiveDefinitions.isNotEmpty() || mutuallyRecursiveDefinitions.isNotEmpty()

    val isMutuallyRecursive: Boolean
        get() = mutuallyRecursiveDefinitions.isNotEmpty()

    val isEmpty: Boolean
        get() = instances.isEmpty()

    override fun toString(): String =
        "KAdtAnalysisResult(instances=${instances.size}, recursive=$isRecursive, " +
                "mutualRecursive=$isMutuallyRecursive, features=$features)"
}

class KAdtAnalyzer {

    private val fieldFeatureVisitor = FieldFeatureVisitor()

    fun analyzeSorts(sorts: Iterable<KSort>): KAdtAnalysisResult {
        val instances = linkedSetOf<KAdtInstance>()
        val visited = hashSetOf<KSort>()
        val pending = arrayListOf<KSort>()

        sorts.forEach { pending += it }

        while (pending.isNotEmpty()) {
            val sort = pending.removeAt(pending.lastIndex)
            if (!visited.add(sort)) continue

            if (sort is KAdtSort) {
                instances += KAdtInstance(sort.definition, sort.args)
            }
            pending.addAll(sort.directSubSorts())
        }

        return buildResult(instances)
    }

    fun analyzeSort(sort: KSort): KAdtAnalysisResult = analyzeSorts(listOf(sort))

    private fun buildResult(instances: Set<KAdtInstance>): KAdtAnalysisResult {
        val sccs = computeSccs(instances)

        val recursive = linkedSetOf<KAdtDefinition>()
        val mutuallyRecursive = linkedSetOf<KAdtDefinition>()
        for (component in sccs) {
            when {
                component.size > 1 -> mutuallyRecursive += component
                component.singleOrNull()?.let { it in referencesOf(it, instances) } == true -> recursive += component
            }
        }

        val features = linkedSetOf<KAdtFeature>()
        for (instance in instances) {
            features += KAdtFeature.Constructor
            features += KAdtFeature.Tester
            features += KAdtFeature.Equality
            if (instance.definition.constructors.any { it.fields.isNotEmpty() }) features += KAdtFeature.Selector
            if (instance.definition.isParametric) features += KAdtFeature.Parametric
            for (fieldSort in fieldSorts(instance)) {
                features += fieldSort.accept(fieldFeatureVisitor)
            }
        }
        if (recursive.isNotEmpty() || mutuallyRecursive.isNotEmpty()) features += KAdtFeature.Recursive
        if (mutuallyRecursive.isNotEmpty()) features += KAdtFeature.MutualRecursive

        return KAdtAnalysisResult(instances, recursive, mutuallyRecursive, features)
    }

    private fun fieldSorts(instance: KAdtInstance): List<KSort> {
        val adtSort = instance.adtSort
        return adtSort.definition.constructors.indices.flatMap { adtSort.fieldSorts(it) }
    }

    private fun computeSccs(instances: Set<KAdtInstance>): List<Set<KAdtDefinition>> {
        val definitions = instances.mapTo(linkedSetOf()) { it.definition }
        val graph = hashMapOf<KAdtDefinition, Set<KAdtDefinition>>()
        for (definition in definitions) {
            graph[definition] = referencesOf(definition, instances)
        }
        return tarjan(definitions, graph)
    }

    private fun referencesOf(
        definition: KAdtDefinition,
        instances: Set<KAdtInstance>
    ): Set<KAdtDefinition> = instances
        .asSequence()
        .filter { it.definition == definition }
        .flatMap { instance -> fieldSorts(instance).asSequence() }
        .flatMap { fieldSort -> definitionsOf(fieldSort).asSequence() }
        .toSet()

    private fun definitionsOf(sort: KSort): Set<KAdtDefinition> =
        sort.sortClosure().mapNotNullTo(linkedSetOf()) { (it as? KAdtSort)?.definition }

    private class FieldFeatureVisitor : KSortVisitor<Set<KAdtFeature>> {
        override fun visit(sort: KBoolSort): Set<KAdtFeature> = setOf(KAdtFeature.FieldBool)
        override fun visit(sort: KIntSort): Set<KAdtFeature> = setOf(KAdtFeature.FieldInt)
        override fun visit(sort: KRealSort): Set<KAdtFeature> = setOf(KAdtFeature.FieldReal)
        override fun <S : KBvSort> visit(sort: S): Set<KAdtFeature> = setOf(KAdtFeature.FieldBv)
        override fun <S : KFpSort> visit(sort: S): Set<KAdtFeature> = setOf(KAdtFeature.FieldFp)
        override fun visit(sort: KFpRoundingModeSort): Set<KAdtFeature> = setOf(KAdtFeature.FieldFp)
        override fun visit(sort: KUninterpretedSort): Set<KAdtFeature> = setOf(KAdtFeature.FieldUninterpreted)
        override fun visit(sort: KAdtTypeParameterSort): Set<KAdtFeature> = emptySet()

        override fun <D : KSort, R : KSort> visit(sort: KArraySort<D, R>): Set<KAdtFeature> =
            setOf(KAdtFeature.FieldArray)

        override fun <D0 : KSort, D1 : KSort, R : KSort> visit(sort: KArray2Sort<D0, D1, R>): Set<KAdtFeature> =
            setOf(KAdtFeature.FieldArray)

        override fun <D0 : KSort, D1 : KSort, D2 : KSort, R : KSort> visit(
            sort: KArray3Sort<D0, D1, D2, R>
        ): Set<KAdtFeature> = setOf(KAdtFeature.FieldArray)

        override fun <R : KSort> visit(sort: KArrayNSort<R>): Set<KAdtFeature> = setOf(KAdtFeature.FieldArray)

        override fun visit(sort: KAdtSort): Set<KAdtFeature> = emptySet()
    }

    companion object {
        private fun tarjan(
            nodes: Set<KAdtDefinition>,
            graph: Map<KAdtDefinition, Set<KAdtDefinition>>
        ): List<Set<KAdtDefinition>> {
            val indices = hashMapOf<KAdtDefinition, Int>()
            val lowLinks = hashMapOf<KAdtDefinition, Int>()
            val onStack = hashSetOf<KAdtDefinition>()
            val stack = arrayListOf<KAdtDefinition>()
            val components = arrayListOf<Set<KAdtDefinition>>()
            var nextIndex = 0

            fun strongConnect(node: KAdtDefinition) {
                indices[node] = nextIndex
                lowLinks[node] = nextIndex
                nextIndex += 1
                stack += node
                onStack += node

                for (next in graph[node].orEmpty()) {
                    if (next !in indices) {
                        strongConnect(next)
                        lowLinks[node] = minOf(lowLinks.getValue(node), lowLinks.getValue(next))
                    } else if (next in onStack) {
                        lowLinks[node] = minOf(lowLinks.getValue(node), indices.getValue(next))
                    }
                }

                if (lowLinks.getValue(node) == indices.getValue(node)) {
                    components += popComponent(stack, onStack, node)
                }
            }

            nodes.forEach { node -> if (node !in indices) strongConnect(node) }
            return components
        }

        private fun popComponent(
            stack: MutableList<KAdtDefinition>,
            onStack: MutableSet<KAdtDefinition>,
            root: KAdtDefinition
        ): Set<KAdtDefinition> {
            val component = linkedSetOf<KAdtDefinition>()
            while (stack.isNotEmpty()) {
                val node = stack.removeAt(stack.lastIndex)
                onStack -= node
                component += node
                if (node == root) break
            }
            return component
        }
    }
}
