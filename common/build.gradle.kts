plugins {
    id("agent.kotlin")
    id("agent.neutral")
    id("agent.publish")
}

description = "Player movement simulation, route searches and route following, and skills: fighting, shooting, eating, looting, gear, shopping, void rescue, mining, crafting, farming, hunting, sleeping, building, and game modes, on the game types of the world package"

kotlin {
    compilerOptions.optIn.add("net.ccbluex.agent.ExperimentalAgentApi")
}

dependencies {
    // The game ships both; the 1.8 plugin bundles them.
    compileOnlyApi(libs.fastutil)
    compileOnlyApi(libs.slf4j.api)
    implementation(libs.kotlinx.coroutines.core)
    // The oldest API every supported server runs: what compiles against it links on 1.8.8 and on Paper 26.4.1
    compileOnly("org.spigotmc:spigot-api:1.8.8-R0.1-SNAPSHOT")
    testImplementation(libs.fastutil)
    testImplementation(testFixtures(project(":v26_4_1-adapter")))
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
