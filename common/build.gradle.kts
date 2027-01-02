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
