plugins {
    id("io.ksmt.ksmt-base")
    id("me.champeau.jmh") version "0.6.8"
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(project(":ksmt-core"))
    implementation(project(":ksmt-z3"))
    implementation(project(":ksmt-cvc5"))
    implementation(project(":ksmt-bitwuzla"))
    implementation(project(":ksmt-yices"))
    implementation(project(":ksmt-runner"))
    implementation(project(":ksmt-symfpu"))

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.6.4")
    implementation(kotlin("reflect"))

    testImplementation("org.junit.jupiter:junit-jupiter-params:5.8.2")

    jmh("org.openjdk.jmh:jmh-core:1.36")
    jmh("org.openjdk.jmh:jmh-generator-annprocess:1.36")
}

val runBenchmarksBasedTests = project.booleanProperty("runBenchmarksBasedTests") ?: false

// Split all benchmarks test data on a several [benchmarkChunkMaxSize] sized chunks
val benchmarkChunkMaxSize = project.intProperty("benchmarkChunkSize") ?: Int.MAX_VALUE
// Use only a [benchmarkChunk] chunk of test data
val benchmarkChunk = project.intProperty("benchmarkChunk") ?: 0

// Use only benchmarks whose name starts with the given prefix (e.g. SEQ_)
val benchmarkNamePrefix = project.stringProperty("benchmarkNamePrefix") ?: ""

// Size of each of the test worker and solver worker process pools
val benchmarkWorkerPoolSize = project.intProperty("benchmarkWorkerPoolSize") ?: 4

// use benchmarks from testData directory instead of downloading
val usePreparedBenchmarks = project.booleanProperty("usePreparedBenchmarks") ?: true

// skip big benchmarks to achieve faster tests build and run time
val skipBigBenchmarks = project.booleanProperty("skipBigBenchmarks") ?: true

val smtLibBenchmarks = listOfNotNull(
    "QF_ALIA", // 12M
    "QF_AUFLIA", // 1.5M
    if (!skipBigBenchmarks) "QF_LIA" else null, // 5.2G
    "QF_LIRA", // 500K
    if (!skipBigBenchmarks) "QF_LRA" else null, // 1.1G
    if (!skipBigBenchmarks) "QF_UF" else null, // 100M
    "QF_UFLIA",// 1.3M
    if (!skipBigBenchmarks) "QF_UFLRA" else null, // 422M
    "ALIA", // 400K
    "AUFLIA", // 12M
    "AUFLIRA", // 19M
    "LIA", // 1.2M
    "LRA", // 4.5M
    "UFLIA", // 64M
    "UFLRA", // 276K
    if (!skipBigBenchmarks) "BV" else null, // 847M
    "QF_ABV", // 253M
    if (!skipBigBenchmarks) "QF_BV" else null,// 12.3G
    "ABVFP", // 276K
    "BVFP", // 400K
    "FP", // 1M
    "QF_ABVFP", // 13M
    "QF_BVFP", // 7M
    "QF_BVFPLRA", // 300K
    "QF_FPLRA", // 250K
    "QF_FP", // 30M
    if (!skipBigBenchmarks) "UFNIA" else null, //112M
    "UF", //47M
    "UFBV", //13M
    "NIA", //13K
    "NRA", //4.2M
    "AUFNIA", //3.1K
    "AUFNIRA", //4.6M
    "QF_UFNIA", //583K
    "QF_UFNRA", //186K
    "QF_UFBV", //37M
    if (!skipBigBenchmarks) "QF_NIA" else null, //281M
    "QF_NIRA", //139K
    if (!skipBigBenchmarks) "QF_NRA" else null, //182M
    "QF_ANIA", //2.1M
    "QF_AUFBV", //1.1M
    "QF_AUFNIA", //531K
)

val testDataDir = projectDir.resolve("testData")
val unpackedTestDataDir = providers.gradleProperty("benchmarkDataDir").orNull?.let { file(it) }
    ?: testDataDir.resolve("data")
val downloadedTestData = testDataDir.resolve("testData.zip")

val smtLibBenchmarkTestDataDownload = smtLibBenchmarks.map { mkSmtLibBenchmarkTestData(it) }
// Sequence benchmarks from the cvc5 regression suite (https://github.com/cvc5/cvc5, tag cvc5-1.3.4, BSD-3-Clause).
// See seq-benchmarks.txt for the allowlist.
val seqBenchmarkTestData = mkSeqBenchmarkTestData(projectDir.resolve("seq-benchmarks.txt"))

val benchmarkData = layout.buildDirectory.dir("benchmarks/testData")
val prepareTestData by tasks.registering(Sync::class) {
    description = "Combine sequence regressions and SMT-LIB benchmarks."
    from(seqBenchmarkTestData)
    if (usePreparedBenchmarks) {
        inputs.dir(unpackedTestDataDir)
        from(unpackedTestDataDir)
    } else {
        from(smtLibBenchmarkTestDataDownload)
    }
    into(benchmarkData)
    duplicatesStrategy = DuplicatesStrategy.FAIL
}

val testDataRevision = project.stringProperty("testDataRevision") ?: "no-revision"
val downloadPreparedBenchmarksTestData = downloadPreparedSmtLibBenchmarkTestData(
    downloadPath = downloadedTestData,
    testDataPath = testDataDir.resolve("data"),
    version = testDataRevision
)

fun Test.useBenchmarks(chunk: Int, size: Int, prefix: String) {
    inputs.files(prepareTestData)
    environment("benchmarkDataDir", benchmarkData.get().asFile.absolutePath)
    val settings = mapOf(
        "benchmarkChunkMaxSize" to size,
        "benchmarkChunk" to chunk,
        "benchmarkNamePrefix" to prefix,
        "benchmarkWorkerPoolSize" to benchmarkWorkerPoolSize,
    )
    inputs.properties(settings)
    environment(settings)
    project.stringProperty("benchmarkTestMaxHeap")?.let { maxHeapSize = it }
    inputs.property("benchmarkHeap", providers.gradleProperty("benchmarkTestMaxHeap").orElse("default"))
}

tasks.test {
    if (runBenchmarksBasedTests) {
        useBenchmarks(benchmarkChunk, benchmarkChunkMaxSize, benchmarkNamePrefix)
    } else {
        exclude("io/ksmt/test/benchmarks/**")
        testLogging.showStandardStreams = true
        outputs.upToDateWhen { false }
    }
}

/**
 * Merge all binary test reports starting with `testReportMergePrefix`
 * from the `reports` directory into a single HTML report.
 * Used in CI in a combination with [benchmarkChunk].
 * */
tasks.register<TestReport>("mergeTestReports") {
    description = "Merge binary test results from CI chunks."
    val mergePrefix = stringProperty("testReportMergePrefix")
    if (mergePrefix != null) {
        destinationDirectory.set(rootDir.resolve(mergePrefix))
        val reports = rootDir.resolve("reports").listFiles { f: File -> f.name.startsWith(mergePrefix) }
        testResults.from(reports.orEmpty().toList())
    }
}

jmh {
    stringProperty("jmhIncludes")?.let { includes.add(it) }
}
