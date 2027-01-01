// The published library modules. They use each other's @InternalAgentApi.
plugins {
    id("agent.kotlin")
    id("agent.maven")
    id("org.jetbrains.dokka")
    id("org.jetbrains.dokka-javadoc")
}

kotlin {
    compilerOptions.optIn.add("net.ccbluex.agent.InternalAgentApi")
}

java {
    withSourcesJar()
}

val javadocJar = tasks.register<Jar>("javadocJar") {
    archiveClassifier = "javadoc"
    from(tasks.named("dokkaGeneratePublicationJavadoc"))
}

publishing.publications.named<MavenPublication>("maven") {
    artifact(javadocJar)
}
