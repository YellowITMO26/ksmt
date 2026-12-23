package io.ksmt.solver.z3

import com.microsoft.z3.BoolExpr
import com.microsoft.z3.Context
import com.microsoft.z3.Z3Exception
import io.ksmt.KContext
import io.ksmt.expr.KExpr
import io.ksmt.parser.KSMTLibParseException
import io.ksmt.parser.KSMTLibParser
import io.ksmt.sort.KBoolSort
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.absolutePathString
import kotlin.io.path.readBytes

class KZ3SMTLibParser(private val ctx: KContext) : KSMTLibParser {
    override fun parse(smtLibFile: Path): List<KExpr<KBoolSort>> = parseOrRewrite(
        parser = {
            parseSMTLIB2File(
                smtLibFile.absolutePathString(),
                emptyArray(),
                emptyArray(),
                emptyArray(),
                emptyArray()
            )
        },
        readText = { smtLibFile.readUtf8OrNull() }
    )

    override fun parse(smtLibString: String): List<KExpr<KBoolSort>> = parseOrRewrite(
        parser = { parseString(smtLibString) },
        readText = { smtLibString }
    )

    /**
     * Z3 parses the original input. The input is read and rewritten by [KZ3SMTLibRewriter]
     * only if Z3 rejects it because of a construct the rewriter handles.
     * */
    private fun parseOrRewrite(
        parser: Context.() -> Array<BoolExpr>,
        readText: () -> String?
    ): List<KExpr<KBoolSort>> = try {
        parse(parser)
    } catch (ex: Z3Exception) {
        val text = if (KZ3SMTLibRewriter.canRewriteAfter(ex)) readText() else null
        val rewritten = text?.let { KZ3SMTLibRewriter.rewriteOrNull(it) } ?: throw KSMTLibParseException(ex)
        parseRewritten(rewritten, ex)
    }

    /**
     * Errors in the [rewritten] text may not match the input, so the [originalError] is reported.
     * */
    private fun parseRewritten(rewritten: String, originalError: Z3Exception): List<KExpr<KBoolSort>> = try {
        parse { parseString(rewritten) }
    } catch (ex: Z3Exception) {
        originalError.addSuppressed(ex)
        throw KSMTLibParseException(originalError)
    }

    private fun parse(parser: Context.() -> Array<BoolExpr>): List<KExpr<KBoolSort>> =
        KZ3Context(ctx).use {
            it.convertAssertions(it.nativeContext.parser().toList())
        }

    private fun Context.parseString(smtLib: String): Array<BoolExpr> = parseSMTLIB2String(
        smtLib,
        emptyArray(),
        emptyArray(),
        emptyArray(),
        emptyArray()
    )

    /**
     * Null when the file can't be read, or is not valid UTF-8 and decoding would change its names.
     * */
    private fun Path.readUtf8OrNull(): String? = try {
        readBytes().decodeToString(throwOnInvalidSequence = true)
    } catch (_: IOException) {
        null
    }

    private fun KZ3Context.convertAssertions(assertions: List<BoolExpr>): List<KExpr<KBoolSort>> {
        val converter = KZ3ExprConverter(ctx, this)
        return with(converter) { assertions.map { nativeContext.unwrapAST(it).convertExpr() } }
    }

    companion object {
        init {
            // ensure z3 native library is loaded
            KZ3Solver(KContext()).close()
        }
    }
}
