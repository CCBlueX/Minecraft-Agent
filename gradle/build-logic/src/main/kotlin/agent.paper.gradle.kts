// The Paper plugin: compiled with paperweight against Paper in Mojang's names. The plugin jar bundles the
// library modules; Paper downloads the Kotlin libraries listed in plugin.yml. `./gradlew runServer` starts a
// headless dev server with it.
import dev.detekt.gradle.extensions.DetektExtension
import net.ccbluex.agent.build.WalkingCosts
import org.jetbrains.kotlin.gradle.dsl.ExplicitApiMode
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import xyz.jpenilla.runpaper.task.RunServer

plugins {
    id("io.papermc.paperweight.userdev")
    id("xyz.jpenilla.run-paper")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
fun version(name: String) = libs.findVersion(name).get().requiredVersion

dependencies {
    paperweight.paperDevBundle(version("paper"))
}

val sourceSets = extensions.getByType<SourceSetContainer>()

// Coordinates Paper's library loader fetches from Maven Central instead of the plugin jar bundling them
val pluginLibraries = listOf(
    "org.jetbrains.kotlin:kotlin-stdlib:${version("kotlin")}",
    "org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:${version("kotlinx-coroutines")}",
)

val benchmark = sourceSets.create("benchmark") {
    compileClasspath += sourceSets["main"].output + configurations.getByName("compileClasspath")
}

for (name in listOf("processResources", "processBenchmarkResources")) tasks.named<ProcessResources>(name) {
    val properties = mapOf(
        "version" to project.version.toString(),
        "libraries" to pluginLibraries.joinToString(", ", "[", "]") { "\"$it\"" },
    )
    inputs.properties(properties)
    filesMatching("plugin.yml") {
        expand(properties)
    }
}

val pluginJar = tasks.register<Jar>("pluginJar") {
    description = "The plugin jar: this module with the library modules it needs."
    group = "build"
    archiveClassifier = "plugin"
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(sourceSets["main"].output)
    val libraryModules = configurations.getByName("runtimeClasspath").incoming.artifactView {
        componentFilter { it is ProjectComponentIdentifier }
    }.files
    dependsOn(libraryModules)
    from(libraryModules.elements.map { modules -> modules.map { zipTree(it.asFile) } })
}

tasks.named("assemble") {
    dependsOn(pluginJar)
}

// Only the plugin jar; the plain jar is the library artifact
runPaper {
    disablePluginJarDetection()
}

tasks.named<RunServer>("runServer") {
    minecraftVersion(version("minecraft"))
    pluginJars.from(pluginJar.flatMap { it.archiveFile })
    jvmArgs("-Xmx2g", "-Dcom.mojang.eula.agree=true")
    args("--nogui")
}

extensions.configure<DetektExtension> {
    source.from("src/benchmark/kotlin")
}

tasks.named<KotlinCompile>("compileBenchmarkKotlin") {
    explicitApiMode = ExplicitApiMode.Disabled
}

val benchmarkJar = tasks.register<Jar>("benchmarkJar") {
    description = "The benchmark plugin jar, which brings the library and starts it itself."
    group = "build"
    archiveClassifier = "benchmark"
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(benchmark.output)
    from(pluginJar.map { zipTree(it.archiveFile) }) { exclude("plugin.yml") }
}

val benchmarkRounds = providers.gradleProperty("rounds").map(String::toInt).getOrElse(3)
val benchmarks = (1..benchmarkRounds).flatMap { round -> listOf("kotlin", "native").map { it to round } }
    .map { (mode, round) ->
        tasks.register<RunServer>("benchmark${mode.replaceFirstChar(Char::uppercase)}$round") {
            description = "Walks the bots of the benchmark with $mode, round $round."
            minecraftVersion(version("minecraft"))
            pluginJars.from(benchmarkJar.flatMap { it.archiveFile })
            runDirectory = layout.buildDirectory.dir("benchmark/server")
            val costs = layout.buildDirectory.file("benchmark/costs/$mode-$round.txt").get().asFile
            jvmArgs("-Xmx2g", "-Xms2g", "-Dcom.mojang.eula.agree=true", "-Dbenchmark.to=$costs")
            if (mode == "kotlin") jvmArgs("-Dnet.ccbluex.agent.native=none")
            providers.gradleProperty("only").orNull?.let { jvmArgs("-Dbenchmark.only=$it") }
            providers.gradleProperty("benchmarkJvmArgs").orNull?.let { jvmArgs(it.split(' ')) }
            args("--nogui")
            doFirst {
                costs.parentFile.mkdirs()
                costs.delete()
                val properties = listOf("level-seed=26", "online-mode=false", "server-port=25598", "spawn-protection=0")
                val server = runDirectory.get().asFile
                server.resolve("config").mkdirs()
                server.resolve("server.properties").writeText(properties.joinToString("\n"))
                server.resolve("config/paper-global.yml").writeText("spark:\n  enabled: false\n")
            }
        }
    }
benchmarks.zipWithNext { first, second -> second.configure { mustRunAfter(first) } }

tasks.register<WalkingCosts>("benchmarkWalking") {
    description = "Prints what walking bots cost a tick, on Kotlin and with the library: -Prounds=3 -Ponly=walking-20,start."
    group = "verification"
    dependsOn(benchmarks)
    costs = layout.buildDirectory.dir("benchmark/costs")
    rounds = benchmarkRounds
}
