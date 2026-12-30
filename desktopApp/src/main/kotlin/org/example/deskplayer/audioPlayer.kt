package org.example.deskplayer

import androidx.compose.runtime.mutableStateOf
import org.example.deskplayer.PlayerState.currentPlayMode
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong


object AudioPlayer {
    private class Session(val file: File, val osuMap: OsuBeatmap?) {
        @Volatile var paused = false
        @Volatile var visualUs = -1L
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

    private var engine: BassEngine? = null
    val playbackError = mutableStateOf("")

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

    @Volatile var visualsEnabled = true

    internal fun fountainAgeMs(previous: Int): Float {
        val session = active ?: return -1f
        val us = session.visualUs
        if (us < 0L || !visualsEnabled) return -1f
        return session.osuMap?.fountainAgeMs(us / 1000.0, previous) ?: -1f
    }

    fun play(path: String) {
        if (!PlayerPlatform.preparePlayback()) return
        val map = MusicLibrary.musicList.firstOrNull { it.path == path }?.osuBeatmap
            ?.takeIf { it.timing.isNotEmpty() }
        val session = Session(PlayerPlatform.audioFile(path), map)
        synchronized(lock) {
            pauseRequested.value = false
            playbackError.value = ""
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
            val file = session.file
            require(file.isFile) { "找不到文件 ${file.name}" }
            AudioAnalyzer.reset()
            val device = engine ?: BassEngine().also { engine = it }
            BassTrack(device, file, session.osuMap).use { track ->
                if (active !== session) return
                session.durationUs = track.durationUs
                track.start(0, false, logoSoundOn, logoGain)
                publish(session) {
                    duration.value = session.durationUs / 1_000_000L
                    session.ready = true
                    isPlaying.value = true
                }
                var pausing = false
                var stoppedForPause = false
                while (active === session) {
                    val requested = session.seek.getAndSet(-1L)
                    if (requested >= 0L) {
                        pausing = session.paused
                        stoppedForPause = pausing
                        track.start(requested, pausing, logoSoundOn, logoGain)
                        AudioAnalyzer.reset()
                        publish(session) {
                            resetVisual()
                            session.visualUs = -1L
                            updatePosition(session, requested)
                        }
                    }
                    val paused = session.paused
                    if (paused && stoppedForPause) {
                        Thread.sleep(10)
                        continue
                    }
                    if (!stoppedForPause && track.ended()) {
                        synchronized(lock) {
                            if (active === session && !session.paused && session.seek.get() < 0L) {
                                completed = true
                                session.ready = false
                            }
                        }
                        if (completed) break
                        Thread.sleep(10)
                        continue
                    }
                    if (paused != pausing) {
                        track.fade(paused)
                        pausing = paused
                        stoppedForPause = false
                    }
                    if (pausing && !track.fading()) {
                        track.pause()
                        stoppedForPause = true
                    }
                    val now = track.positionUs()
                    track.schedule(now, logoSoundOn, logoGain)
                    val visual = visualsEnabled
                    val frame = if (visual) track.analyze() else null
                    publish(session) {
                        updatePosition(session, now)
                        if (frame != null) {
                            spectrum.value = frame.spectrum
                            audioRms.value = frame.rms
                            if (session.osuMap == null) beatStrength.value = frame.beatStrength
                        }
                        if (visual) session.osuMap?.let { map ->
                            session.visualUs = now
                            val ms = now / 1000.0
                            rotationBoost.value = map.rotationBoostAt(ms)
                            sideFlash.value = map.sideFlashAt(ms)
                            beatStrength.value = map.pulseAt(ms)
                            logoFlash.value = if (logoSoundOn) map.menuFlashAt(ms) else 0f
                        }
                    }
                    Thread.sleep(if (visual || pausing) 10 else 40)
                }
            }
        } catch (e: Throwable) {
            if (e !is Exception && e !is LinkageError) throw e
            publish(session) {
                playbackError.value = e.message ?: e.javaClass.simpleName
                e.printStackTrace()
            }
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
            PlayerPlatform.onMain {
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
            worker.execute { engine?.close(); engine = null }
            hasOsuTiming.value = false
            isPlaying.value = false
            resetVisual()
        }
    }

    // Retained for source compatibility.
    fun updateProgress() = Unit
}
