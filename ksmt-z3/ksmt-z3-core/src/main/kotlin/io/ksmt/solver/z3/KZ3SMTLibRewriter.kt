package io.ksmt.solver.z3

import com.microsoft.z3.Z3Exception

/**
 * Rewrites SMT-LIB text that Z3's parser rejected because of one of these constructs:
 *
 * 1. `seq.replace_all` becomes `str.replace_all`: Z3 names the sequence operation `str.replace_all` for any
 * sequence sort and doesn't know `seq.replace_all`. Text that uses this name in any other way than as an applied
 * operation, e.g. declares it, is not rewritten.
 * 2. `(set-option :global-declarations ...)` is removed: Z3 can set it only before the AST manager is created,
 * and its API parser always uses an existing one. The option decides which declarations outlive their scope,
 * so text that also uses scopes is not rewritten.
 *
 * String literals, quoted symbols and comments are kept as they are.
 */
internal object KZ3SMTLibRewriter {
    private const val SEQ_REPLACE_ALL = "seq.replace_all"
    private const val Z3_SEQ_REPLACE_ALL = "str.replace_all"
    private const val GLOBAL_DECLARATIONS = ":global-declarations"

    // Z3 reports `:global-declarations` as `:global-decls`
    private val rewritableErrors = listOf(
        "unknown constant $SEQ_REPLACE_ALL ",
        "error setting ':global-decls'"
    )

    /**
     * Z3 rejected the text because of a construct that [rewriteOrNull] may rewrite.
     * */
    fun canRewriteAfter(error: Z3Exception): Boolean {
        val message = error.message ?: return false
        return rewritableErrors.any { it in message }
    }

    /**
     * Returns null when [smtLib] can't be rewritten without changing its meaning.
     * */
    fun rewriteOrNull(smtLib: String): String? {
        val token = Cursor(smtLib)
        val result = StringBuilder(smtLib.length)
        var copiedUntil = 0
        var openParen = -1
        var hasScopes = false
        var removedOption = false
        var renamedOperation = false
        var hasTargetSymbol = false

        while (token.advance()) {
            when {
                token.matches("|$SEQ_REPLACE_ALL|") -> return null
                // A user definition of str.replace_all could capture the rewritten application.
                token.isReplacementTarget() -> hasTargetSymbol = true
                token.matches(SEQ_REPLACE_ALL) -> {
                    // A declaration or reference could name a user-defined function.
                    if (openParen < 0) return null
                    result.append(smtLib, copiedUntil, token.start).append(Z3_SEQ_REPLACE_ALL)
                    renamedOperation = true
                    copiedUntil = token.end
                }
                token.isScopeCommand() -> hasScopes = true
                openParen >= 0 -> {
                    val optionEnd = token.globalOptionEnd()
                    if (optionEnd != null) {
                        result.append(smtLib, copiedUntil, openParen)
                        copiedUntil = optionEnd
                        removedOption = true
                    }
                }
            }
            openParen = if (token.matches("(")) token.start else -1
        }
        if (removedOption && hasScopes) return null
        if (renamedOperation && hasTargetSymbol) return null
        return result.append(smtLib, copiedUntil, smtLib.length).toString()
    }

    // Only keep the current token's range. Copy unchanged text, including layout, directly from the input.
    private class Cursor(private val text: String, var end: Int = 0) {
        var start = 0
            private set

        fun matches(value: String): Boolean = end - start == value.length && text.startsWith(value, start)

        fun isScopeCommand(): Boolean = matches("push") || matches("pop") || matches("reset-assertions")

        fun isReplacementTarget(): Boolean = matches(Z3_SEQ_REPLACE_ALL) || matches("|$Z3_SEQ_REPLACE_ALL|")

        // Look ahead without consuming tokens if the option doesn't match.
        fun globalOptionEnd(): Int? {
            if (!matches("set-option")) return null
            val next = Cursor(text, end)
            if (!next.advance() || !next.matches(GLOBAL_DECLARATIONS)) return null
            if (!next.advance() || text[next.start].isSymbolEnd()) return null
            return if (next.advance() && next.matches(")")) next.end else null
        }

        fun advance(): Boolean {
            skipLayout()
            if (end == text.length) return false
            start = end
            when (val c = text[end++]) {
                '(', ')' -> Unit
                // Doubled quotes split a literal into adjacent opaque fragments.
                '"', '|' -> {
                    val close = text.indexOf(c, end)
                    end = if (close < 0) text.length else close + 1
                }
                else -> while (end < text.length && !text[end].isSymbolEnd()) end++
            }
            return true
        }

        private fun skipLayout() {
            while (end < text.length) {
                when {
                    text[end].isWhitespace() -> end++
                    text[end] == ';' -> end = text.commentEnd(end)
                    else -> return
                }
            }
        }
    }

    private fun String.commentEnd(start: Int): Int {
        var index = start
        while (index < length && this[index] != '\n' && this[index] != '\r') index++
        return index
    }

    private fun Char.isSymbolEnd(): Boolean =
        isWhitespace() || this == '(' || this == ')' || this == '"' || this == '|' || this == ';'
}
