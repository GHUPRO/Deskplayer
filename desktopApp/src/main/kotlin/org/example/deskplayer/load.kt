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
    val path: String
)

object MusicLibrary {

    // 固定音乐目录
    private val musicFolder = File(
        System.getProperty("user.home"),
        "Music"
    )

    private val extensions = setOf(
        "mp3", "wav", "flac", "ogg", "m4a", "aac"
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

        musicList.clear()

        files.forEach { file ->
            musicList.add(
                MusicFile(
                    name = file.nameWithoutExtension,
                    path = file.absolutePath
                )
            )
        }
    }

    fun loadAlbumCover(path: String): ByteArray? {
        return try {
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