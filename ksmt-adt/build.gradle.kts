plugins {
    id("io.ksmt.ksmt-base")
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(project(":ksmt-core"))

    testImplementation(project(":ksmt-z3"))
    testImplementation(project(":ksmt-cvc5"))
    testImplementation(project(":ksmt-yices"))
    testImplementation(project(":ksmt-bitwuzla"))
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])

            addKsmtPom()
            addSourcesAndJavadoc(project)
            signKsmtPublication(project)
        }
    }
}
