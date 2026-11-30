package org.example.deskplayer

import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

// Optional original non-commercial samples, downloaded by fetchOsuLogoSamples.
// Fallback sounds are independent generated tones; no network during playback.
internal object OsuLogoSamples {
    private val directory = File(System.getProperty("user.home"), ".deskplayer/beat-samples")
    private val format = AudioFormat(44100f, 16, 2, true, false)
    val heartbeat: ShortArray by lazy { load("osu-logo-heartbeat.wav", false) }
    val downbeat: ShortArray by lazy { load("osu-logo-downbeat.wav", true) }

    private fun load(name: String, heavy: Boolean): ShortArray {
        val file = File(directory, name)
        if (file.isFile) {
            try {
                AudioSystem.getAudioInputStream(file).use { raw ->
                    AudioSystem.getAudioInputStream(format, raw).use { pcm ->
                        val bytes = pcm.readNBytes(44100 * 4 * 3)
                        if (bytes.size >= 4) {
                            return ShortArray(bytes.size / 4 * 2) { i ->
                                val j = i * 2
                                ((bytes[j].toInt() and 255) or (bytes[j+1].toInt() shl 8)).toShort()
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                System.err.println("DeskPlayer: cannot load " + name + "; using generated click: " + e.message)
            }
        }
        val frames = if (heavy) 6615 else 4410
        val frequency = if (heavy) 105.0 else 180.0
        return ShortArray(frames * 2) { i ->
            val t = (i / 2) / 44100.0
            val attack = (t / 0.002).coerceIn(0.0, 1.0)
            val tone = sin(2 * Math.PI * frequency * t) +
                0.4 * sin(2 * Math.PI * frequency * 2.7 * t) * exp(-t / 0.009)
            (tone * exp(-t / 0.025) * attack * 12000).toInt().toShort()
        }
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

    fun mix(pcm: ByteArray, size: Int, startMs: Double, enabled: Boolean) {
        if (!enabled) {
            reset()
            return
        }
        val frames = size / 4
        if (frames == 0 || !startMs.isFinite()) return
        val endMs = startMs + frames * 1000.0 / 44100.0
        var next = map.nextMenuBeat(maxOf(startMs, lastBeat + 0.001))
        if (voices.isEmpty() && (next == null || next.timeMs >= endMs)) return

        for (frame in 0 until frames) {
            val time = startMs + frame * 1000.0 / 44100.0
            val beat = next
            if (beat != null && beat.timeMs < endMs && beat.timeMs <= time + 1000.0 / 44100.0) {
                if (voices.size >= 8) voices.removeAt(0)
                val sample = if (beat.downbeat) OsuLogoSamples.downbeat else OsuLogoSamples.heartbeat
                val rate = if (beat.downbeat) 1.0 else Random.nextDouble(0.95, 1.05)
                voices.add(Voice(sample, rate))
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
            addSample(pcm, i, left)
            addSample(pcm, i+2, right)
        }
    }

    private fun addSample(pcm: ByteArray, i: Int, value: Double) {
        val music = ((pcm[i].toInt() and 255) or (pcm[i+1].toInt() shl 8)).toShort().toInt()
        val mixed = (music + value * 0.35).toInt().coerceIn(-32768, 32767)
        pcm[i] = mixed.toByte()
        pcm[i+1] = (mixed shr 8).toByte()
    }
}
