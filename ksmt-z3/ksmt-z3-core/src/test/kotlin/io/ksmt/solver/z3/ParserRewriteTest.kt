package io.ksmt.solver.z3

import io.ksmt.KContext
import io.ksmt.expr.KExpr
import io.ksmt.parser.KSMTLibParseException
import io.ksmt.sort.KBoolSort
import java.nio.charset.Charset
import java.nio.file.Files
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * SMT-LIB that Z3 accepts must reach Z3 as it is.
 * It is rewritten only after Z3 rejects `seq.replace_all` or `:global-declarations`.
 * */
class ParserRewriteTest {
    private val ctx = KContext()

    @Test
    fun testReplacementCannotBeCapturedByAUserFunction() {
        for (name in listOf("str.replace_all", "|str.replace_all|")) {
            val source = """
                (define-fun $name ((a (Seq Int)) (b (Seq Int)) (c (Seq Int))) (Seq Int) (seq.unit 1))
                (declare-const x (Seq Int))
                (assert (distinct (seq.replace_all x x x) x))
            """
            assertFailsWith<KSMTLibParseException> { parse(source) }
            assertFailsWith<KSMTLibParseException> { parseFile(source, Charsets.UTF_8) }
        }
    }

    @Test
    fun testNonUtf8NamesStayDifferent() {
        val assertions = parseFile(
            """
            (declare-const x Int)
            (assert (let ((|é| 1)) (let ((|è| 2)) (= |é| x))))
            """,
            Charsets.ISO_8859_1
        )
        assertEquals(listOf(with(ctx) { mkEq(mkIntNum(1), mkConst("x", intSort)) }), assertions)
    }

    @Test
    fun testUserFunctionNamedSeqReplaceAllKeepsItsName(): Unit = with(ctx) {
        val f = mkFuncDecl("seq.replace_all", intSort, listOf(intSort))
        val expected = listOf(mkEq(f.apply(listOf(mkIntNum(1))), mkIntNum(2)))

        assertEquals(
            expected,
            parse("(declare-fun seq.replace_all (Int) Int) (assert (= (seq.replace_all 1) 2))")
        )
        // A quoted symbol is the same symbol
        assertEquals(
            expected,
            parse("(declare-fun |seq.replace_all| (Int) Int) (assert (= (seq.replace_all 1) 2))")
        )
    }

    @Test
    fun testMisusedUserFunctionIsNotRewritten() {
        val error = assertFailsWith<KSMTLibParseException> {
            parse("(declare-fun seq.replace_all (Int) Int) (assert (= (seq.replace_all true) 2))")
        }
        assertContains(error.cause?.message.orEmpty(), "unknown constant seq.replace_all")
    }

    /**
     * Without the option `f` would silently resolve to the outer overload after `pop`.
     * */
    @Test
    fun testGlobalDeclarationsWithScopesAreRejected() {
        val error = assertFailsWith<KSMTLibParseException> {
            parse(
                """
                (set-option :global-declarations true)
                (declare-fun f (Real) Real)
                (push)
                (declare-fun f (Int) Real)
                (pop)
                (assert (> (f 1) 0.0))
                """
            )
        }
        assertContains(error.cause?.message.orEmpty(), "global-decls")
    }

    @Test
    fun testBothConstructsAreRewrittenTogether() {
        val text = """
            (set-option :global-declarations true)
            (declare-const x (Seq Int))
            (assert (= (seq.replace_all x x x) x))
        """
        assertEquals(parse("(declare-const x (Seq Int)) (assert (= (str.replace_all x x x) x))"), parse(text))
        assertEquals(parse(text), parseFile(text, Charsets.UTF_8))
    }

    @Test
    fun testOnlyAppliedNamesChangeAcrossCommentsAndQuotedText() {
        val layout = "; seq.replace_all (push)\r\n"
        val quoted = """|x seq.replace_all| "text""seq.replace_all" """
        val input = "(set-option ${layout}:global-declarations true)($layout" +
            "seq.replace_all ${quoted}x)"
        assertEquals("(${layout}str.replace_all ${quoted}x)", KZ3SMTLibRewriter.rewriteOrNull(input))
    }

    @Test
    fun testNonUtf8FileIsNotRewritten() {
        val error = assertFailsWith<KSMTLibParseException> {
            parseFile(
                """
                (declare-const |é| (Seq Int))
                (assert (= (seq.replace_all |é| |é| |é|) |é|))
                """,
                Charsets.ISO_8859_1
            )
        }
        assertContains(error.cause?.message.orEmpty(), "unknown constant seq.replace_all")
    }

    private fun parse(text: String): List<KExpr<KBoolSort>> = KZ3SMTLibParser(ctx).parse(text)

    private fun parseFile(text: String, charset: Charset): List<KExpr<KBoolSort>> {
        val file = Files.createTempFile("parser-rewrite", ".smt2")
        return try {
            file.writeBytes(text.toByteArray(charset))
            KZ3SMTLibParser(ctx).parse(file)
        } finally {
            Files.delete(file)
        }
    }
}
