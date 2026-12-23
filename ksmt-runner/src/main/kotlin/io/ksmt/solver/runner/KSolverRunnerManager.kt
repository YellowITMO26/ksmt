package io.ksmt.solver.runner

import com.jetbrains.rd.util.lifetime.isNotAlive
import kotlinx.coroutines.runBlocking
import io.ksmt.KContext
import io.ksmt.runner.core.KsmtWorkerArgs
import io.ksmt.runner.core.KsmtWorkerFactory
import io.ksmt.runner.core.KsmtWorkerPool
import io.ksmt.runner.core.KsmtWorkerSession
import io.ksmt.runner.core.RdServer
import io.ksmt.runner.core.WorkerInitializationFailedException
import io.ksmt.runner.generated.ConfigurationBuilder
import io.ksmt.runner.generated.createConfigConstructor
import io.ksmt.runner.generated.createConfigurationBuilder
import io.ksmt.runner.generated.models.SolverProtocolModel
import io.ksmt.runner.generated.models.SolverType
import io.ksmt.runner.generated.solverType
import io.ksmt.solver.KAdtCapability
import io.ksmt.solver.KAdtSolverOptions
import io.ksmt.solver.KAdtSupportKind
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverConfiguration
import io.ksmt.solver.KSolverException
import kotlin.reflect.KClass
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

open class KSolverRunnerManager(
    workerPoolSize: Int = DEFAULT_WORKER_POOL_SIZE,
    private val hardTimeout: Duration = DEFAULT_HARD_TIMEOUT,
    workerProcessIdleTimeout: Duration = DEFAULT_WORKER_PROCESS_IDLE_TIMEOUT
) : AutoCloseable {
    private val workers = KsmtWorkerPool(
        maxWorkerPoolSize = workerPoolSize,
        initializationTimeout = SOLVER_WORKER_INITIALIZATION_TIMEOUT,
        workerProcessIdleTimeout = workerProcessIdleTimeout,
        workerFactory = object : KsmtWorkerFactory<SolverProtocolModel> {
            override val childProcessEntrypoint = KSolverWorkerProcess::class
            override fun mkWorker(id: Int, process: RdServer) = KSolverWorker(id, process)
            override fun updateArgs(args: KsmtWorkerArgs): KsmtWorkerArgs = args
        }
    )

    private val customSolvers = hashMapOf<String, CustomSolverInfo>()
    private val customSolversConfiguration = hashMapOf<CustomSolverInfo, ConfigurationBuilder<KSolverConfiguration>>()

    override fun close() {
        workers.terminate()
    }

    fun <C : KSolverConfiguration> createSolver(
        ctx: KContext,
        solver: KClass<out KSolver<C>>,
        adtOptions: KAdtSolverOptions = KAdtSolverOptions.Default
    ): KSolverRunner<C> {
        if (workers.lifetime.isNotAlive) {
            throw KSolverException("Solver runner manager is terminated")
        }
        val solverType = solver.solverType
        val customSolverInfo = if (solverType == SolverType.Custom) {
            customSolvers[solver.java.name] ?: error("Solver $solver was not registered")
        } else {
            null
        }
        val spec = KSolverRunnerSpec(solverType, customSolverInfo, adtOptions)
        if (solverType != SolverType.Custom) {
            return KSolverRunner(this, ctx, solverType.createConfigurationBuilder(), spec)
        }

        return createCustomSolver(ctx, spec)
    }

    private fun <C : KSolverConfiguration> createCustomSolver(
        ctx: KContext,
        spec: KSolverRunnerSpec
    ): KSolverRunner<C> {
        val solverInfo = spec.customSolverInfo ?: error("Custom solver info is missing")

        val configurationBuilderCreator = customSolversConfiguration.getOrPut(solverInfo) {
            createConfigConstructor(solverInfo.configurationQualifiedName)
        }

        @Suppress("UNCHECKED_CAST")
        return KSolverRunner(
            manager = this,
            ctx = ctx,
            configurationBuilder = configurationBuilderCreator as ConfigurationBuilder<C>,
            spec = spec
        )
    }

    fun <C : KSolverConfiguration> registerSolver(
        solver: KClass<out KSolver<C>>,
        configurationBuilder: KClass<out C>,
        adtCapability: KAdtCapability? = null
    ) {
        require(adtCapability == null || adtCapability.solver == solver) { "ADT capability solver mismatch" }
        require(adtCapability == null || adtCapability.supportKind == KAdtSupportKind.Native) {
            "Custom refined ADT solvers must provide native ADT handling themselves"
        }
        val solverQualifiedName = solver.java.name
        val configBuilderQualifiedName = configurationBuilder.java.name

        customSolvers[solverQualifiedName] = CustomSolverInfo(
            solverQualifiedName, configBuilderQualifiedName, adtCapability
        )
    }

    internal suspend fun createSolverExecutorAsync(
        ctx: KContext,
        spec: KSolverRunnerSpec
    ) = createSolverExecutor(
        ctx = ctx,
        spec = spec,
        getWorker = { workers.getOrCreateFreeWorker() },
        initSolverRunner = { solverSpec -> initSolverAsync(solverSpec) }
    )

    internal fun createSolverExecutorSync(
        ctx: KContext,
        spec: KSolverRunnerSpec
    ) = createSolverExecutor(
        ctx = ctx,
        spec = spec,
        getWorker = { runBlocking { workers.getOrCreateFreeWorker() } },
        initSolverRunner = { solverSpec -> initSolverSync(solverSpec) }
    )

    @Suppress("LongParameterList")
    private inline fun createSolverExecutor(
        ctx: KContext,
        spec: KSolverRunnerSpec,
        getWorker: () -> KsmtWorkerSession<SolverProtocolModel>,
        initSolverRunner: KSolverRunnerExecutor.(KSolverRunnerSpec) -> Unit
    ): KSolverRunnerExecutor {
        val worker = try {
            getWorker()
        } catch (ex: WorkerInitializationFailedException) {
            throw KSolverExecutorWorkerInitializationException(ex)
        }
        worker.astSerializationCtx.initCtx(ctx)
        worker.lifetime.onTermination { worker.astSerializationCtx.resetCtx() }
        return KSolverRunnerExecutor(hardTimeout, worker).also {
            it.initSolverRunner(spec)
        }
    }

    data class CustomSolverInfo(
        val solverQualifiedName: String,
        val configurationQualifiedName: String,
        val adtCapability: KAdtCapability?
    )

    companion object {
        const val DEFAULT_WORKER_POOL_SIZE = 1
        val DEFAULT_HARD_TIMEOUT = 10.seconds
        val DEFAULT_WORKER_PROCESS_IDLE_TIMEOUT = 100.seconds
        val SOLVER_WORKER_INITIALIZATION_TIMEOUT = 15.seconds
    }
}
