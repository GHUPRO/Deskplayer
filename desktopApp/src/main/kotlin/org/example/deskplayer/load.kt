package org.example.deskplayer

import androidx.compose.runtime.mutableStateListOf
import java.io.File
import org.jaudiotagger.audio.AudioFileIO
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

data class MusicFile(
    val name: String,
    val path: String,
    val osuBeatmap: OsuBeatmap? = null
)

object MusicLibrary {

    // 固定音乐目录
    private val musicFolder = File(
        System.getProperty("user.home"),
        "Music"
    )

    private val extensions = setOf(
        "mp3", "wav", "flac", "ogg", "m4a", "aac", "opus"
    )

    val musicList = mutableStateListOf<MusicFile>()

    // 启动时调用
    fun loadMusic() {
        if (!musicFolder.exists()) {
            musicFolder.mkdirs()
            return
        }

        val files = musicFolder.walkTopDown()
            .filter { it.isFile }
            .filter { it.extension.lowercase() in extensions }

        val previousPath = AudioPlayer.currentPath.value.ifEmpty {
            musicList.getOrNull(PlayerState.currentMusicIndex)?.path.orEmpty()
        }
        val updated = files.map { file ->
            val map = if (OsuLazerSync.isExportedAudio(file)) {
                runCatching { OsuBeatmap.read(File(file.parentFile, "beatmap.osu")) }.getOrNull()
            } else null
            val name = map?.let { listOf(it.artist, it.title).filter(String::isNotBlank).joinToString(" - ") }
            MusicFile(name?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension, file.absolutePath, map)
        }.toList().sortedBy { it.path.lowercase() }
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
            musicList.clear()
            musicList.addAll(updated)
            val index = updated.indexOfFirst { it.path == previousPath }
            PlayerState.currentMusicIndex = index.coerceAtLeast(0)
            if (index < 0 && !AudioPlayer.isPlaying.value) {
                PlayerState.currentMusicName = updated.firstOrNull()?.name.orEmpty()
            }
        }
    }

    fun loadAlbumCover(path: String): ByteArray? {
        return try {
            OsuLazerSync.coverFor(File(path))?.let { return it.readBytes() }
            val audioFile = AudioFileIO.read(File(path))
            val artwork = audioFile.tag?.firstArtwork

            artwork?.binaryData
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }
    fun decodeCover(bytes: ByteArray): ImageBitmap? {
        return try {
            ImageIO.read(ByteArrayInputStream(bytes))
                ?.toComposeImageBitmap()
        } catch (e: Exception) {
            null
        }
    }
}