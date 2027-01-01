import dev.detekt.gradle.extensions.DetektExtension

plugins {
    id("agent.kotlin")
}

extensions.configure<DetektExtension> {
    source.from("src/smoke/kotlin")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

val smoke = sourceSets.create("smoke") {
    compileClasspath += sourceSets["main"].output + configurations["compileClasspath"]
}

dependencies {
    "smokeRuntimeOnly"(project(path))
    "smokeRuntimeOnly"(project(":natives"))
    "smokeRuntimeOnly"("org.slf4j:slf4j-jdk14:${libs.findLibrary("slf4j-api").get().get().version}")
}

val smokeJar = tasks.register<Jar>("smokeJar") {
    description = "The program that loads the native library and simulates a tick."
    archiveClassifier = "smoke"
    from(smoke.output)
}

tasks.register<Sync>("smokeJars") {
    description = "The smoke program with the jars it runs with, for java -cp '<folder>/*'."
    group = "build"
    from(smokeJar)
    from(configurations["smokeRuntimeClasspath"])
    into(layout.buildDirectory.dir("smoke"))
}
