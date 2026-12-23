package io.ksmt.adt.cegar

import io.ksmt.KContext
import io.ksmt.sort.adt.KAdtDefinition

const val BV_SIZE: UInt = 8u

fun withCegarContext(body: (KContext) -> Unit) {
    KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY).use { body(it) }
}

fun KContext.mkEnumDefinition(name: String): KAdtDefinition = mkAdtDefinition(name) {
    addConstructor("red")
    addConstructor("green")
    addConstructor("blue")
}

fun KContext.mkPairDefinition(name: String): KAdtDefinition = mkAdtDefinition(name) {
    addConstructor("pair", "fst" to mkBvSort(BV_SIZE), "snd" to boolSort)
}

fun KContext.mkListDefinition(name: String): KAdtDefinition = mkAdtDefinition(name) {
    addConstructor("nil")
    addConstructor("cons", "head" to mkBvSort(BV_SIZE), "tail" to selfSort)
}

fun KContext.mkTreeForestDefinitions(treeName: String, forestName: String): List<KAdtDefinition> =
    mkAdtDefinitions {
        val tree = declare(treeName)
        val forest = declare(forestName)

        tree.define {
            addConstructor("leaf")
            addConstructor("node", "children" to forest.sort())
        }
        forest.define {
            addConstructor("empty")
            addConstructor("tree", "head" to tree.selfSort, "tail" to selfSort)
        }
    }

fun KContext.mkBoxDefinition(name: String): KAdtDefinition = mkAdtDefinitions {
    val box = declare(name, "T")
    box.define {
        addConstructor("box", "value" to box.typeParameters[0])
    }
}.single()
