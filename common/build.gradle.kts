plugins {
    id("agent.kotlin")
    id("agent.neutral")
    id("agent.publish")
    id("agent.smoke")
}

description = "Player movement simulation, route searches and route following, and skills: fighting, shooting, eating, looting, gear, shopping, void rescue, mining, crafting, farming, hunting, sleeping, building, and game modes, on the game types of the world package"

kotlin {
    compilerOptions.optIn.add("net.ccbluex.agent.ExperimentalAgentApi")
}

val libraryList = configurations.dependencyScope("libraryList")
val libraryListFiles = configurations.resolvable("libraryListFiles") {
    extendsFrom(libraryList.get())
    attributes.attribute(Category.CATEGORY_ATTRIBUTE, objects.named("native-list"))
}

tasks.processResources {
    from(libraryListFiles) { into("net/ccbluex/agent/natives") }
}

dependencies {
    libraryList(project(":natives"))
    // The game ships both; the 1.8 plugin bundles them.
    compileOnlyApi(libs.fastutil)
    compileOnlyApi(libs.slf4j.api)
    implementation(libs.kotlinx.coroutines.core)
    // The oldest API every supported server runs: what compiles against it links on 1.8.8 and on Paper 26.4.1
    compileOnly("org.spigotmc:spigot-api:1.8.8-R0.1-SNAPSHOT")
    testImplementation(libs.fastutil)
    testImplementation(testFixtures(project(":v26_4_1-adapter")))
    testRuntimeOnly(project(":natives"))
}

tasks.register<JavaExec>("benchmarkRuns") {
    group = "verification"
    description = "Runs the courses of a folder (-Pcourses) and compares the ticks with the record and the last time"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "net.ccbluex.agent.navigation.run.RunBenchmark"
    workingDir = temporaryDir
    maxHeapSize = "4g"
    jvmArgs("-XX:ActiveProcessorCount=${Runtime.getRuntime().availableProcessors() * 2}")
    args(
        file(providers.gradleProperty("courses").getOrElse("src/test/resources/courses")).path,
        layout.buildDirectory.file("runs.tsv").get().asFile.path,
        providers.gradleProperty("budget").getOrElse("20000000"),
        providers.gradleProperty("seed").getOrElse("0"),
        providers.gradleProperty("every").getOrElse("1"),
        providers.gradleProperty("maxFall").getOrElse("3"),
    )
}

tasks.register<JavaExec>("fightBenchmark") {
    description = "Plays seeded fights of the built-in bot and prints wins, void deaths and bout length per scenario."
    group = "verification"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "net.ccbluex.agent.skills.fight.arena.BenchmarkKt"
    javaLauncher = javaToolchains.launcherFor(java.toolchain)
    maxHeapSize = "2g"
    val runDirectory = layout.buildDirectory.dir("fight-benchmark")
    workingDir(runDirectory)
    doFirst { runDirectory.get().asFile.mkdirs() }
}
