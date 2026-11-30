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
