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

// Explicit download for personal/non-commercial use. No playback-time network.
val osuLogoSamplesDir = file(System.getProperty("user.home") + "/.deskplayer/beat-samples")
tasks.register("fetchOsuLogoSamples") {
    group = "application"
    description = "Download original osu!lazer menu WAVs (CC BY-NC 4.0)"
    doLast {
        val revision = "81408e476c3a2e5a0767bfa778e684f0553af169"
        val base = "https://raw.githubusercontent.com/ppy/osu-resources/" + revision
        val samples = mapOf(
            "osu-logo-heartbeat.wav" to "a1be459a51adbb756360156ecd914148acc89813",
            "osu-logo-downbeat.wav" to "5a3a07309bc952dce1d3b5fb947a2df45342de30"
        )
        osuLogoSamplesDir.mkdirs()
        fun gitBlobHash(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-1")
            digest.update(("blob " + bytes.size + "\u0000").toByteArray(Charsets.UTF_8))
            return digest.digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        }
        for ((name, expected) in samples) {
            val target = osuLogoSamplesDir.resolve(name)
            if (target.isFile && gitBlobHash(target.readBytes()) == expected) continue
            val connection = URI(base + "/osu.Game.Resources/Samples/Menu/" + name).toURL().openConnection()
            connection.connectTimeout = 10000
            connection.readTimeout = 15000
            val bytes = connection.getInputStream().use { it.readNBytes(1_000_000) }
            check(gitBlobHash(bytes) == expected) { "Unexpected upstream sample hash: " + name }
            target.writeBytes(bytes)
        }
        osuLogoSamplesDir.resolve("NOTICE.txt").writeText(
            "Original osu! menu samples from ppy/osu-resources.\n" +
                "Copyright ppy and respective contributors. CC BY-NC 4.0.\n" +
                "https://github.com/ppy/osu-resources/tree/" + revision + "\n" +
                "https://creativecommons.org/licenses/by-nc/4.0/\n" +
                "Original samples unmodified; playback rate and mix gain vary in DeskPlayer.\n"
        )
        println("osu! menu samples: " + osuLogoSamplesDir.absolutePath)
    }
}
