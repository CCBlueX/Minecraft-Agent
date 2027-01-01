plugins {
    `java-library`
}

if (version.toString().endsWith("-SNAPSHOT") || providers.gradleProperty("nativeSource").get() == "bundled") {
    dependencies {
        runtimeOnly(project(":natives"))
    }
}
