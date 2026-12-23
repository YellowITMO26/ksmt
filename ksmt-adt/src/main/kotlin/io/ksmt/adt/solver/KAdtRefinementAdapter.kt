package io.ksmt.adt.solver

import io.ksmt.KContext
import io.ksmt.solver.KAdtSolverOptions
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration

/** Adds ADT theory support to a solver without native algebraic datatypes. */
class KAdtRefinementAdapter<Config : KSolverConfiguration>(
    solver: KSolver<Config>,
    ctx: KContext,
    options: KAdtSolverOptions = KAdtSolverOptions.Default
) : KSolver<Config> by KSnapshotSolver(solver, ctx, options, adtStrategies(options))
