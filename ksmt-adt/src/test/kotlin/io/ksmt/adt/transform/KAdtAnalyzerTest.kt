package io.ksmt.adt.transform

import io.ksmt.KContext
import io.ksmt.solver.KAdtFeature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KAdtAnalyzerTest {

    private fun withContext(body: (KContext) -> Unit) {
        KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY).use { body(it) }
    }

    @Test
    fun testNonRecursiveProductIsNotRecursive(): Unit = withContext { ctx ->
        val pairSort = ctx.mkAdtDefinition("AnalyzerPair") {
            addConstructor("mkPair", "fst" to ctx.mkBvSort(8u), "snd" to ctx.boolSort)
        }.selfSort

        val result = KAdtAnalyzer().analyzeSort(pairSort)

        assertEquals(1, result.instances.size)
        assertFalse(result.isRecursive, "product datatype must not be recursive")
        assertFalse(result.isMutuallyRecursive)
        assertTrue(KAdtFeature.FieldBv in result.features)
        assertTrue(KAdtFeature.FieldBool in result.features)
        assertFalse(KAdtFeature.Parametric in result.features)
    }

    @Test
    fun testRecursiveListIsDetected(): Unit = withContext { ctx ->
        val listSort = ctx.mkAdtDefinition("AnalyzerList") {
            addConstructor("nil")
            addConstructor("cons", "head" to ctx.mkBvSort(8u), "tail" to selfSort)
        }.selfSort

        val result = KAdtAnalyzer().analyzeSort(listSort)

        assertTrue(result.isRecursive, "list must be recursive")
        assertFalse(result.isMutuallyRecursive, "list is not mutually recursive")
        assertTrue(KAdtFeature.Recursive in result.features)
        assertFalse(KAdtFeature.MutualRecursive in result.features)
    }

    @Test
    fun testMutualRecursionIsDetected(): Unit = withContext { ctx ->
        val definitions = ctx.mkAdtDefinitions {
            val evenDefinition = declare("AnalyzerEven")
            val oddDefinition = declare("AnalyzerOdd")
            evenDefinition.define {
                addConstructor("evenZero")
                addConstructor("evenSucc", "pred" to oddDefinition.selfSort)
            }
            oddDefinition.define {
                addConstructor("oddSucc", "pred" to evenDefinition.selfSort)
            }
        }

        val result = KAdtAnalyzer().analyzeSort(definitions[0].selfSort)

        assertEquals(2, result.instances.size)
        assertTrue(result.isMutuallyRecursive, "even/odd must be mutually recursive")
        assertTrue(KAdtFeature.MutualRecursive in result.features)
    }

    @Test
    fun testParametricInstanceIsDetected(): Unit = withContext { ctx ->
        val boxDefinition = ctx.mkAdtDefinitions {
            val box = declare("AnalyzerBox", "T")
            box.define {
                addConstructor("box", "value" to box.typeParameters[0])
            }
        }.single()

        val intBox = KAdtAnalyzer().analyzeSort(boxDefinition.sort(ctx.intSort))
        assertTrue(KAdtFeature.Parametric in intBox.features)
        assertTrue(KAdtFeature.FieldInt in intBox.features)

        val boolBox = KAdtAnalyzer().analyzeSort(boxDefinition.sort(ctx.boolSort))
        assertTrue(KAdtFeature.FieldBool in boolBox.features)
        assertFalse(KAdtFeature.FieldInt in boolBox.features)
    }

    @Test
    fun testNestedAdtInstancesAreCollected(): Unit = withContext { ctx ->
        val definitions = ctx.mkAdtDefinitions {
            val list = declare("AnalyzerNestedList", "T")
            val tree = declare("AnalyzerNestedTree")
            list.define {
                addConstructor("nil")
                addConstructor("cons", "head" to list.typeParameters[0], "tail" to selfSort)
            }
            tree.define {
                addConstructor("node", "children" to list.sort(selfSort))
            }
        }

        val treeSort = definitions[1].selfSort
        val result = KAdtAnalyzer().analyzeSort(treeSort)

        assertEquals(2, result.instances.size, "nested datatype instance must be collected: ${result.instances}")
        assertTrue(KAdtFeature.Recursive in result.features)
        assertTrue(KAdtFeature.MutualRecursive in result.features)
        assertTrue(result.isRecursive)
    }

    @Test
    fun testInstanceKeyDoesNotDependOnPrinting(): Unit = withContext { ctx ->
        val boxDefinition = ctx.mkAdtDefinitions {
            val box = declare("AnalyzerStableBox", "T")
            box.define {
                addConstructor("box", "value" to box.typeParameters[0])
            }
        }.single()

        val first = KAdtInstance(boxDefinition, listOf(ctx.intSort))
        val second = KAdtInstance(boxDefinition, listOf(ctx.intSort))
        val other = KAdtInstance(boxDefinition, listOf(ctx.boolSort))

        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertFalse(first == other)
    }
}
