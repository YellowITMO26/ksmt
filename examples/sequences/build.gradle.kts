plugins {
    kotlin("jvm") version "1.7.20"
    application
}

repositories {
    mavenCentral()
}

dependencies {
    // The version is nominal: the included build (see settings.gradle.kts) provides these modules
    implementation("io.ksmt:ksmt-core:0.6.7")
    implementation("io.ksmt:ksmt-z3:0.6.7")
    implementation("io.ksmt:ksmt-cvc5:0.6.7")
}

kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("SequencesExampleKt")
}
