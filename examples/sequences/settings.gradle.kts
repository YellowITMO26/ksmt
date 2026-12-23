rootProject.name = "ksmt-sequences-example"

// Sequences are not published yet, so build KSMT from the sources of this repository.
// Gradle substitutes the io.ksmt:* dependencies below with the projects of the included build.
includeBuild("../..")
