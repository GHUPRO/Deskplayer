package org.example.deskplayer

import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    // Keep directory walking and .osu parsing off the UI thread.
    suspend fun reloadMusic() {
        val updated = withContext(Dispatchers.IO) { scanMusic() }
        applyMusic(updated)
    }

    private fun scanMusic(): List<MusicFile> {
        if (!musicFolder.exists()) {
            musicFolder.mkdirs()
            return emptyList()
        }

        val files = musicFolder.walkTopDown()
            .onFail { _, error -> throw error }
            .filter { it.isFile }
            .filter { it.extension.lowercase() in extensions }

        return files.map { file ->
            val map = if (OsuLazerSync.isExportedAudio(file)) {
                runCatching { OsuBeatmap.read(File(file.parentFile, "beatmap.osu")) }.getOrNull()
            } else null
            val name = map?.let { listOf(it.artist, it.title).filter(String::isNotBlank).joinToString(" - ") }
            MusicFile(name?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension, file.absolutePath, map)
        }.toList().sortedBy { it.path.lowercase() }
    }

    private fun applyMusic(updated: List<MusicFile>) {
        val previousPath = AudioPlayer.currentPath.value.ifEmpty {
            musicList.getOrNull(PlayerState.currentMusicIndex)?.path.orEmpty()
        }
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

    fun songBackground(song: MusicFile): ImageBitmap? = try {
        OsuLazerSync.coverFor(File(song.path))?.let { decodeCover(it.readBytes()) }
    } catch (_: Exception) {
        null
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
