package org.example.deskplayer

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import java.io.File

// BASS handles are unsigned 32-bit bit patterns (often negative JVM Ints).
internal interface BassApi : Library {
    fun BASS_Init(device: Int, freq: Int, flags: Int, win: Pointer?, clsid: Pointer?): Boolean
    fun BASS_Free(): Boolean
    fun BASS_ErrorGetCode(): Int
    fun BASS_SetConfig(option: Int, value: Int): Boolean
    fun BASS_PluginLoad(file: Pointer, flags: Int): Int
    fun BASS_PluginFree(plugin: Int): Boolean
    fun BASS_StreamCreateFile(type: Int, file: Pointer, offset: Long, length: Long, flags: Int): Int
    fun BASS_StreamFree(handle: Int): Boolean
    fun BASS_ChannelGetLength(handle: Int, mode: Int): Long
    fun BASS_ChannelGetPosition(handle: Int, mode: Int): Long
    fun BASS_ChannelSetPosition(handle: Int, position: Long, mode: Int): Boolean
    fun BASS_ChannelBytes2Seconds(handle: Int, bytes: Long): Double
    fun BASS_ChannelSeconds2Bytes(handle: Int, seconds: Double): Long
    fun BASS_ChannelPlay(handle: Int, restart: Boolean): Boolean
    fun BASS_ChannelPause(handle: Int): Boolean
    fun BASS_ChannelIsActive(handle: Int): Int
    fun BASS_ChannelSetAttribute(handle: Int, attr: Int, value: Float): Boolean
    fun BASS_ChannelSlideAttribute(handle: Int, attr: Int, value: Float, ms: Int): Boolean
    fun BASS_ChannelIsSliding(handle: Int, attr: Int): Boolean
    fun BASS_ChannelGetLevelEx(handle: Int, level: FloatArray, seconds: Float, flags: Int): Boolean
}

internal interface MixApi : Library {
    fun BASS_Mixer_StreamCreate(freq: Int, channels: Int, flags: Int): Int
    fun BASS_Mixer_StreamAddChannelEx(mixer: Int, source: Int, flags: Int, start: Long, length: Long): Boolean
    fun BASS_Mixer_ChannelGetData(source: Int, data: FloatArray, flags: Int): Int
    fun BASS_Mixer_ChannelGetLevelEx(source: Int, levels: FloatArray, seconds: Float, flags: Int): Boolean
}

private const val DECODE = 0x200000
private const val FLOAT = 0x100
private const val PRESCAN = 0x20000
private const val MIX_END = 0x10000
private const val BUFFER = 0x2000
private const val DOWNMIX = 0x400000
private const val ABSOLUTE = 0x1000
private const val AUTO_FREE = 0x40000
private const val VOLUME = 2
private const val FREQUENCY = 1
private const val FFT1024 = Int.MIN_VALUE or 2
private const val MONO_RMS = 1 or 4

internal class BassEngine(device: Int = -1) : AutoCloseable {
    private val dir = System.getProperty("deskplayer.bass.dir")?.takeIf { it.isNotBlank() }?.let { File(it) }
        ?: System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }
            ?.let { File(it, "bass") }?.takeIf { it.isDirectory }
        ?: File(System.getProperty("user.home"), ".deskplayer/bass")

    private fun library(name: String): File = File(dir, System.mapLibraryName(name)).also {
        require(it.isFile) { "缺少 ${it.absolutePath}，请修复安装包。源码运行请执行 gradlew :desktopApp:installBass" }
    }
    internal val api = Native.load(library("bass").absolutePath, BassApi::class.java)
    internal val mix = Native.load(library("bassmix").absolutePath, MixApi::class.java)
    private val unicode = if (Platform.isWindows()) Int.MIN_VALUE else 0

    private fun path(file: File): Memory {
        val bytes = file.absolutePath.toByteArray(if (Platform.isWindows()) Charsets.UTF_16LE else Charsets.UTF_8)
        return Memory(bytes.size + 2L).apply { clear(); write(0, bytes, 0, bytes.size) }
    }

    init {
        // Schedule beat samples ahead of the mixer, without a JVM audio callback.
        api.BASS_SetConfig(1, 10) // update period, ms
        api.BASS_SetConfig(0, 100) // playback buffer, ms
        checkBass(api.BASS_Init(device, 44100, 0, null, null), "初始化输出设备")
        try {
            for (name in listOf("bassflac", "bassopus")) {
                path(library(name)).use { checkBass(api.BASS_PluginLoad(it, unicode) != 0, name) }
            }
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    internal fun checkBass(ok: Boolean, action: String) {
        check(ok) { "BASS $action 失败，错误码 ${api.BASS_ErrorGetCode()}" }
    }

    internal fun open(file: File): Int = path(file).use {
        api.BASS_StreamCreateFile(0, it, 0, 0, DECODE or FLOAT or PRESCAN or unicode)
            .also { h -> checkBass(h != 0, "解码 ${file.name}") }
    }

    override fun close() {
        api.BASS_Free()
        api.BASS_PluginFree(0)
    }
}

// One worker owns the device and all streams. Mixer position is relative to the
// last seek. Rebuilding it also discards previously queued beat samples.
internal class BassTrack(private val engine: BassEngine, file: File, map: OsuBeatmap?) : AutoCloseable {
    private val api = engine.api
    private val mix = engine.mix
    private val source = engine.open(file)
    private val beats = map?.let { OsuLogoSampleMixer(it) }
    private val fountains = map?.let { FountainSounds(it) }
    private var mixer = 0
    private var originUs = 0L
    private val fft = FloatArray(512)
    private val level = FloatArray(1)
    val durationUs: Long

    init {
        try {
            val bytes = api.BASS_ChannelGetLength(source, 0)
            engine.checkBass(bytes > 0, "读取时长")
            durationUs = (api.BASS_ChannelBytes2Seconds(source, bytes) * 1e6).toLong()
        } catch (e: Throwable) {
            api.BASS_StreamFree(source)
            throw e
        }
    }

    fun start(positionUs: Long, paused: Boolean, enabled: Boolean, volume: Float) {
        if (mixer != 0) {
            api.BASS_StreamFree(mixer)
            mixer = 0
        }
        originUs = positionUs.coerceIn(0, (durationUs - 1000).coerceAtLeast(0))
        val bytes = api.BASS_ChannelSeconds2Bytes(source, originUs / 1e6)
        engine.checkBass(api.BASS_ChannelSetPosition(source, bytes, 0), "定位")
        mixer = mix.BASS_Mixer_StreamCreate(44100, 2, MIX_END or FLOAT)
        engine.checkBass(mixer != 0, "创建混音器")
        engine.checkBass(mix.BASS_Mixer_StreamAddChannelEx(mixer, source, BUFFER or DOWNMIX, 0, 0), "添加音乐")
        beats?.reset(originUs / 1000.0)
        fountains?.reset(originUs / 1000.0)
        schedule(originUs, enabled, volume)
        if (paused) {
            engine.checkBass(api.BASS_ChannelSetAttribute(mixer, VOLUME, 0f), "暂停定位")
        } else play()
    }

    private fun addFountain(cue: FountainSounds.Cue, volume: Float): Int {
        val sample = (if (cue.loop) OsuLogoSamples.loop else OsuLogoSamples.shoot) ?: return 0
        val flags = DECODE or (if (cue.loop) 4 else 0) // BASS_SAMPLE_LOOP
        val voice = api.BASS_StreamCreateFile(3, sample, 0, sample.size(), flags)
        if (voice == 0) return 0
        val start = api.BASS_ChannelSeconds2Bytes(mixer, (cue.start - originUs / 1000.0) / 1000.0)
        val length = api.BASS_ChannelSeconds2Bytes(mixer, (cue.stop - cue.start) / 1000.0)
        if (!api.BASS_ChannelSetAttribute(voice, VOLUME, volume) ||
            !mix.BASS_Mixer_StreamAddChannelEx(mixer, voice, ABSOLUTE or AUTO_FREE, start, length.coerceAtLeast(8))) {
            api.BASS_StreamFree(voice)
            return 0
        }
        return voice
    }

    fun schedule(positionUs: Long, enabled: Boolean, volume: Float) {
        fountains?.schedule(positionUs / 1000.0, durationUs / 1000.0, enabled, volume,
            { cue -> addFountain(cue, volume) },
            { handle, gain -> api.BASS_ChannelSetAttribute(handle, VOLUME, gain) })
        beats?.schedule(positionUs / 1000.0, durationUs / 1000.0, enabled) { beat, sample, rate ->
            val voice = api.BASS_StreamCreateFile(3, sample, 0, sample.size(), DECODE) // MEMCOPY
            if (voice != 0) {
                val start = api.BASS_ChannelSeconds2Bytes(mixer, (beat - originUs / 1000.0) / 1000.0)
                val remaining = api.BASS_ChannelSeconds2Bytes(mixer, (durationUs / 1000.0 - beat) / 1000.0)
                if (!api.BASS_ChannelSetAttribute(voice, VOLUME, volume) ||
                    !api.BASS_ChannelSetAttribute(voice, FREQUENCY, 44100f * rate) ||
                    !mix.BASS_Mixer_StreamAddChannelEx(mixer, voice, ABSOLUTE or AUTO_FREE, start, remaining.coerceAtLeast(8))) {
                    api.BASS_StreamFree(voice)
                }
            }
        }
    }

    private fun play() = engine.checkBass(api.BASS_ChannelPlay(mixer, false), "播放")
    fun fade(pausing: Boolean) {
        if (!pausing) play()
        engine.checkBass(api.BASS_ChannelSlideAttribute(mixer, VOLUME, if (pausing) 0f else 1f, 120), "音量渐变")
    }
    fun fading() = api.BASS_ChannelIsSliding(mixer, VOLUME)
    fun pause() = engine.checkBass(api.BASS_ChannelPause(mixer), "暂停")
    fun ended() = api.BASS_ChannelIsActive(mixer) == 0
    fun positionUs(): Long {
        val pos = api.BASS_ChannelGetPosition(mixer, 0)
        engine.checkBass(pos >= 0, "读取播放位置")
        return originUs + (api.BASS_ChannelBytes2Seconds(mixer, pos) * 1e6).toLong()
    }

    internal fun outputPeak(): Float {
        val peak = FloatArray(1)
        engine.checkBass(api.BASS_ChannelGetLevelEx(mixer, peak, 0.05f, 1), "读取混音电平")
        return peak[0]
    }

    fun analyze(): AudioAnalysisFrame? {
        // Read only the buffered music source. Never advance the decoder or analyse hitsounds.
        if (mix.BASS_Mixer_ChannelGetData(source, fft, FFT1024) <= 0) return null
        if (!mix.BASS_Mixer_ChannelGetLevelEx(source, level, 0.023f, MONO_RMS)) return null
        return AudioAnalyzer.process(fft, level[0])
    }

    override fun close() {
        if (mixer != 0) api.BASS_StreamFree(mixer)
        api.BASS_StreamFree(source)
    }
}
