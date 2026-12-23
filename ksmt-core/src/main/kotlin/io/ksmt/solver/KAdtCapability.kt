package io.ksmt.solver

import kotlin.reflect.KClass

/**
 * Kind of the algebraic datatype (ADT) support provided by a solver.
 * */
enum class KAdtSupportKind {
    /**
     * The solver supports ADT natively and consumes ADT AST nodes as is.
     * */
    Native,

    /**
     * The solver has no native ADT support: ADT AST is lowered to the core fragment and
     * the answers are refined with ADT lemmas.
     * */
    Refined
}

/**
 * Per-backend algebraic datatype (ADT) capability descriptor.
 *
 * The feature vocabulary ([KAdtFeature]) and the exception type are shared by all backends,
 * the set of supported features is described here, per backend. There is no global
 * lowest-common-denominator gate: a feature supported by a backend stays available even when
 * another backend cannot support it.
 *
 * A descriptor is declared next to the solver it describes, so the solver class is referenced
 * directly and the backend does not have to be identified by a name.
 * */
class KAdtCapability(
    /**
     * Solver described by this descriptor.
     * */
    val solver: KClass<out KSolver<*>>,
    /**
     * Kind of the ADT support.
     * */
    val supportKind: KAdtSupportKind,
    /**
     * Features supported by the backend.
     * */
    val supportedFeatures: Set<KAdtFeature>,
    /**
     * Human readable notes about backend specific limitations.
     * */
    val notes: String = ""
) {
    /**
     * Check whether [feature] is supported by the backend.
     * */
    fun supports(feature: KAdtFeature): Boolean = feature in supportedFeatures

    /**
     * Filter [features] and return the unsupported ones.
     * */
    fun unsupportedFeatures(features: Iterable<KAdtFeature>): Set<KAdtFeature> =
        features.filterTo(linkedSetOf()) { !supports(it) }

    /**
     * Reject the first unsupported feature from [features] with a
     * [KSolverUnsupportedFeatureException] before the check is performed.
     * */
    fun requireSupported(features: Iterable<KAdtFeature>) {
        val unsupported = unsupportedFeatures(features)
        if (unsupported.isEmpty()) return

        val feature = unsupported.first()
        throw KSolverUnsupportedFeatureException(
            "ADT feature $feature is not supported by solver ${solver.simpleName}" +
                    if (notes.isEmpty()) "" else " ($notes)",
            feature,
            KAdtFeatureReason.UnsupportedByBackend
        )
    }

    override fun toString(): String =
        "KAdtCapability(solver=${solver.simpleName}, kind=$supportKind, " +
                "features=${supportedFeatures.size})"
}
