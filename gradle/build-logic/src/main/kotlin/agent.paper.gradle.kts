// The Paper plugin: compiled with paperweight against Paper in Mojang's names. The plugin jar bundles the
// library modules; Paper downloads the Kotlin libraries listed in plugin.yml. `./gradlew runServer` starts a
// headless dev server with it.
import java.time.Duration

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

tasks.named<ProcessResources>("processResources") {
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

tasks.named<xyz.jpenilla.runpaper.task.RunServer>("runServer") {
    minecraftVersion(version("minecraft"))
    pluginJars.from(pluginJar.flatMap { it.archiveFile })
    jvmArgs("-Xmx2g", "-Dcom.mojang.eula.agree=true")
    args("--nogui")
}

val speedrun = sourceSets.create("speedrun") {
    compileClasspath += sourceSets["main"].output + configurations.getByName("compileClasspath")
}

tasks.named<ProcessResources>("processSpeedrunResources") {
    val properties = mapOf(
        "version" to project.version.toString(),
        "libraries" to pluginLibraries.joinToString(", ", "[", "]") { "\"$it\"" },
    )
    inputs.properties(properties)
    filesMatching("plugin.yml") { expand(properties) }
}

val speedrunJar = tasks.register<Jar>("speedrunJar") {
    description = "The plugin jar with the seed runner as its plugin."
    group = "build"
    archiveClassifier = "speedrun"
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(speedrun.output)
    from(pluginJar.map { zipTree(it.archiveFile) })
}

val seeds = providers.gradleProperty("seeds").getOrElse((1..10).joinToString(",")).split(",")
val speedrunTicks = providers.gradleProperty("speedrunTicks").getOrElse("36000")
val speedrunStart = providers.gradleProperty("speedrunStart").getOrElse("spawn")
val speedrunResults = layout.buildDirectory.dir("speedrun/results")

val seedRuns = seeds.map { seed ->
    tasks.register<xyz.jpenilla.runpaper.task.RunServer>("speedrunSeed$seed") {
        description = "Plays one speedrun on seed $seed."
        minecraftVersion(version("minecraft"))
        pluginJars.from(speedrunJar.flatMap { it.archiveFile })
        val directory = layout.buildDirectory.dir("speedrun/$seed").get().asFile
        val result = speedrunResults.get().file("$seed.tsv").asFile
        runDirectory(directory)
        jvmArgs(
            "-Xmx2g", "-Dcom.mojang.eula.agree=true",
            "-Dspeedrun.ticks=$speedrunTicks", "-Dspeedrun.start=$speedrunStart", "-Dspeedrun.result=$result",
        )
        args("--nogui")
        timeout = Duration.ofMinutes(30)
        doFirst {
            directory.deleteRecursively()
            directory.mkdirs()
            result.parentFile.mkdirs()
            result.delete()
            directory.resolve("server.properties").writeText(
                "level-seed=$seed\nonline-mode=false\nserver-port=${25600 + seeds.indexOf(seed)}\n" +
                    "spawn-protection=0\ndifficulty=easy\npause-when-empty-seconds=-1\nmax-tick-time=-1\n" +
                    "view-distance=8\nsimulation-distance=6\n",
            )
        }
    }
}

tasks.register("runSpeedrun") {
    description = "Plays a speedrun on every seed and prints how far each got."
    group = "run"
    dependsOn(seedRuns)
    val results = speedrunResults
    val played = seeds
    doLast {
        val columns = listOf(
            "seed", "pickaxe", "iron", "bucket", "igniter", "nether", "rod", "pearl", "eye", "end", "dragon",
            "ticks", "ended by",
        )
        println(columns.joinToString(" | ", "| ", " |"))
        println(columns.joinToString("|", "|", "|") { "---" })
        for (seed in played) {
            val file = results.get().file("$seed.tsv").asFile
            val row = if (file.exists()) file.readText().trim('\n').split("\t") else listOf(seed, "no result")
            println(row.joinToString(" | ", "| ", " |"))
        }
    }
}
