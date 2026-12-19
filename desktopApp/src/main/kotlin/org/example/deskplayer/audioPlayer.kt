package org.example.deskplayer

import androidx.compose.runtime.mutableStateOf
import org.bytedeco.ffmpeg.global.avutil.AV_SAMPLE_FMT_S16
import org.bytedeco.javacv.FFmpegFrameGrabber
import org.example.deskplayer.PlayerState.currentPlayMode
import java.io.File
import java.nio.ShortBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.swing.SwingUtilities

// Ramp over 120 ms of submitted stereo PCM. Keep the original decoder buffer
// intact so a partial line write can be retried without applying gain twice.
internal class PauseRamp {
    private val frames = 44100 * 120 / 1000
    private var level = frames
    val silent get() = level == 0
    val full get() = level == frames

    fun reset(paused: Boolean) { level = if (paused) 0 else frames }

    fun render(src: ByteArray, offset: Int, dst: ByteArray, bytes: Int, paused: Boolean): Int {
        val count = if (paused) minOf(bytes, level * 4) else bytes
        val direction = if (paused) -1 else 1
        for (i in 0 until count step 4) {
            val gain = (level + direction * (i / 4 + 1)).coerceIn(0, frames)
            for (j in i..i + 2 step 2) {
                val sample = (src[offset + j].toInt() and 255) or (src[offset + j + 1].toInt() shl 8)
                val scaled = sample * gain / frames
                dst[j] = scaled.toByte()
                dst[j + 1] = (scaled shr 8).toByte()
            }
        }
        return count
    }

    fun advance(bytes: Int, paused: Boolean) {
        level = (level + (if (paused) -bytes else bytes) / 4).coerceIn(0, frames)
    }
}

object AudioPlayer {
    private class Session(val path: String, val osuMap: OsuBeatmap?) {
        @Volatile var paused = false
        @Volatile var durationUs = 0L
        // Accessed under lock; commands only target a live device.
        var ready = false
        val seek = AtomicLong(-1L)
    }

    private val lock = Any()
    @Volatile private var active: Session? = null
    // The decoder, audio line and analyzer have exactly one owner.
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "AudioPlayback").apply { isDaemon = true }
    }

    val isPlaying = mutableStateOf(false)
    val currentPosition = mutableStateOf(0L)
    val duration = mutableStateOf(0L)
    val progress = mutableStateOf(0f)
    val currentPath = mutableStateOf("")
    val spectrum = mutableStateOf(FloatArray(200))
    val audioRms = mutableStateOf(0f)
    val beatStrength = mutableStateOf(0f)
    val logoSoundEnabled = mutableStateOf(false)
    val hasOsuTiming = mutableStateOf(false)
    val rotationBoost = mutableStateOf(0f)
    val sideFlash = mutableStateOf(0f)
    val pauseRequested = mutableStateOf(false)
    val logoFlash = mutableStateOf(0f)
    @Volatile private var logoSoundOn = false
    private val logoVolumeState = androidx.compose.runtime.mutableFloatStateOf(0.35f)
    val logoSoundVolume: androidx.compose.runtime.FloatState get() = logoVolumeState
    @Volatile private var logoGain = 0.35f

    fun setLogoSoundVolume(value: Float) {
        val normalized = value.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: return
        logoGain = normalized
        logoVolumeState.floatValue = normalized
    }

    fun toggleLogoSound() {
        synchronized(lock) {
            logoSoundOn = !logoSoundOn
            logoSoundEnabled.value = logoSoundOn
            logoFlash.value = 0f
        }
    }

    private val outputFormat = AudioFormat(44100f, 16, 2, true, false)

    private fun resetVisual() {
        rotationBoost.value = 0f
        sideFlash.value = 0f
        spectrum.value = FloatArray(200)
        audioRms.value = 0f
        beatStrength.value = 0f
        logoFlash.value = 0f
    }

    private inline fun publish(session: Session, action: () -> Unit) {
        synchronized(lock) {
            if (active === session) action()
        }
    }

    fun play(path: String) {
        val map = MusicLibrary.musicList.firstOrNull { it.path == path }?.osuBeatmap
            ?.takeIf { it.timing.isNotEmpty() }
        val session = Session(path, map)
        synchronized(lock) {
            pauseRequested.value = false
            active = session
            isPlaying.value = false
            currentPath.value = path
            hasOsuTiming.value = map != null
            currentPosition.value = 0L
            duration.value = 0L
            progress.value = 0f
            resetVisual()
            worker.execute { runSession(session) }
        }
    }

    private fun runSession(session: Session) {
        if (active !== session) return
        var completed = false
        try {
            AudioAnalyzer.reset()
            val logoMixer = session.osuMap?.let { OsuLogoSampleMixer(it) }
            val file = File(session.path)
            require(file.isFile) { "Music file not found: ${session.path}" }

            val decoder = FFmpegFrameGrabber(file)
            try {
                decoder.setSampleRate(44100)
                decoder.setAudioChannels(2)
                decoder.setSampleFormat(AV_SAMPLE_FMT_S16)
                decoder.start()
                if (active !== session) return
                session.durationUs = decoder.lengthInTime
                publish(session) { duration.value = session.durationUs / 1_000_000L }

                val line = AudioSystem.getSourceDataLine(outputFormat)
                try {
                    // Small buffer bounds playback latency and cancellation delay.
                    line.open(outputFormat, 16384)
                    if (active !== session) return
                    var running = !session.paused
                    if (running) line.start()
                    publish(session) {
                        session.ready = true
                        isPlaying.value = !session.paused
                    }

                    val ramp = PauseRamp()
                    val scratch = ByteArray(line.bufferSize)
                    var pauseDrainStart = 0L
                    var pcm = ByteArray(8192)
                    var offset = 0
                    var size = 0
                    var timestamp = 0L
                    var eof = false
                    var eofWaitStarted = 0L
                    val eofTimeoutNanos = (line.bufferSize.toLong() * 1_000_000_000L /
                        (44100L * 4L)) + 750_000_000L
                    while (active === session) {
                        val requested = session.seek.getAndSet(-1L)
                        if (requested >= 0L) {
                            line.flush()
                            ramp.reset(session.paused)
                            pauseDrainStart = 0L
                            eofWaitStarted = 0L
                            decoder.setTimestamp(requested)
                            AudioAnalyzer.reset()
                            logoMixer?.reset()
                            offset = 0
                            size = 0
                            eof = false
                            timestamp = requested
                            publish(session) {
                                resetVisual()
                                updatePosition(session, requested)
                            }
                        }

                        val pausing = session.paused
                        if (pausing && (ramp.silent || eof)) {
                            eofWaitStarted = 0L
                            if (running) {
                                // Allow the queued fade to reach the speakers without blocking seek/resume.
                                val now = System.nanoTime()
                                if (pauseDrainStart == 0L) pauseDrainStart = now
                                if (line.available() < line.bufferSize && now - pauseDrainStart < eofTimeoutNanos) {
                                    Thread.sleep(4)
                                    continue
                                }
                                line.stop()
                                running = false
                            }
                            Thread.sleep(10)
                            continue
                        }
                        pauseDrainStart = 0L
                        if (!running) {
                            line.start()
                            running = true
                        }

                        if (offset == size) {
                            if (eof) {
                                // Java Sound mixers do not all report exact frame positions.
                                // Poll queue capacity, with a bounded fallback, without blocking commands.
                                val now = System.nanoTime()
                                if (eofWaitStarted == 0L) eofWaitStarted = now
                                if (line.available() >= line.bufferSize ||
                                    now - eofWaitStarted >= eofTimeoutNanos) {
                                    synchronized(lock) {
                                        if (active === session && !session.paused && session.seek.get() < 0L) {
                                            completed = true
                                            session.ready = false
                                        }
                                    }
                                    if (completed || active !== session) break
                                }
                                Thread.sleep(5)
                                continue
                            }
                            val frame = decoder.grabSamples()
                            if (frame == null) {
                                eof = true
                                continue
                            }
                            val samples = frame.samples ?: continue
                            val buffer = samples.firstOrNull() as? ShortBuffer
                                ?: error("Expected interleaved 16-bit PCM")
                            val analysis = AudioAnalyzer.process(buffer)
                            if (analysis != null) publish(session) {
                                spectrum.value = analysis.spectrum
                                audioRms.value = analysis.rms
                                if (session.osuMap == null) beatStrength.value = analysis.beatStrength
                            }

                            size = buffer.remaining() / 2 * 4
                            if (pcm.size < size) pcm = ByteArray(size)
                            offset = 0
                            var i = 0
                            while (i < size) {
                                val value = buffer.get().toInt()
                                pcm[i++] = value.toByte()
                                pcm[i++] = (value shr 8).toByte()
                            }
                            timestamp = decoder.timestamp
                            logoMixer?.mix(pcm, size, timestamp / 1000.0, logoSoundOn, logoGain)
                        }

                        // Only write the available, frame-aligned portion so pause/seek/stop
                        // can be serviced even when the device buffer is full.
                        val count = minOf(line.available(), size - offset) / 4 * 4
                        if (count > 0) {
                            val written = if (pausing || !ramp.full) {
                                val bytes = ramp.render(pcm, offset, scratch, count, pausing)
                                line.write(scratch, 0, bytes).also { ramp.advance(it, pausing) }
                            } else line.write(pcm, offset, count)
                            offset += written
                            if (offset == size) publish(session) {
                                updatePosition(session, timestamp)
                                // Estimate audible time by subtracting queued PCM duration.
                                val queuedBytes = (line.bufferSize - line.available()).coerceAtLeast(0)
                                val audibleUs = (timestamp + (size - queuedBytes) * 1_000_000.0 /
                                    (44100 * 4)).coerceAtLeast(0.0)
                                session.osuMap?.let { map ->
                                    val audibleMs = audibleUs / 1000.0
                                    rotationBoost.value = map.rotationBoostAt(audibleMs)
                                    sideFlash.value = map.sideFlashAt(audibleMs)
                                    beatStrength.value = map.pulseAt(audibleMs)
                                    logoFlash.value = if (logoSoundOn) map.menuFlashAt(audibleMs) else 0f
                                }
                            }
                        } else {
                            Thread.sleep(5)
                        }
                    }
                } finally {
                    runCatching { line.stop() }
                    runCatching { line.flush() }
                    runCatching { line.close() }
                }
            } finally {
                runCatching { decoder.stop() }
                runCatching { decoder.release() }
            }
        } catch (e: Exception) {
            if (active === session) e.printStackTrace()
        } finally {
            publish(session) {
                session.ready = false
                isPlaying.value = false
                resetVisual()
                if (completed) {
                    currentPosition.value = duration.value
                    progress.value = 1f
                }
            }
        }

        if (completed) {
            // Playlist operations belong to the UI thread, not the decoder thread.
            SwingUtilities.invokeLater {
                synchronized(lock) {
                    if (active === session && !session.paused && session.seek.get() < 0L) {
                        when (currentPlayMode) {
                            "单曲" -> stillMusicPlay()
                            "随机" -> randomMusicPlay()
                            else -> nextMusicPlay()
                        }
                    }
                }
            }
        }
    }

    private fun updatePosition(session: Session, position: Long) {
        currentPosition.value = position.coerceAtLeast(0L) / 1_000_000L
        val total = session.durationUs
        if (total > 0L) {
            progress.value = (position.toDouble() / total).toFloat().coerceIn(0f, 1f)
        }
    }

    fun togglePlay() {
        synchronized(lock) {
            val session = active ?: return
            if (!session.ready) return
            session.paused = !session.paused
            pauseRequested.value = session.paused
            isPlaying.value = !session.paused
        }
    }

    fun seekTo(progress: Float) {
        synchronized(lock) {
            val session = active ?: return
            if (session.ready && session.durationUs > 0L) {
                session.seek.set((progress.coerceIn(0f, 1f).toDouble() * session.durationUs).toLong())
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            pauseRequested.value = false
            active = null
            hasOsuTiming.value = false
            isPlaying.value = false
            resetVisual()
        }
    }

    // Retained for source compatibility.
    fun updateProgress() = Unit
}
