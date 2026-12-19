package org.example.deskplayer

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BassEngineTest {
    @Test
    fun nativePlayback() {
        org.junit.Assume.assumeTrue("Run :desktopApp:installBass first",
            File(System.getProperty("deskplayer.bass.dir", System.getProperty("user.home") + "/.deskplayer/bass"),
                System.mapLibraryName("bass")).isFile)
        val file = Files.createTempFile("曲目", ".wav").toFile()
        try {
            BassEngine(0).use { engine ->
                writeWav(file, true)
                BassTrack(engine, file, null).use { track ->
                    assertEquals(2_000_000L, track.durationUs)
                    track.start(0, false, false, 0f)
                    await { track.positionUs() > 100_000 && (track.analyze()?.spectrum?.max() ?: 0f) > 0f }
                    assertTrue(checkNotNull(track.analyze()).rms in 0.06f..0.11f)
                    track.fade(true)
                    await { !track.fading() }
                    track.pause()
                    Thread.sleep(100)
                    val paused = track.positionUs()
                    Thread.sleep(80)
                    assertEquals(paused, track.positionUs())
                    track.start(1_500_000, true, false, 0f)
                    track.fade(false)
                    await { track.positionUs() > 1_600_000 }
                    await { track.ended() }
                }

                // A silent music source must stay silent to FFT even with hitsounds.
                writeWav(file, false)
                val map = OsuBeatmap("", "", "", null, listOf(OsuTimingPoint(0.0, 250.0)))
                BassTrack(engine, file, map).use { track ->
                    track.start(0, false, false, 0f)
                    Thread.sleep(50)
                    assertEquals(0f, track.outputPeak())
                    track.start(0, false, true, 0.5f)
                    await { track.outputPeak() > 0f }
                    assertEquals(0f, checkNotNull(track.analyze()).spectrum.max())
                }
            }
        } finally {
            file.delete()
        }
    }

    private fun await(condition: () -> Boolean) {
        val start = System.nanoTime()
        while (!condition()) {
            check(System.nanoTime() - start < 3_000_000_000L) { "BASS playback timed out" }
            Thread.sleep(10)
        }
    }

    private fun writeWav(file: File, tone: Boolean) {
        val size = 48000 * 2 * 2
        val wav = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
        wav.put("RIFF".toByteArray()).putInt(size + 36).put("WAVEfmt ".toByteArray())
        wav.putInt(16).putShort(1).putShort(1).putInt(48000).putInt(96000).putShort(2).putShort(16)
        wav.put("data".toByteArray()).putInt(size)
        if (tone) repeat(size / 2) { wav.putShort((4096 * sin(2 * PI * 440 * it / 48000)).toInt().toShort()) }
        file.writeBytes(wav.array())
    }
}
