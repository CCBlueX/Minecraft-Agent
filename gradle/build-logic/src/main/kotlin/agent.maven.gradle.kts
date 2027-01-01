plugins {
    `java-library`
    `maven-publish`
}

// Modules of one game version live in v<version>/ (v26_4_1/fabric) and name it in their version: 1.0.0+26.4.1
val gameVersion = Regex("v(\\d+(?:_\\d+)+)").matchEntire(projectDir.parentFile.name)?.groupValues?.get(1)
    ?.replace('_', '.')
val library = name.substringAfterLast('-')
val snapshot = version.toString().endsWith("-SNAPSHOT")
if (gameVersion != null) {
    version = version.toString().removeSuffix("-SNAPSHOT") + "+$gameVersion" + if (snapshot) "-SNAPSHOT" else ""
}

base {
    archivesName = "minecraft-agent-$library"
}

val mavenUrl = providers.gradleProperty("mavenUrl")

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
            artifactId = "minecraft-agent-$library"
            pom {
                name = "Minecraft Agent $library"
                description = provider { project.description }
                url = "https://github.com/CCBlueX/Minecraft-Agent"
                inceptionYear = "2026"
                licenses {
                    license {
                        name = "GNU General Public License v3.0 or later"
                        url = "https://www.gnu.org/licenses/gpl-3.0.txt"
                    }
                }
                organization {
                    name = "CCBlueX"
                    url = "https://ccbluex.net"
                }
                developers {
                    developer {
                        id = "ccbluex"
                        name = "CCBlueX"
                        url = "https://github.com/CCBlueX"
                    }
                }
                scm {
                    url = "https://github.com/CCBlueX/Minecraft-Agent"
                    connection = "scm:git:https://github.com/CCBlueX/Minecraft-Agent.git"
                    developerConnection = "scm:git:git@github.com:CCBlueX/Minecraft-Agent.git"
                }
                issueManagement {
                    system = "GitHub"
                    url = "https://github.com/CCBlueX/Minecraft-Agent/issues"
                }
            }
        }
    }
    // `publish` uploads to -PmavenUrl with -PmavenUsername and -PmavenPassword (or ORG_GRADLE_PROJECT_mavenUrl, ...)
    repositories {
        if (mavenUrl.isPresent) {
            maven {
                name = "maven"
                url = uri(mavenUrl.get())
                credentials(PasswordCredentials::class)
            }
        }
    }
}

tasks.named("publish") {
    doFirst {
        check(mavenUrl.isPresent) { "publish needs the repository: -PmavenUrl=<url> -PmavenUsername=... -PmavenPassword=..." }
    }
}

tasks.withType<PublishToMavenRepository>().configureEach {
    dependsOn(":natives:checkNatives")
}

tasks.withType<Jar>().configureEach {
    from(rootProject.file("LICENSE")) {
        rename { "LICENSE_minecraft-agent" }
    }
}
