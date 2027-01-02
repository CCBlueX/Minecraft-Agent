import net.ccbluex.agent.build.LicenseHeaderCheck
import net.ccbluex.agent.build.LibraryList
import org.gradle.internal.os.OperatingSystem

// The Rust workspace. Gradle builds it for this machine only and puts the library on the class path of the tests;
// without Rust that is skipped, and so are the tests that need it.
plugins {
    id("agent.maven")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

java.toolchain.languageVersion = JavaLanguageVersion.of(libs.findVersion("jdk").get().requiredVersion.toInt())

val targets = mapOf(
    "windows-x64" to "minecraft_agent_ffi.dll",
    "windows-arm64" to "minecraft_agent_ffi.dll",
    "linux-x64" to "libminecraft_agent_ffi.so",
    "linux-arm64" to "libminecraft_agent_ffi.so",
    "linux-x64-musl" to "libminecraft_agent_ffi.so",
    "linux-arm64-musl" to "libminecraft_agent_ffi.so",
    "macos-x64" to "libminecraft_agent_ffi.dylib",
    "macos-arm64" to "libminecraft_agent_ffi.dylib",
)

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

val cargoBuild = tasks.register<Exec>("cargoBuild") {
    description = "Builds the native library for this machine."
    group = "build"
    val features = providers.gradleProperty("nativeFeatures").getOrElse("")
    inputs.property("features", features)
    inputs.files(fileTree(".") {
        include("**/*.rs", "**/*.wgsl", "**/Cargo.toml", "Cargo.lock", ".cargo/config.toml")
        exclude("target", "build", "azalea")
    }).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file("target/release/${system.getSharedLibraryName("minecraft_agent_ffi")}")
    commandLine(
        "cargo", "build", "--release", "--locked", "--package", "minecraft-agent-ffi", "--features", features,
    )
}

val given = providers.gradleProperty("natives").map(rootProject::file)
val built = if (given.isPresent) {
    targets.keys.filter { given.get().resolve(it).isDirectory }
} else {
    listOf(platform).filter { hasCargo }
}

val collectNatives = tasks.register<Sync>("collectNatives") {
    description = "The native libraries, one folder per target."
    if (given.isPresent) from(given) else if (hasCargo) from(cargoBuild) { into(platform) }
    into(layout.buildDirectory.dir("natives"))
}

val libraryList = tasks.register<LibraryList>("libraryList") {
    description = "Lists the native libraries with their hashes, for the loader in common."
    val isSnapshot = version.toString().endsWith("-SNAPSHOT")
    libraries.from(collectNatives)
    files = targets
    release = version.toString()
    repository = "https://maven.ccbluex.net/releases"
    canDownload = !isSnapshot && providers.gradleProperty("nativeSource").get() == "download"
    list = layout.buildDirectory.file("list/natives.properties")
}

tasks.processResources {
    from(collectNatives) { into("natives") }
}

val targetJars = built.map { target ->
    tasks.register<Jar>("${target}Jar") {
        description = "The native library for $target alone."
        archiveClassifier = target
        from(collectNatives) {
            include("$target/**", "*.txt")
            into("natives")
        }
    }
}

tasks.assemble {
    dependsOn(targetJars)
}

publishing.publications.named<MavenPublication>("maven") {
    targetJars.forEach(::artifact)
}

configurations.consumable("libraryListElements") {
    attributes.attribute(Category.CATEGORY_ATTRIBUTE, objects.named("native-list"))
    outgoing.artifact(libraryList.flatMap { it.list })
}

tasks.register("checkNatives") {
    description = "Fails when the native library of a target is missing."
    val folder = layout.buildDirectory.dir("natives")
    val files = targets.map { (target, file) -> "$target/$file" } + "THIRD-PARTY-LICENSES.txt"
    dependsOn(collectNatives)
    doLast {
        val missing = files.filterNot { folder.get().file(it).asFile.isFile }
        check(missing.isEmpty()) { "Publishing needs every native library, -Pnatives=<dir> lacks $missing" }
    }
}

val checkLicenseHeaders = tasks.register<LicenseHeaderCheck>("checkLicenseHeaders") {
    description = "Fails when a source file does not start with the Minecraft Agent license header."
    sources.from(fileTree(".") {
        include("**/*.rs")
        exclude("**/target", "build")
    })
}

tasks.check {
    dependsOn(checkLicenseHeaders)
}
