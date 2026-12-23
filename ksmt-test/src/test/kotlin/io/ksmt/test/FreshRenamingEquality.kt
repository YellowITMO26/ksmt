package io.ksmt.test

import io.ksmt.expr.KExpr
import kotlin.test.assertEquals

/**
 * Assert that [actual] equals [expected] up to a consistent renaming of fresh declarations.
 *
 * Fresh declarations (`name!fresh!N`) are renamed to `fresh!0`, `fresh!1`, ... in order of first appearance,
 * so expressions that differ only in fresh names are equal, while swapped declarations are not.
 * */
fun assertEqualUpToFreshRenaming(expected: List<KExpr<*>>, actual: List<KExpr<*>>, message: String? = null) {
    // Expressions are interned, so equal expressions need no printing
    if (expected == actual) return
    assertEquals(canonicalFreshNames(expected), canonicalFreshNames(actual), message)
}

private fun canonicalFreshNames(expressions: List<KExpr<*>>): List<String> {
    val canonicalNames = mutableMapOf<String, String>()
    return expressions.map { expr ->
        FRESH_NAME.replace(expr.toString()) { name ->
            canonicalNames.getOrPut(name.value) { "fresh!${canonicalNames.size}" }
        }
    }
}

private val FRESH_NAME = Regex("""\|[^|]*!fresh!\d+\||[^\s()|]*!fresh!\d+""")
