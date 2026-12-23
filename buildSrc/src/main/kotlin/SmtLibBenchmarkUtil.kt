import org.gradle.api.Project
import org.gradle.api.file.DuplicatesStrategy
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.TaskProvider
import org.gradle.kotlin.dsl.register
import java.io.File

fun Project.mkSmtLibBenchmarkTestData(name: String): TaskProvider<Sync> {
    val archive = layout.buildDirectory.file("smtLibBenchmark/$name/$name.zip")
    val fetch = tasks.register("downloadSmtLib-$name") {
        description = "Download the $name SMT-LIB archive."
        outputs.file(archive)
        doLast { download("$BENCHMARK_REPO_URL/zip/$name.zip", archive.get().asFile) }
    }
    return tasks.register<Sync>("smtLibBenchmark-$name") {
        description = "Prepare the $name SMT-LIB benchmarks."
        from(zipTree(fetch.map { it.outputs.files.singleFile }))
        include("**/*.smt2")
        eachFile { path = "${name}_${this.name}" }
        includeEmptyDirs = false
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
        into(layout.buildDirectory.dir("smtLibBenchmark/$name/data"))
    }
}

fun Project.downloadPreparedSmtLibBenchmarkTestData(downloadPath: File, testDataPath: File, version: String) =
    tasks.register("downloadPreparedSmtLibBenchmarkTestData") {
        description = "Unpack the prepared SMT-LIB dataset."
        inputs.property("revision", version)
        outputs.dir(testDataPath)
        doLast {
            val benchmarksUrl = "https://github.com/UnitTestBot/ksmt/releases/download/$version/benchmarks.zip"

            download(benchmarksUrl, downloadPath)

            copy {
                from(zipTree(downloadPath))
                into(testDataPath)
                duplicatesStrategy = DuplicatesStrategy.EXCLUDE
            }
        }
    }

private const val BENCHMARK_REPO_URL = "http://smt-lib.loria.fr"
