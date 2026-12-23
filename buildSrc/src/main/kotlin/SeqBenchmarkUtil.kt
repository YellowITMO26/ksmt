import org.gradle.api.Project
import org.gradle.api.file.DuplicatesStrategy
import java.io.File

/**
 * Sequence benchmarks taken from the cvc5 regression suite.
 *
 * Source: https://github.com/cvc5/cvc5, tag `cvc5-1.3.4` ([CVC5_BENCHMARKS_TAG]), directory `test/regress/cli`.
 * License: BSD-3-Clause (see `COPYING` in the cvc5 repository).
 *
 * The cvc5 source archive is downloaded once and cached. Every benchmark included by the [allowlist]
 * (see [parseSeqBenchmarkAllowlist] for the format) is copied unchanged into the test data
 * as `SEQ_cvc5_<path relative to test/regress/cli with / replaced by _>`.
 * Names of the benchmarks marked out-of-bounds are listed in [SEQ_OUT_OF_BOUNDS_LIST] next to them.
 * */
fun Project.mkSeqBenchmarkTestData(allowlist: File) = tasks.register("seqBenchmark-cvc5") {
    description = "Extract the selected cvc5 sequence regressions."
    inputs.file(allowlist)
    inputs.property("cvc5Version", CVC5_BENCHMARKS_TAG)
    val output = layout.buildDirectory.dir("seqBenchmark/data")
    outputs.dir(output)
    doLast {
        val downloadDir = layout.buildDirectory.get().asFile.resolve("seqBenchmark")
        val archive = downloadDir.resolve("$CVC5_BENCHMARKS_TAG.zip")
        download(CVC5_BENCHMARKS_URL, archive)

        val benchmarks = parseSeqBenchmarkAllowlist(allowlist.readLines()).filter { it.included }

        val testData = output.get().asFile
        testData.mkdirs()

        // Remove previously copied benchmarks to keep test data in sync with the allowlist
        testData.listFiles { f: File -> f.name.startsWith(SEQ_CVC5_BENCHMARK_PREFIX) }?.forEach { it.delete() }

        val benchmarkBySourcePath = benchmarks.associateBy { "$CVC5_REGRESS_DIR/${it.path}" }
        copy {
            from(zipTree(archive)) {
                include(benchmarkBySourcePath.keys)
                eachFile {
                    path = benchmarkBySourcePath.getValue(path).testDataName
                }
            }
            into(testData)
            includeEmptyDirs = false
            duplicatesStrategy = DuplicatesStrategy.FAIL
        }

        val missing = benchmarks.filterNot { testData.resolve(it.testDataName).exists() }
        check(missing.isEmpty()) {
            "Sequence benchmarks not found in cvc5 $CVC5_BENCHMARKS_TAG: ${missing.map { it.path }}"
        }

        // Benchmark tests read the out-of-bounds marks from here
        val outOfBounds = benchmarks.filter { it.outOfBoundsSemantics }.map { it.testDataName }
        testData.resolve(SEQ_OUT_OF_BOUNDS_LIST).writeText(outOfBounds.joinToString("\n"))
    }
}

/**
 * Parse the allowlist of cvc5 sequence benchmarks. One benchmark per line, `#` starts a comment.
 * ```
 * regress0/seq/seq-ex2.smt2                                   -- used as is
 * regress0/seq/seq-nth-undef-unsat.smt2 | out-of-bounds       -- used, expected status relies on out-of-bounds semantics
 * regress0/seq/rev.smt2 | excluded: seq.rev is not supported  -- not used, with a reason
 * ```
 * Paths are relative to `test/regress/cli` in the cvc5 repository.
 * */
fun parseSeqBenchmarkAllowlist(lines: List<String>): List<SeqBenchmarkEntry> {
    val entries = lines.mapIndexedNotNull { idx, rawLine ->
        val line = rawLine.substringBefore('#').trim()
        if (line.isEmpty()) return@mapIndexedNotNull null

        val path = line.substringBefore('|').trim()
        val marker = line.substringAfter('|', missingDelimiterValue = "").trim()
        check(path.endsWith(".smt2")) { "Line ${idx + 1}: not an smt2 benchmark: $path" }

        when {
            marker.isEmpty() -> SeqBenchmarkEntry(path, outOfBoundsSemantics = false, exclusionReason = null)
            marker == OUT_OF_BOUNDS_MARKER -> SeqBenchmarkEntry(path, outOfBoundsSemantics = true, exclusionReason = null)
            marker.startsWith(EXCLUDED_MARKER) -> {
                val reason = marker.removePrefix(EXCLUDED_MARKER).trim()
                check(reason.isNotEmpty()) { "Line ${idx + 1}: exclusion without a reason: $path" }
                SeqBenchmarkEntry(path, outOfBoundsSemantics = false, exclusionReason = reason)
            }

            else -> error("Line ${idx + 1}: unknown marker '$marker' for $path")
        }
    }

    val duplicates = entries.groupBy { it.path }.filterValues { it.size > 1 }.keys
    check(duplicates.isEmpty()) { "Duplicated sequence benchmarks: $duplicates" }

    return entries
}

data class SeqBenchmarkEntry(
    val path: String,
    val outOfBoundsSemantics: Boolean,
    val exclusionReason: String?,
) {
    val included: Boolean get() = exclusionReason == null

    val testDataName: String get() = SEQ_CVC5_BENCHMARK_PREFIX + path.replace('/', '_')
}

const val SEQ_CVC5_BENCHMARK_PREFIX = "SEQ_cvc5_"
const val SEQ_OUT_OF_BOUNDS_LIST = "seq-out-of-bounds-semantics.txt"

private const val OUT_OF_BOUNDS_MARKER = "out-of-bounds"
private const val EXCLUDED_MARKER = "excluded:"

private const val CVC5_BENCHMARKS_TAG = "cvc5-1.3.4"
private const val CVC5_BENCHMARKS_URL = "https://github.com/cvc5/cvc5/archive/refs/tags/$CVC5_BENCHMARKS_TAG.zip"
private const val CVC5_REGRESS_DIR = "cvc5-$CVC5_BENCHMARKS_TAG/test/regress/cli"
