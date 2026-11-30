import java.net.URI
import java.security.MessageDigest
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
    //implementation("com.tianscar.javasound:javasound-mp3:1.9.8")

    // FLAC 解码
    //implementation("com.tianscar.javasound:javasound-flac:1.4.1")

    // OGG / Vorbis 解码
    //implementation("com.github.trilarion:java-vorbis-support:1.2.1")
    implementation("org.bytedeco:javacv:1.5.14")
    implementation("org.bytedeco:ffmpeg-platform:8.1.2-1.5.14")

    implementation(project(":shared"))

    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutinesSwing)

    implementation(libs.compose.uiToolingPreview)
    implementation(libs.androidx.ui.graphics.desktop)
}

compose.desktop {
    application {
        mainClass = "org.example.deskplayer.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Exe)
            packageName = "org.example.deskplayer"
            packageVersion = "1.0.0"
        }
    }
}

// Use the two exact upstream WAV files supplied by the user. Their Git blob
// hashes match the uploaded files byte for byte. Prefer local copies, otherwise
// retrieve the pinned original at build time. No network or synthesis at playback.
val sampleRevision = "81408e476c3a2e5a0767bfa778e684f0553af169"
val originalSamples = mapOf(
    "osu-logo-heartbeat.wav" to "a1be459a51adbb756360156ecd914148acc89813",
    "osu-logo-downbeat.wav" to "5a3a07309bc952dce1d3b5fb947a2df45342de30"
)
val localSamples = layout.projectDirectory.dir("beat-samples").asFile
val cachedSamples = file(System.getProperty("user.home") + "/.deskplayer/beat-samples")
val generatedSamples = layout.buildDirectory.dir("generated/osu-logo-resources")
val prepareOsuLogoSamples = tasks.register("prepareOsuLogoSamples") {
    group = "application"
    description = "Package the two original osu! menu WAVs (CC BY-NC 4.0)"
    inputs.property("revision", sampleRevision)
    inputs.property("sampleHashes", originalSamples)
    inputs.files(originalSamples.keys.map { localSamples.resolve(it) })
    inputs.files(originalSamples.keys.map { cachedSamples.resolve(it) })
    outputs.dir(generatedSamples)
    doLast {
        val targetDir = generatedSamples.get().asFile.resolve("beat-samples")
        targetDir.mkdirs()
        fun gitBlobHash(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-1")
            digest.update(("blob " + bytes.size + "\u0000").toByteArray(Charsets.UTF_8))
            return digest.digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        }
        for ((name, expected) in originalSamples) {
            val target = targetDir.resolve(name)
            if (target.isFile && gitBlobHash(target.readBytes()) == expected) continue
            val local = sequenceOf(localSamples.resolve(name), cachedSamples.resolve(name))
                .filter { it.isFile }
                .firstOrNull { gitBlobHash(it.readBytes()) == expected }
            val bytes = if (local != null) local.readBytes() else {
                val url = "https://raw.githubusercontent.com/ppy/osu-resources/" +
                    sampleRevision + "/osu.Game.Resources/Samples/Menu/" + name
                val connection = URI(url).toURL().openConnection()
                connection.connectTimeout = 10000
                connection.readTimeout = 15000
                try {
                    connection.getInputStream().use { it.readNBytes(1_000_000) }
                } catch (e: Exception) {
                    throw GradleException("Missing original sample " + name +
                        "; copy the supplied WAV into desktopApp/beat-samples/ and retry.", e)
                }
            }
            check(gitBlobHash(bytes) == expected) { "Original sample hash mismatch: " + name }
            target.writeBytes(bytes)
        }
        targetDir.resolve("NOTICE.txt").writeText(
            "Original osu! menu samples from ppy/osu-resources.\n" +
                "Copyright ppy and respective contributors. CC BY-NC 4.0.\n" +
                "https://github.com/ppy/osu-resources/tree/" + sampleRevision + "\n" +
                "https://github.com/ppy/osu-resources/blob/" + sampleRevision + "/LICENCE.md\n" +
                "https://creativecommons.org/licenses/by-nc/4.0/\n" +
                "WAVs are unmodified; playback rate and mix gain vary in DeskPlayer.\n"
        )
    }
}
tasks.named<org.gradle.language.jvm.tasks.ProcessResources>("processResources") {
    dependsOn(prepareOsuLogoSamples)
    from(generatedSamples)
}
