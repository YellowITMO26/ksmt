package io.ksmt.solver.z3

import io.ksmt.KContext
import io.ksmt.expr.KExpr
import io.ksmt.parser.KSMTLibParseException
import io.ksmt.sort.KBoolSort
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ParserTest {

    @Test
    fun parseSimple(): Unit = with(KContext()) {
        val assertions = KZ3SMTLibParser(this).parse(sampleSimple)
        assertEquals(assertions.size, 2)
    }

    @Test
    fun parsePushPop(): Unit = with(KContext()) {
        val assertions = KZ3SMTLibParser(this).parse(samplePushPop)
        assertEquals(assertions.size, 1)
    }

    @Test
    fun parseSeqReplaceAll(): Unit = with(KContext()) {
        val assertions = KZ3SMTLibParser(this).parse(sampleSeqReplaceAll)

        assertEquals(expectedSeqReplaceAll(), assertions)
    }

    @Test
    fun parseSeqReplaceAllFromFile(): Unit = with(KContext()) {
        val file = Files.createTempFile("seq-replace-all", ".smt2")
        try {
            file.writeText(sampleSeqReplaceAll)
            val assertions = KZ3SMTLibParser(this).parse(file)

            assertEquals(expectedSeqReplaceAll(), assertions)
        } finally {
            Files.delete(file)
        }
    }

    @Test
    fun missingFileIsParseError(): Unit = with(KContext()) {
        val file = Files.createTempFile("missing", ".smt2")
        Files.delete(file)
        assertFailsWith<KSMTLibParseException> { KZ3SMTLibParser(this).parse(file) }
    }

    @Test
    fun parseGlobalDeclarations(): Unit = with(KContext()) {
        val assertions = KZ3SMTLibParser(this).parse(sampleGlobalDeclarations)
        assertEquals(listOf(mkEq(mkConst("x", intSort), mkIntNum(0))), assertions)
    }

    @Test
    fun keepQuotedSymbolsAndComments(): Unit = with(KContext()) {
        val assertions = KZ3SMTLibParser(this).parse(sampleQuoted)
        assertEquals(listOf<KExpr<KBoolSort>>(mkConst("seq.replace_all", boolSort)), assertions)
    }

    private fun KContext.expectedSeqReplaceAll(): List<KExpr<KBoolSort>> {
        val sort = mkSeqSort(intSort)
        val x = mkConst("x", sort)
        val y = mkConst("y", sort)
        return listOf(mkEq(mkSeqReplaceAll(x, y, x), y))
    }

    companion object {
        private val sampleSeqReplaceAll = """
            (declare-const x (Seq Int))
            (declare-const y (Seq Int))
            (assert (= (seq.replace_all x y x) y))
        """.trimIndent()

        private val sampleGlobalDeclarations = """
            (set-option :global-declarations true)
            (set-option :produce-models true)
            (declare-const x Int)
            (assert (= x 0))
        """.trimIndent()

        // A quoted symbol is a plain name, and comments may hold anything
        private val sampleQuoted = """
            ; (set-option :global-declarations true) seq.replace_all "
            (declare-const |seq.replace_all| Bool)
            (assert |seq.replace_all|)
        """.trimIndent()

        private val sampleSimple = """
            (declare-fun x () Int)
            (declare-fun y () Int)
            (assert (>= x y))
            (assert (>= y x))
        """.trimIndent()

        private val samplePushPop = """
            (declare-fun x () Int)
            (declare-fun y () Int)
            (assert (>= x y))
            (push)
            (assert (>= y x))
            (pop)
        """.trimIndent()
    }
}
