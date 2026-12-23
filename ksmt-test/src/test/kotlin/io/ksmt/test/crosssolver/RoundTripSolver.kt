package io.ksmt.test.crosssolver

import com.microsoft.z3.Context
import io.github.cvc5.Solver
import io.ksmt.KContext
import io.ksmt.expr.KExpr
import io.ksmt.expr.rewrite.KExprUninterpretedDeclCollector
import io.ksmt.solver.bitwuzla.KBitwuzlaContext
import io.ksmt.solver.bitwuzla.KBitwuzlaExprConverter
import io.ksmt.solver.bitwuzla.KBitwuzlaExprInternalizer
import io.ksmt.solver.cvc5.KCvc5Context
import io.ksmt.solver.cvc5.KCvc5ExprConverter
import io.ksmt.solver.cvc5.KCvc5ExprInternalizer
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.cvc5.KCvc5TermManager
import io.ksmt.solver.yices.KYicesContext
import io.ksmt.solver.yices.KYicesExprConverter
import io.ksmt.solver.yices.KYicesExprInternalizer
import io.ksmt.solver.z3.KZ3Context
import io.ksmt.solver.z3.KZ3ExprConverter
import io.ksmt.solver.z3.KZ3ExprInternalizer
import io.ksmt.solver.z3.KZ3Solver
import io.ksmt.sort.KSort

/**
 * Translates a KSMT expression into a solver's native representation and back.
 * A correct solver bridge produces an expression equivalent to the original.
 * */
interface SolverBridge : AutoCloseable {
    fun <T : KSort> roundTrip(expr: KExpr<T>): KExpr<T>
}

enum class RoundTripSolver(val open: (KContext) -> SolverBridge) {
    Z3(::Z3Bridge),
    CVC5(::Cvc5Bridge),
    BITWUZLA(::BitwuzlaBridge),
    YICES(::YicesBridge)
}

private class Z3Bridge(private val ctx: KContext) : SolverBridge {
    private val nativeCtx: Context = run {
        // Ensure native libraries are loaded
        KZ3Solver(ctx).close()
        Context()
    }

    override fun <T : KSort> roundTrip(expr: KExpr<T>): KExpr<T> {
        val internCtx = KZ3Context(ctx, nativeCtx)
        val convertCtx = KZ3Context(ctx, nativeCtx)

        val internalized = with(KZ3ExprInternalizer(ctx, internCtx)) {
            expr.internalizeExpr()
        }

        // Copy declarations since we have fresh decls
        KExprUninterpretedDeclCollector.collectUninterpretedDeclarations(expr).forEach {
            convertCtx.saveConvertedDecl(internCtx.findInternalizedDecl(it), it)
        }

        return with(KZ3ExprConverter(ctx, convertCtx)) {
            internalized.convertExpr()
        }
    }

    override fun close() = nativeCtx.close()
}

private class Cvc5Bridge(private val ctx: KContext) : SolverBridge {
    private val termManager: KCvc5TermManager = run {
        // Ensure native libraries are loaded
        KCvc5Solver(ctx).close()
        KCvc5TermManager()
    }

    override fun <T : KSort> roundTrip(expr: KExpr<T>): KExpr<T> {
        val internalizationCtx = KCvc5Context(termManager, ctx)
        val conversionCtx = KCvc5Context(termManager, ctx)

        val solver = termManager.builder { Solver(this) }
        val internalizer = KCvc5ExprInternalizer(internalizationCtx, solver)
        val converter = KCvc5ExprConverter(ctx, conversionCtx, solver)

        val internalized = with(internalizer) {
            expr.internalizeExpr()
        }

        // Copy declarations since we have fresh decls
        KExprUninterpretedDeclCollector.collectUninterpretedDeclarations(expr).forEach { decl ->
            internalizationCtx.findInternalizedDecl(decl)?.also {
                conversionCtx.saveConvertedDecl(it, decl)
            }
        }

        return with(converter) {
            internalized.convertExpr()
        }
    }

    override fun close() = termManager.close()
}

private class BitwuzlaBridge(private val ctx: KContext) : SolverBridge {
    private val nativeCtx = KBitwuzlaContext(ctx)

    override fun <T : KSort> roundTrip(expr: KExpr<T>): KExpr<T> {
        val internalized = with(KBitwuzlaExprInternalizer(nativeCtx)) {
            expr.internalizeExpr()
        }

        return with(KBitwuzlaExprConverter(ctx, nativeCtx)) {
            internalized.convertExpr(expr.sort)
        }
    }

    override fun close() = nativeCtx.close()
}

private class YicesBridge(private val ctx: KContext) : SolverBridge {
    private val nativeCtx = KYicesContext()

    override fun <T : KSort> roundTrip(expr: KExpr<T>): KExpr<T> {
        val internalized = with(KYicesExprInternalizer(nativeCtx)) {
            expr.internalizeExpr()
        }

        return with(KYicesExprConverter(ctx, nativeCtx)) {
            internalized.convert(expr.sort)
        }
    }

    override fun close() = nativeCtx.close()
}
