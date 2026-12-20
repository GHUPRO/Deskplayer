plugins {
    // this is necessary to avoid the plugins to be loaded multiple times
    // in each subproject's classloader
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
}

val windowsHost = System.getProperty("os.name").startsWith("Windows")
val androidFolder = layout.projectDirectory.dir("androidApp")
val desktopBuild = project(":desktopApp").layout.buildDirectory
val directTasks = gradle.startParameter.taskNames.map { it.substringAfterLast(':') }

fun revealBuildOutput(folder: File, extension: String) {
    val files = folder.listFiles().orEmpty().filter { it.isFile && it.extension.equals(extension, true) }
    check(files.isNotEmpty()) { "No .$extension produced in $folder" }
    files.forEach { println("DeskPlayer: ${it.absolutePath}") }
    if (windowsHost) {
        runCatching { ProcessBuilder("explorer.exe", folder.absolutePath).start() }
            .onFailure { println("Could not open $folder: ${it.message}") }
    }
}

for (release in listOf(false, true)) {
    val variant = if (release) "Release" else "Debug"
    val androidOutput = androidFolder.dir("build/outputs/apk/${variant.lowercase()}").asFile
    val desktopVariant = if (release) "main-release" else "main"
    val exeOutput = desktopBuild.dir("compose/binaries/$desktopVariant/exe")
    val exeTask = if (release) "packageReleaseExe" else "packageExe"
    val combined = if (release) "buildAllRelease" else "buildAll"
    val androidTask = "buildAndroid$variant"

    val apk = tasks.register<Exec>(androidTask) {
        group = "distribution"
        description = "Build Android $variant APK using the Android wrapper"
        workingDir(androidFolder.asFile)
        val wrapper = if (windowsHost) listOf("cmd.exe", "/d", "/c", "gradlew.bat")
                      else listOf("sh", "gradlew")
        commandLine(wrapper + "assemble$variant" + if (gradle.startParameter.isOffline) listOf("--offline") else emptyList())
        environment("JAVA_HOME", providers.environmentVariable("DESKPLAYER_ANDROID_JAVA_HOME")
            .orElse(System.getProperty("java.home")).get())
        val local = rootProject.file("local.properties")
        if (local.isFile && !androidFolder.file("local.properties").asFile.exists() &&
            System.getenv("ANDROID_HOME").isNullOrBlank()) {
            val props = java.util.Properties()
            local.inputStream().use { props.load(it) }
            props.getProperty("sdk.dir")?.let { environment("ANDROID_HOME", it) }
        }
        if (androidTask in directTasks && combined !in directTasks) {
            doLast { revealBuildOutput(androidOutput, "apk") }
        }
    }
    tasks.register(combined) {
        group = "distribution"
        description = "Build Windows EXE and Android $variant APK and open both output folders"
        if (windowsHost) dependsOn(":desktopApp:$exeTask", apk)
        doLast {
            check(windowsHost) { "Use Windows for EXE packaging or run $androidTask for APK only." }
            revealBuildOutput(exeOutput.get().asFile, "exe")
            revealBuildOutput(androidOutput, "apk")
        }
    }
    if (windowsHost && exeTask in directTasks && combined !in directTasks) {
        project(":desktopApp").tasks.matching { it.name == exeTask }.configureEach {
            doLast { revealBuildOutput(exeOutput.get().asFile, "exe") }
        }
    }
}
