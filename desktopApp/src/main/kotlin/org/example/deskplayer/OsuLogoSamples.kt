package org.example.deskplayer

import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import kotlin.random.Random

// Only the two exact original WAVs are used. Both are bundled resources,
// 44100 Hz, signed little-endian 16-bit stereo; no synthesis or resampling.
internal object OsuLogoSamples {
    val heartbeat: ShortArray? by lazy { load("osu-logo-heartbeat.wav") }
    val downbeat: ShortArray? by lazy { load("osu-logo-downbeat.wav") }

    private fun load(name: String): ShortArray? = try {
        val url = checkNotNull(OsuLogoSamples::class.java.getResource("/beat-samples/" + name)) {
            "Missing packaged sample: " + name
        }
        AudioSystem.getAudioInputStream(url).use { pcm ->
            val format = pcm.format
            require(format.encoding == AudioFormat.Encoding.PCM_SIGNED &&
                format.sampleRate == 44100f && format.sampleSizeInBits == 16 &&
                format.channels == 2 && format.frameSize == 4 && !format.isBigEndian) {
                "Unexpected WAV format: " + format
            }
            val bytes = pcm.readNBytes(44100 * 4 * 3)
            require(bytes.isNotEmpty() && bytes.size % 4 == 0)
            ShortArray(bytes.size / 2) { i ->
                val j = i * 2
                ((bytes[j].toInt() and 255) or (bytes[j+1].toInt() shl 8)).toShort()
            }
        }
    } catch (e: Exception) {
        System.err.println("DeskPlayer: beat sample unavailable: " + name + ": " + e.message)
        null
    }
}

// Worker-confined mixer. Original PCM feeds FFT before menu samples are added.
internal class OsuLogoSampleMixer(private val map: OsuBeatmap) {
    private class Voice(val samples: ShortArray, val rate: Double) {
        var position = 0.0
    }
    private val voices = ArrayList<Voice>(8)
    private var lastBeat = Double.NEGATIVE_INFINITY

    fun reset() {
        voices.clear()
        lastBeat = Double.NEGATIVE_INFINITY
    }

    fun mix(pcm: ByteArray, size: Int, startMs: Double, enabled: Boolean, volume: Float) {
        if (!enabled) {
            reset()
            return
        }
        val gain = volume.coerceIn(0f, 1f).toDouble()
        val frames = size / 4
        if (frames == 0 || !startMs.isFinite()) return
        val endMs = startMs + frames * 1000.0 / 44100.0
        var next = map.nextMenuBeat(maxOf(startMs, lastBeat + 0.001))
        if (voices.isEmpty() && (next == null || next.timeMs >= endMs)) return

        for (frame in 0 until frames) {
            val time = startMs + frame * 1000.0 / 44100.0
            val beat = next
            if (beat != null && beat.timeMs < endMs && beat.timeMs <= time + 1000.0 / 44100.0) {
                val sample = if (beat.downbeat) OsuLogoSamples.downbeat else OsuLogoSamples.heartbeat
                if (sample != null) {
                    if (voices.size >= 8) voices.removeAt(0)
                    val rate = if (beat.downbeat) 1.0 else Random.nextDouble(0.95, 1.05)
                    voices.add(Voice(sample, rate))
                }
                lastBeat = beat.timeMs
                next = map.nextMenuBeat(lastBeat + 0.001)
            }
            if (voices.isEmpty()) continue
            var left = 0.0
            var right = 0.0
            var v = voices.size - 1
            while (v >= 0) {
                val voice = voices[v]
                val j = voice.position.toInt()
                val total = voice.samples.size / 2
                if (j >= total) {
                    voices.removeAt(v)
                } else {
                    val k = minOf(j + 1, total - 1)
                    val fraction = voice.position - j
                    left += voice.samples[j*2] * (1-fraction) + voice.samples[k*2] * fraction
                    right += voice.samples[j*2+1] * (1-fraction) + voice.samples[k*2+1] * fraction
                    voice.position += voice.rate
                }
                v--
            }
            val i = frame * 4
            if (gain > 0.0) {
                addSample(pcm, i, left * gain)
                addSample(pcm, i+2, right * gain)
            }
        }
    }

    private fun addSample(pcm: ByteArray, i: Int, value: Double) {
        val music = ((pcm[i].toInt() and 255) or (pcm[i+1].toInt() shl 8)).toShort().toInt()
        val mixed = (music + value).toInt().coerceIn(-32768, 32767)
        pcm[i] = mixed.toByte()
        pcm[i+1] = (mixed shr 8).toByte()
    }
}
