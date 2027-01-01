plugins {
    id("agent.kotlin")
    id("agent.paper")
    id("agent.publish")
}

description = "Server bots as a Paper plugin"

kotlin {
    compilerOptions.optIn.add("net.ccbluex.agent.ExperimentalAgentApi")
}

dependencies {
    api(project(":common"))
    api(project(":v26_4_1-adapter"))
}

// The library artifact is bundled into other plugins, whose own plugin.yml this would clash with
tasks.jar {
    exclude("plugin.yml")
}

// The plugin jar goes out too (classifier `plugin`), so dev servers elsewhere can run MinecraftAgent
publishing.publications.named<MavenPublication>("maven") {
    artifact(tasks.named("pluginJar"))
}

// The Paper part of one module: it may use the internals of common
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    friendPaths.from(project(":common").layout.buildDirectory.dir("classes/kotlin/main"))
}

tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>("compileSpeedrunKotlin") {
    friendPaths.from(layout.buildDirectory.dir("classes/kotlin/main"))
}
