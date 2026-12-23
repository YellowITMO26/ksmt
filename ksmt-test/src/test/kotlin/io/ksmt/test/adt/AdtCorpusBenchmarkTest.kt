package io.ksmt.test.adt

import io.ksmt.KContext
import io.ksmt.solver.KSolver
import io.ksmt.solver.KSolverStatus
import io.ksmt.solver.bitwuzla.KBitwuzlaSolver
import io.ksmt.solver.cvc5.KCvc5Solver
import io.ksmt.solver.runner.KSolverRunnerManager
import io.ksmt.solver.yices.KYicesSolver
import io.ksmt.solver.z3.KZ3SMTLibParser
import io.ksmt.solver.z3.KZ3Solver
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Set KSMT_ADT_CORPUS to sample or full and run with --rerun. Reports are flushed per query. */
@EnabledIfEnvironmentVariable(named = "KSMT_ADT_CORPUS", matches = "sample|full")
class AdtCorpusBenchmarkTest {
    private val status = Regex("""\(set-info\s+:status\s+(sat|unsat)\s*\)""")
    private val kernel = "v2"

    private fun cases(): List<Pair<File, String>> {
        val filter = Regex(System.getenv("KSMT_ADT_FILTER") ?: ".*")
        val dir = System.getenv("KSMT_ADT_CORPUS_DIR") ?: "testData/data"
        val prefix = System.getenv("KSMT_ADT_PREFIX") ?: "QF_DT_"
        val files = File(dir).listFiles().orEmpty()
            .filter { it.name.startsWith(prefix) && it.extension == "smt2" }.sortedBy { it.name }
        val groups = files.mapNotNull { file ->
            status.find(file.readText())?.let { file to it.groupValues[1].uppercase() }
        }.groupBy { it.second }
        return groups.values.flatMap { group ->
            if (System.getenv("KSMT_ADT_CORPUS") == "full") group else {
                require(group.size >= 20)
                List(20) { group[it * (group.size - 1) / 19] }
            }
        }.filter { filter.containsMatchIn(it.first.name) }.also { require(it.isNotEmpty()) }
    }

    @Test
    fun compare() {
        val cases = cases()
        val repeats = (System.getenv("KSMT_ADT_REPEAT") ?: "1").toInt().also { require(it > 0) }
        val suffix = if (repeats > 1) "-repeat$repeats" else ""
        val reportName = System.getenv("KSMT_ADT_REPORT") ?: "adt-$kernel$suffix"
        val report = File("build/reports/$reportName.tsv")
        report.parentFile.mkdirs()
        var errors = 0
        KSolverRunnerManager(workerPoolSize = 1).use { manager ->
            val factories = linkedMapOf<String, (KContext) -> KSolver<*>>(
                "yices" to { manager.createSolver(it, KYicesSolver::class) },
                "bitwuzla" to { manager.createSolver(it, KBitwuzlaSolver::class) }
            )
            if (System.getenv("KSMT_ADT_NATIVE") == "true") {
                factories["z3"] = { manager.createSolver(it, KZ3Solver::class) }
                factories["cvc5"] = { manager.createSolver(it, KCvc5Solver::class) }
            }
            report.writeText("kernel\tbackend\tfile\tsha256\trepeat\texpected\tactual\tdetail\tassertMs\tcheckMs\tevalMs\n")
            for ((file, expected) in cases) {
                val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                    .joinToString("") { "%02x".format(it) }
                repeat(repeats) { round ->
                    for ((backend, create) in factories) {
                        val row = mutableListOf(kernel, backend, file.name, hash, round.toString(), expected)
                        try {
                            measure(file, create, row)
                        } catch (e: Exception) {
                            row.subList(6, row.size).clear()
                            row.add("ERROR")
                            row.add(e.toString().lineSequence().first())
                        }
                        report.appendText(row.joinToString("\t") + "\n")
                        if (row[6] !in setOf(expected, "UNKNOWN") || row[7] == "invalid") errors++
                    }
                }
            }
        }
        if (System.getenv("KSMT_ADT_ALLOW_ERRORS") != "true") {
            check(errors == 0) { "$errors incorrect answers, errors or invalid models; see $report" }
        }
    }

    @OptIn(kotlin.time.ExperimentalTime::class)
    private fun measure(file: File, create: (KContext) -> KSolver<*>, row: MutableList<String>) {
        KContext(simplificationMode = KContext.SimplificationMode.NO_SIMPLIFY).use { ctx ->
            val formulas = KZ3SMTLibParser(ctx).parse(file.toPath())
            require(formulas.isNotEmpty())
            create(ctx).use { solver ->
                val start = TimeSource.Monotonic.markNow()
                solver.assert(formulas)
                val asserted = start.elapsedNow()
                val actual = solver.check(5.seconds)
                val checked = start.elapsedNow()
                val detail = when (actual) {
                    KSolverStatus.UNKNOWN -> solver.reasonOfUnknown()
                    KSolverStatus.UNSAT -> "-"
                    KSolverStatus.SAT -> solver.model().detach().use { model ->
                        if (formulas.all { model.eval(it, true) == ctx.trueExpr }) "valid" else "invalid"
                    }
                }
                val evaluated = start.elapsedNow()
                row.addAll(listOf(actual.name, detail))
                val times = listOf(asserted, checked - asserted, evaluated - checked)
                row.addAll(times.map { "${it.inWholeMicroseconds / 1000.0}" })
            }
        }
    }
}
