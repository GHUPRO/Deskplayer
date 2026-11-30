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

                        if (session.paused) {
                            eofWaitStarted = 0L
                            if (running) {
                                line.stop()
                                running = false
                            }
                            Thread.sleep(10)
                            continue
                        }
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
                            val written = line.write(pcm, offset, count)
                            offset += written
                            if (offset == size) publish(session) {
                                updatePosition(session, timestamp)
                                // Estimate audible time by subtracting queued PCM duration.
                                session.osuMap?.let { map ->
                                    val queuedBytes = (line.bufferSize - line.available()).coerceAtLeast(0)
                                    val queuedMs = queuedBytes * 1000.0 / (44100 * 4)
                                    // FFmpeg timestamp is the start of the decoded PCM frame.
                                    val frameMs = size * 1000.0 / (44100 * 4)
                                    val audibleMs = (timestamp / 1000.0 + frameMs - queuedMs).coerceAtLeast(0.0)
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
            active = null
            hasOsuTiming.value = false
            isPlaying.value = false
            resetVisual()
        }
    }

    // Retained for source compatibility.
    fun updateProgress() = Unit
}
