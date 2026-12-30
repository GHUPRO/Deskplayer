package org.example.deskplayer

import com.un4seen.bass.BASS.*
import com.un4seen.bass.BASSmix.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

internal class BassEngine : AutoCloseable {
    init {
        BASS_SetConfig(BASS_CONFIG_UPDATEPERIOD, 10)
        BASS_SetConfig(BASS_CONFIG_BUFFER, 100)
        if (!BASS_Init(-1, 44100, BASS_DEVICE_AUDIOTRACK)) {
            android.util.Log.w("DeskPlayer", "AudioTrack failed (${BASS_ErrorGetCode()}), using default output")
            checkBass(BASS_Init(-1, 44100, 0), "初始化")
        }
        for (name in listOf("bassflac", "bassopus")) {
            val plugin = File(PlayerApp.instance.applicationInfo.nativeLibraryDir, "lib$name.so")
            if (BASS_PluginLoad(plugin.path, 0) == 0)
                android.util.Log.w("DeskPlayer", "$name: ${BASS_ErrorGetCode()}")
        }
    }

    fun open(file: File) = BASS_StreamCreateFile(file.path, 0L, 0L,
        BASS_STREAM_DECODE or BASS_SAMPLE_FLOAT or BASS_STREAM_PRESCAN).also {
            checkBass(it != 0, "解码")
        }

    fun checkBass(ok: Boolean, action: String) {
        check(ok) { "BASS $action 失败 · ${BASS_ErrorGetCode()}" }
    }
    override fun close() { BASS_Free(); BASS_PluginFree(0) }
}

// Keep the direct buffers alive for the entire lifetime of every beat voice.
private object BeatSamples {
    fun load(name: String, prefix: String = "osu-logo"): ByteBuffer {
        val bytes = PlayerApp.instance.assets.open("$prefix-$name.wav").use { it.readBytes() }
        return ByteBuffer.allocateDirect(bytes.size).apply { put(bytes); rewind() }
    }
    val shoot by lazy { load("shoot", "fountain") }
    val loop by lazy { load("loop", "fountain") }
    val downbeat by lazy { load("downbeat") }
    val heartbeat by lazy { load("heartbeat") }
}

internal class BassTrack(private val engine: BassEngine, file: File, private val map: OsuBeatmap?) : AutoCloseable {
    private val source = engine.open(file)
    private var cursor = 0.0
    private val fftBuffer = ByteBuffer.allocateDirect(512 * 4).order(ByteOrder.nativeOrder())
    private val floats = fftBuffer.asFloatBuffer()
    private val fountains = map?.let { FountainSounds(it) }
    private var mixer = 0
    private var originUs = 0L
    private val fft = FloatArray(512)
    private val level = FloatArray(1)
    val durationUs: Long

    init {
        try {
            val bytes = BASS_ChannelGetLength(source, 0)
            engine.checkBass(bytes > 0, "读取时长")
            durationUs = (BASS_ChannelBytes2Seconds(source, bytes) * 1e6).toLong()
        } catch (e: Throwable) {
            BASS_StreamFree(source)
            throw e
        }
    }

    fun start(positionUs: Long, paused: Boolean, enabled: Boolean, volume: Float) {
        if (mixer != 0) {
            BASS_StreamFree(mixer)
            mixer = 0
        }
        originUs = positionUs.coerceIn(0, (durationUs - 1000).coerceAtLeast(0))
        val bytes = BASS_ChannelSeconds2Bytes(source, originUs / 1e6)
        engine.checkBass(BASS_ChannelSetPosition(source, bytes, 0), "定位")
        mixer = BASS_Mixer_StreamCreate(44100, 2, BASS_MIXER_END or BASS_SAMPLE_FLOAT)
        engine.checkBass(mixer != 0, "创建混音器")
        engine.checkBass(BASS_Mixer_StreamAddChannelEx(mixer, source, BASS_MIXER_CHAN_BUFFER or BASS_MIXER_CHAN_DOWNMIX, 0, 0), "添加音乐")
        cursor = originUs / 1000.0
        fountains?.reset(originUs / 1000.0)
        schedule(originUs, enabled, volume)
        if (paused) {
            engine.checkBass(BASS_ChannelSetAttribute(mixer, BASS_ATTRIB_VOL, 0f), "暂停定位")
        } else play()
    }

    private fun addFountain(cue: FountainSounds.Cue, volume: Float): Int {
        val sample = if (cue.loop) BeatSamples.loop else BeatSamples.shoot
        val flags = BASS_STREAM_DECODE or (if (cue.loop) BASS_SAMPLE_LOOP else 0)
        val voice = BASS_StreamCreateFile(sample, 0L, sample.capacity().toLong(), flags)
        if (voice == 0) return 0
        val start = BASS_ChannelSeconds2Bytes(mixer, (cue.start - originUs / 1000.0) / 1000.0)
        val length = BASS_ChannelSeconds2Bytes(mixer, (cue.stop - cue.start) / 1000.0)
        if (!BASS_ChannelSetAttribute(voice, BASS_ATTRIB_VOL, volume) ||
            !BASS_Mixer_StreamAddChannelEx(mixer, voice, BASS_MIXER_CHAN_ABSOLUTE or BASS_MIXER_CHAN_AUTOFREE, start, length.coerceAtLeast(8))) {
            BASS_StreamFree(voice)
            return 0
        }
        return voice
    }

    fun schedule(positionUs: Long, enabled: Boolean, volume: Float) {
        fountains?.schedule(positionUs / 1000.0, durationUs / 1000.0, enabled, volume,
            { cue -> addFountain(cue, volume) },
            { handle, gain -> BASS_ChannelSetAttribute(handle, BASS_ATTRIB_VOL, gain) })
        val grid = map ?: return
        val now = positionUs / 1000.0
        if (!enabled) { cursor = maxOf(now, cursor); return }
        val end = minOf(now + 180, durationUs / 1000.0)
        while (cursor < end) {
            val next = grid.nextMenuBeat(cursor) ?: return
            val beat = next.timeMs
            if (beat >= end) return
            cursor = beat + 0.001
            if (beat < now - 10) continue
            val sample = if (next.downbeat) BeatSamples.downbeat else BeatSamples.heartbeat
            val rate = if (next.downbeat) 1f else Random.nextDouble(0.95, 1.05).toFloat()
            val voice = BASS_StreamCreateFile(sample, 0L, sample.capacity().toLong(), BASS_STREAM_DECODE)
            if (voice != 0) {
                val start = BASS_ChannelSeconds2Bytes(mixer, (beat - originUs / 1000.0) / 1000.0)
                val remaining = BASS_ChannelSeconds2Bytes(mixer, (durationUs / 1000.0 - beat) / 1000.0)
                if (!BASS_ChannelSetAttribute(voice, BASS_ATTRIB_VOL, volume) ||
                    !BASS_ChannelSetAttribute(voice, BASS_ATTRIB_FREQ, 44100f * rate) ||
                    !BASS_Mixer_StreamAddChannelEx(mixer, voice, BASS_MIXER_CHAN_ABSOLUTE or BASS_MIXER_CHAN_AUTOFREE, start, remaining.coerceAtLeast(8))) {
                    BASS_StreamFree(voice)
                }
            }
        }
    }

    private fun play() = engine.checkBass(BASS_ChannelPlay(mixer, false), "播放")
    fun fade(pausing: Boolean) {
        if (!pausing) play()
        engine.checkBass(BASS_ChannelSlideAttribute(mixer, BASS_ATTRIB_VOL, if (pausing) 0f else 1f, 120), "音量渐变")
    }
    fun fading() = BASS_ChannelIsSliding(mixer, BASS_ATTRIB_VOL)
    fun pause() = engine.checkBass(BASS_ChannelPause(mixer), "暂停")
    fun ended() = BASS_ChannelIsActive(mixer) == 0
    fun positionUs(): Long {
        val pos = BASS_ChannelGetPosition(mixer, 0)
        engine.checkBass(pos >= 0, "读取播放位置")
        return originUs + (BASS_ChannelBytes2Seconds(mixer, pos) * 1e6).toLong()
    }

    fun analyze(): AudioAnalysisFrame? {
        // Read only the buffered music source. Never advance the decoder or analyse hitsounds.
        if (BASS_Mixer_ChannelGetData(source, fftBuffer, BASS_DATA_FFT1024) <= 0) return null
        if (!BASS_Mixer_ChannelGetLevelEx(source, level, 0.023f, BASS_LEVEL_MONO or BASS_LEVEL_RMS)) return null
        floats.rewind()
        floats.get(fft)
        return AudioAnalyzer.process(fft, level[0])
    }

    override fun close() {
        if (mixer != 0) BASS_StreamFree(mixer)
        BASS_StreamFree(source)
    }
}
