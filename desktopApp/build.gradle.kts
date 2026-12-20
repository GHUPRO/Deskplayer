import java.util.Properties
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import java.util.zip.ZipFile
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation("net.jthink:jaudiotagger:3.0.1")
    implementation("io.realm.kotlin:cinterop-jvm:3.0.0")
    testImplementation(libs.kotlin.testJunit)
    implementation("net.java.dev.jna:jna:5.17.0")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.81")

    implementation(project(":shared"))

    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutinesSwing)

    implementation(libs.compose.uiToolingPreview)
    implementation(libs.androidx.ui.graphics.desktop)
}

val windowsBassHashes = mapOf(
    "bass" to "febb2cf1882d554c3a958280777da0b69f07de6e262df271de11c56e4a54afd4",
    "bassmix" to "cbd82e636233c1df57760e1963d584b0616ba77759820c9dd041daffe23faa91",
    "bassflac" to "09efd682cea33e58ea7a892942d36bde5963218596e6ad68f17807fb57f069cd",
    "bassopus" to "cb2d78fb4b67ffa7963158ceab1c1cda72b6aa6062313a5d7327e7818fa2cff1"
)

// Pin the complete archives too, since we ship their original notices.
val windowsBassArchives = mapOf(
    "bass" to "3a03ec9a33d0f4f9d167660da51c8bb1432e8977496995455ab137277d69636e",
    "bassmix" to "9568899ac6977575f9db1d0520d25b58ca6048ad027bf7cf7aca54aa17bb530a",
    "bassflac" to "147280210f62a80e52094e1822e73a16fd3b1a8c9c857c24dcca7dcfcb4ffa14",
    "bassopus" to "fbf00bbc186acb7f9dcf9e0ea2ae0109741074082f2d4d3aa38c2d603942c7c7"
)
val bassCache = File(System.getProperty("user.home"), ".deskplayer/bass")
val bassResources = layout.buildDirectory.dir("generated/bassResources")
val offlineBass = gradle.startParameter.isOffline

fun bassDigest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
    .joinToString("") { "%02x".format(it) }

val prepareWindowsBass = tasks.register("prepareWindowsBass") {
    group = "distribution"
    description = "Verify and stage x64 BASS DLLs and upstream notices for packaging"
    outputs.dir(bassResources)
    outputs.upToDateWhen { false }
    doLast {
        val dest = bassResources.get().dir("windows-x64/bass").asFile
        bassCache.mkdirs()
        dest.deleteRecursively()
        dest.mkdirs()
        for ((name, expected) in windowsBassHashes) {
            val archive = File(bassCache, "${name}24.zip")
            val zipHash = windowsBassArchives.getValue(name)
            if (!archive.isFile) {
                check(!offlineBass) { "Offline build needs $archive" }
                val tmp = File.createTempFile(name, ".zip", bassCache)
                try {
                    val url = URI("https://www.un4seen.com/files/${archive.name}").toURL()
                    url.openConnection().apply {
                        connectTimeout = 15000
                        readTimeout = 30000
                    }.getInputStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
                    check(bassDigest(tmp.readBytes()) == zipHash) {
                        "Unexpected SHA-256 at $url. Review upstream changes before updating."
                    }
                    Files.move(tmp.toPath(), archive.toPath(), StandardCopyOption.REPLACE_EXISTING)
                } finally {
                    tmp.delete()
                }
            }
            check(bassDigest(archive.readBytes()) == zipHash) { "Unexpected SHA-256 for $archive" }
            ZipFile(archive).use { zip ->
                fun read(path: String): ByteArray {
                    val entry = zip.getEntry(path) ?: error("Missing $path in $archive")
                    return zip.getInputStream(entry).use { it.readBytes() }
                }
                val dll = read("x64/$name.dll")
                check(bassDigest(dll) == expected) { "Unexpected x64 DLL in $archive" }
                File(dest, "$name.dll").writeBytes(dll)
                File(dest, "$name.txt").writeBytes(read("$name.txt"))
            }
        }
    }
}

val deskVersion = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}

compose.desktop {
    application {
        mainClass = "org.example.deskplayer.MainKt"

        // Keep JNA and reflection-based audio bindings intact in the release image.
        buildTypes.release.proguard.isEnabled.set(false)

        nativeDistributions {
            if (System.getProperty("os.name").startsWith("Windows")) {
                require(System.getProperty("os.arch") in listOf("amd64", "x86_64")) {
                    "DeskPlayer Windows requires an x64 JDK for BASS"
                }
                appResourcesRootDir.set(prepareWindowsBass.map { bassResources.get() })
            }
            targetFormats(TargetFormat.Exe)
            packageName = "DeskPlayer"
            packageVersion = deskVersion.getProperty("versionName")
            windows {
                iconFile.set(project.layout.projectDirectory.file("packaging/DeskPlayer.ico"))
                dirChooser = true
                shortcut = true
                menu = true
                menuGroup = "DeskPlayer"
            }
        }
    }
}

// Beat samples are ordinary local JVM resources under src/main/resources/beat-samples.
// Also accept the previously documented local/cache directories, without network I/O.
tasks.named<org.gradle.language.jvm.tasks.ProcessResources>("processResources") {
    duplicatesStrategy = org.gradle.api.file.DuplicatesStrategy.EXCLUDE
    from(layout.projectDirectory.dir("beat-samples")) {
        include("osu-logo-heartbeat.wav", "osu-logo-downbeat.wav")
        into("beat-samples")
    }
    from(file(System.getProperty("user.home") + "/.deskplayer/beat-samples")) {
        include("osu-logo-heartbeat.wav", "osu-logo-downbeat.wav")
        into("beat-samples")
    }
}

// Also wire the resource copy explicitly for Compose versions that eagerly resolve the directory.
if (System.getProperty("os.name").startsWith("Windows")) {
    tasks.matching { it.name.endsWith("AppResources") && it.name.startsWith("prepare") }
        .configureEach { dependsOn(prepareWindowsBass) }
}

val installBass = tasks.register("installBass") {
    group = "application"
    description = "Install checksum-pinned BASS desktop libraries in the current user's profile"
    doLast {
        val windows = System.getProperty("os.name").startsWith("Windows")
        require((windows || System.getProperty("os.name") == "Linux") &&
            System.getProperty("os.arch") in listOf("amd64", "x86_64")) { "BASS experiment requires Windows or Linux x64" }
        val dir = File(System.getProperty("user.home"), ".deskplayer/bass")
        dir.mkdirs()
        val hashes = if (windows) windowsBassHashes else mapOf(
            "bass" to "bd0841d0c14f25065a16192be07c20b045e384199a86a00892cc3864474dbc51",
            "bassmix" to "e12090939d9e3907053ebb767fbb78f30f1c7fbf384cf325d37beeb599ba5ca7",
            "bassflac" to "fe7b929ea75636d3a6082f2f741ca616b6cad038d23e3cda56e6bbb66d8eae8e",
            "bassopus" to "5a1d19b117655551abff571a1c942a5d3b1654699a1112114a4a600a466b2865"
        )
        for ((name, expected) in hashes) {
            val target = File(dir, System.mapLibraryName(name))
            if (target.isFile && bassDigest(target.readBytes()) == expected) continue
            val archive = name + (if (windows) "24.zip" else "24-linux.zip")
            val entry = (if (windows) "x64/" else "libs/x86_64/") + target.name
            val local = File(dir, archive)
            val input = if (local.isFile) local.inputStream() else {
                val url = URI("https://www.un4seen.com/files/$archive").toURL()
                url.openConnection().apply { connectTimeout = 15000; readTimeout = 30000 }.getInputStream()
            }
            val binary = ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val item = zip.nextEntry ?: error("Missing $entry in $archive")
                    if (item.name == entry) break
                }
                zip.readNBytes(4 * 1024 * 1024)
            }
            check(bassDigest(binary) == expected) { "Unexpected SHA-256 for $entry. Review upstream version before updating." }
            val temp = File.createTempFile(name, ".tmp", dir)
            try {
                temp.writeBytes(binary)
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temp.delete()
            }
            println("Installed $target")
        }
    }
}

tasks.named<org.gradle.api.tasks.testing.Test>("test") {
    mustRunAfter(installBass)
    inputs.files(fileTree(File(System.getProperty("user.home"), ".deskplayer/bass")) {
        include("*.dll", "*.so")
    })
}
