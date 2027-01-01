import net.ccbluex.agent.build.LicenseHeaderCheck
import org.gradle.internal.os.OperatingSystem

// The Rust workspace. Gradle builds it for this machine only and puts the library on the class path of the tests;
// without Rust that is skipped, and so are the tests that need it.
plugins {
    base
}

val system = OperatingSystem.current()
val platform = when {
    system.isWindows -> "windows"
    system.isMacOsX -> "macos"
    else -> "linux"
} + when (val name = System.getProperty("os.arch")) {
    "amd64", "x86_64" -> "-x64"
    "aarch64" -> "-arm64"
    else -> "-$name"
}

val hasCargo = System.getenv("PATH").split(File.pathSeparator)
    .any { File(it, system.getExecutableName("cargo")).canExecute() }

val hasGpu = providers.gradleProperty("nativeGpu").map { it != "false" }.orElse(false)

val cargoBuild = tasks.register<Exec>("cargoBuild") {
    description = "Builds the native library for this machine."
    group = "build"
    onlyIf("Rust is installed") { hasCargo }
    inputs.files(fileTree(".") {
        include("**/*.rs", "**/*.wgsl", "**/Cargo.toml", "Cargo.lock")
        exclude("target", "build")
    }).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file("target/release/${system.getSharedLibraryName("minecraft_agent_ffi")}")
    commandLine("cargo", "build", "--release", "--locked", "--package", "minecraft-agent-ffi")
    if (hasGpu.get()) args("--features", "gpu")
    inputs.property("hasGpu", hasGpu)
}

val natives = tasks.register<Sync>("natives") {
    description = "The native library as it lies on the class path."
    from(cargoBuild) { into("natives/$platform") }
    into(layout.buildDirectory.dir("resources"))
}

configurations.consumable("runtimeElements") {
    attributes {
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
    }
    outgoing.artifact(natives)
}

val checkLicenseHeaders = tasks.register<LicenseHeaderCheck>("checkLicenseHeaders") {
    description = "Fails when a source file does not start with the Minecraft Agent license header."
    sources.from(fileTree(".") {
        include("**/*.rs")
        exclude("target", "build")
    })
}

tasks.check {
    dependsOn(checkLicenseHeaders)
}
