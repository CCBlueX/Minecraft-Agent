pluginManagement {
    includeBuild("gradle/build-logic")
    repositories {
        gradlePluginPortal()
        maven("https://maven.fabricmc.net/")
        maven("https://repo.papermc.io/repository/maven-public/")
    }
}

rootProject.name = "minecraft-agent"

include("common", "native", "v26_4_1-adapter", "v26_4_1-fabric", "v26_4_1-paper", "v1_8_8-spigot")
project(":v26_4_1-adapter").projectDir = file("v26_4_1/adapter")
project(":v26_4_1-fabric").projectDir = file("v26_4_1/fabric")
project(":v26_4_1-paper").projectDir = file("v26_4_1/paper")
project(":v1_8_8-spigot").projectDir = file("v1_8_8/spigot")
