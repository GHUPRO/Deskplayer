package org.example.deskplayer

import java.io.File
import kotlin.math.exp

data class OsuTimingPoint(val offsetMs: Double, val beatLengthMs: Double)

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
                                    timing[offset] = OsuTimingPoint(offset, length)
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
