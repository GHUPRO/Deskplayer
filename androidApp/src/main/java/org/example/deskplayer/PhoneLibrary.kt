package org.example.deskplayer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import android.media.MediaMetadataRetriever
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.asImageBitmap
import java.io.*
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom

data class MusicFile(val name: String, val path: String, val audio: File, val osuBeatmap: OsuBeatmap?, val cover: File?)

object MusicLibrary {
    val musicList = mutableStateListOf<MusicFile>()
    private val dir get() = File(PlayerApp.instance.filesDir, "mirror")
    private val mutex = Any()

    fun reload() = synchronized(mutex) { readCommittedLibrary() }

    private fun readCommittedLibrary() {
        val updated = LanSync.index(dir).map { item ->
            MusicFile(item.title, item.id, File(dir, item.audio.hash),
                item.map?.let { runCatching { OsuBeatmap.read(File(dir, it.hash)) }.getOrNull() },
                item.cover?.let { File(dir, it.hash) })
        }
        PlayerPlatform.onMain {
            val active = AudioPlayer.currentPath.value
            val i = updated.indexOfFirst { it.path == active }
            val previous = musicList.firstOrNull { it.path == active }
            if (active.isNotEmpty() && (i < 0 || previous?.audio != updated[i].audio || previous?.osuBeatmap != updated[i].osuBeatmap)) {
                AudioPlayer.stop()
                AudioPlayer.currentPath.value = ""
                AudioPlayer.duration.value = 0
                AudioPlayer.progress.value = 0f
                AudioPlayer.currentPosition.value = 0
            }
            Snapshot.withMutableSnapshot {
                musicList.clear()
                musicList.addAll(updated)
                PlayerState.currentMusicIndex = i.coerceAtLeast(0)
                PlayerState.currentMusicName = updated.getOrNull(i.coerceAtLeast(0))?.name.orEmpty()
            }
        }
    }

    private inline fun decodeArt(limit: Int, decode: (BitmapFactory.Options) -> Bitmap?): ImageBitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        decode(options)
        if (options.outWidth <= 0 || options.outHeight <= 0) {
            Log.w("DeskPlayer", "Cannot read artwork dimensions")
            return null
        }
        // The platform accepts zero as a default, but it cannot be used as a divisor.
        var sample = 1
        val edge = maxOf(options.outWidth, options.outHeight)
        while (edge.toLong() > limit.toLong() * sample) sample *= 2
        options.inSampleSize = sample
        options.inJustDecodeBounds = false
        return decode(options)?.asImageBitmap()
    }

    private fun syncedArt(song: MusicFile, limit: Int): ImageBitmap? {
        val file = song.cover ?: return null
        return try {
            decodeArt(limit) { BitmapFactory.decodeFile(file.path, it) }
        } catch (e: Exception) {
            Log.w("DeskPlayer", "Cannot decode synced artwork", e)
            null
        }
    }

    fun songBackground(song: MusicFile) = syncedArt(song, 2048)

    fun cover(song: MusicFile): ImageBitmap? {
        syncedArt(song, 512)?.let { return it }
        return try {
            val bytes = MediaMetadataRetriever().let {
                try { it.setDataSource(song.audio.path); it.embeddedPicture } finally { it.release() }
            } ?: return null
            decodeArt(512) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
        } catch (e: Exception) {
            Log.w("DeskPlayer", "Cannot decode embedded artwork", e)
            null
        }
    }

    internal fun sync(session: SyncSession, host: String, pin: String) = synchronized(mutex) {
        require(host.matches(Regex("""(\d{1,3}\.){3}\d{1,3}"""))) { "请输入电脑 IPv4 地址" }
        val ip = InetAddress.getByName(host)
        require(ip.isSiteLocalAddress && pin.matches(Regex("[a-f0-9]{12}"))) { "请检查局域网地址与配对码" }
        session.status = "正在连接电脑…"
        LanSync.client(pin).use { socket ->
            session.attach(socket)
            socket.soTimeout = 300000
            socket.connect(InetSocketAddress(ip, SYNC_PORT), 8000)
            socket.startHandshake()
            val code = SecureRandom().nextInt(900000) + 100000
            DataOutputStream(socket.outputStream).apply { writeInt(code); flush() }
            session.status = "请在桌面端核对 $code 并允许同步，等待曲库清单…"
            val changes = LanSync.receive(socket, dir, { delta ->
                session.status = "手机曲库将与电脑一致"
                session.confirm("$delta\n只删除手机应用内已同步的曲目，电脑文件不变。")
            }) { session.status = it }
            readCommittedLibrary()
            session.status = "同步完成 · $changes"
        }
    }
}
