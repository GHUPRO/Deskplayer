package org.example.deskplayer

import java.io.File
import kotlin.math.exp
import kotlin.math.ceil
import kotlin.math.floor

data class OsuTimingPoint(
    val offsetMs: Double,
    val beatLengthMs: Double,
    val meter: Int = 4,
    val omitFirstBarLine: Boolean = false
) {
    val menuBeatLengthMs: Double
        get() {
            var length = beatLengthMs
            while (length < 50.0) length *= 2
            return length
        }
}

data class OsuMenuBeat(val timeMs: Double, val downbeat: Boolean)

data class OsuBeatmap(
    val title: String,
    val artist: String,
    val audioFile: String,
    val backgroundFile: String?,
    val timing: List<OsuTimingPoint>
) {
    // A red (uninherited) timing point defines a beat grid, not drum onsets.
    fun pulseAt(positionMs: Double): Float {
        val index = timing.binarySearch { it.offsetMs.compareTo(positionMs) }
        val active = if (index >= 0) index else -index - 2
        if (active < 0) return 0f
        val point = timing[active]
        val phaseMs = (positionMs - point.offsetMs) % point.beatLengthMs
        return exp(-phaseMs / 85.0).toFloat().coerceIn(0f, 1f)
    }

    fun nextMenuBeat(positionMs: Double): OsuMenuBeat? {
        if (!positionMs.isFinite() || timing.isEmpty()) return null
        val search = timing.binarySearch { it.offsetMs.compareTo(positionMs) }
        var i = (if (search >= 0) search else -search - 2).coerceAtLeast(0)
        while (i < timing.size) {
            val point = timing[i]
            val length = point.menuBeatLengthMs
            val omit = if (point.omitFirstBarLine) 1L else 0L
            val index = ceil((positionMs - point.offsetMs) / length - 1e-9)
                .toLong().coerceAtLeast(omit)
            val time = point.offsetMs + index * length
            val end = timing.getOrNull(i + 1)?.offsetMs ?: Double.POSITIVE_INFINITY
            if (time < end) return OsuMenuBeat(time, (index - omit) % point.meter.coerceAtLeast(1) == 0L)
            i++
        }
        return null
    }

    fun menuFlashAt(positionMs: Double): Float {
        if (!positionMs.isFinite()) return 0f
        val search = timing.binarySearch { it.offsetMs.compareTo(positionMs) }
        val i = if (search >= 0) search else -search - 2
        val point = timing.getOrNull(i) ?: return 0f
        val length = point.menuBeatLengthMs
        val index = floor((positionMs - point.offsetMs) / length).toLong()
        if (index < (if (point.omitFirstBarLine) 1L else 0L)) return 0f
        val age = (positionMs - point.offsetMs - index * length).coerceAtLeast(0.0)
        return if (age >= 150.0) 0f else exp(-age / 45.0).toFloat()
    }

    companion object {
        fun read(file: File): OsuBeatmap {
            require(file.length() in 1..16_777_216) { "Invalid .osu file size" }
            var section = ""
            val general = mutableMapOf<String, String>()
            val metadata = mutableMapOf<String, String>()
            val timing = mutableMapOf<Double, OsuTimingPoint>()
            var background: String? = null
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { raw ->
                    val line = raw.trim().removePrefix("\uFEFF")
                    if (line.startsWith("[") && line.endsWith("]")) {
                        section = line.substring(1, line.length - 1)
                    } else if (line.isNotBlank() && !line.startsWith("//")) {
                        when (section) {
                            "General", "Metadata" -> {
                                val split = line.indexOf(':')
                                if (split > 0) {
                                    val map = if (section == "General") general else metadata
                                    map[line.substring(0, split).trim()] = line.substring(split + 1).trim()
                                }
                            }
                            "Events" -> if (background == null) {
                                val parts = line.split(',', limit = 3)
                                if (parts.size == 3 && (parts[0].trim() == "0" || parts[0].trim() == "Background")) {
                                    val rest = parts[2].trim()
                                    background = if (rest.startsWith("\""))
                                        rest.substring(1).substringBefore('"')
                                    else rest.substringBefore(',').trim()
                                }
                            }
                            "TimingPoints" -> {
                                val p = line.split(',')
                                val offset = p.getOrNull(0)?.trim()?.toDoubleOrNull()
                                val length = p.getOrNull(1)?.trim()?.toDoubleOrNull()
                                if (offset != null && length != null && offset.isFinite() &&
                                    length.isFinite() && length > 0 && (p.size < 7 || p[6].trim() == "1")) {
                                    val meter = p.getOrNull(2)?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: 4
                                    val flags = p.getOrNull(7)?.trim()?.toIntOrNull() ?: 0
                                    timing[offset] = OsuTimingPoint(offset, length, meter, flags and 8 != 0)
                                }
                            }
                        }
                    }
                }
            }
            fun name(unicode: String, standard: String) =
                metadata[unicode]?.takeIf { it.isNotBlank() } ?: metadata[standard].orEmpty()
            val audio = general["AudioFilename"]?.takeIf { it.isNotBlank() }
                ?: error("Missing AudioFilename")
            return OsuBeatmap(name("TitleUnicode", "Title"), name("ArtistUnicode", "Artist"),
                audio, background, timing.values.sortedBy { it.offsetMs })
        }
    }
}
