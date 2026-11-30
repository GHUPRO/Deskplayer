package org.example.deskplayer

import io.realm.kotlin.internal.interop.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale

/**
 * Imports local osu!lazer songs only. All Realm calls operate on a disposable
 * snapshot; the source database and hashed files are never opened for writing.
 */
object OsuLazerSync {
    val defaultRoot: File
        get() = File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "osu")

    val exportRoot = File(File(System.getProperty("user.home"), "Music"), "OsuLazer")
    val audioExtensions = setOf("mp3", "wav", "flac", "ogg", "m4a", "aac", "opus")
    private val imageExtensions = setOf("jpg", "jpeg", "png", "bmp", "gif", "webp")
    private val hashPattern = Regex("[0-9a-fA-F]{64}")

    data class Report(val imported: Int, val existing: Int, val skipped: Int, val firstError: String?) {
        override fun toString() = "新增 $imported，已存在 $existing，跳过 $skipped" +
            (firstError?.let { "；$it" } ?: "")
    }

    // Must be called off the UI thread and with lazer closed.
    @Synchronized
    fun sync(root: File = defaultRoot): Report {
        val source = File(root, "client.realm")
        require(source.isFile && File(root, "files").isDirectory) {
            "请选择包含 client.realm 和 files 的 lazer 数据目录"
        }
        require(!exportRoot.canonicalFile.toPath().startsWith(root.canonicalFile.toPath())) {
            "导出目录不能位于 lazer 数据目录内"
        }
        val temp = Files.createTempDirectory("deskplayer-osu-").toFile()
        try {
            val snapshot = File(temp, "client.realm")
            val beforeSize = source.length()
            val beforeModified = source.lastModified()
            source.copyTo(snapshot)
            check(source.length() == beforeSize && source.lastModified() == beforeModified &&
                snapshot.length() == beforeSize) { "数据库复制期间发生变化，请关闭 osu!lazer 后重试" }
            return withRealm(snapshot) { realm -> importSets(root, realm) }
        } finally {
            temp.deleteRecursively()
        }
    }

    private fun <T> withRealm(file: File, block: (RealmPointer) -> T): T {
        val api = RealmInterop
        return api.realm_config_new().use { config ->
            api.realm_config_set_path(config, file.absolutePath)
            // Realm Kotlin JVM's realm_open always installs a data-initialization
            // callback, which Core rejects in immutable/read-only modes.
            // Use automatic mode WITHOUT an explicit schema on our private snapshot.
            // No write transaction or schema migration is requested by this reader.
            api.realm_config_set_schema_mode(config, SchemaMode.RLM_SCHEMA_MODE_AUTOMATIC)
            api.realm_create_scheduler().use { scheduler ->
                val (realm, _) = api.realm_open(config, scheduler)
                realm.use {
                    try { block(realm) }
                    finally { api.realm_close(realm) }
                }
            }
        }
    }

    private class Schema(private val realm: RealmPointer) {
        private val api = RealmInterop
        private val properties = mutableMapOf<String, Map<String, PropertyInfo>>()
        fun table(name: String): ClassKey? = api.realm_find_class(realm, name)
        fun property(table: String, name: String): PropertyInfo? =
            properties.getOrPut(table) {
                val key = this.table(table) ?: error("Realm table not found: $table")
                val info = api.realm_get_class(realm, key)
                api.realm_get_class_properties(realm, key, info.numProperties)
                    .associateBy { it.name.lowercase(Locale.ROOT) }
            }[name.lowercase(Locale.ROOT)]

        fun required(table: String, name: String): PropertyInfo =
            property(table, name) ?: error("Realm property not found: $table.$name")

        fun string(obj: RealmObjectPointer, property: PropertyInfo): String? =
            getterScope {
                with(RealmInterop) {
                    val value = realm_get_value(obj, property.key)
                    if (value.getType() == ValueType.RLM_TYPE_STRING) value.getString() else null
                }
            }

        fun bool(obj: RealmObjectPointer, property: PropertyInfo): Boolean =
            getterScope {
                with(RealmInterop) {
                    val value = realm_get_value(obj, property.key)
                    value.getType() == ValueType.RLM_TYPE_BOOL && value.getBoolean()
                }
            }

        fun link(obj: RealmObjectPointer, property: PropertyInfo): Link? =
            getterScope {
                with(RealmInterop) {
                    val value = realm_get_value(obj, property.key)
                    if (value.getType() == ValueType.RLM_TYPE_LINK) value.getLink() else null
                }
            }

        fun eachLinked(obj: RealmObjectPointer, property: PropertyInfo, block: (RealmObjectPointer) -> Unit) {
            api.realm_get_list(obj, property.key).use { list ->
                for (i in 0L until api.realm_list_size(list)) {
                    val link = getterScope {
                        with(RealmInterop) {
                            val value = realm_list_get(list, i)
                            if (value.getType() == ValueType.RLM_TYPE_LINK) value.getLink() else null
                        }
                    } ?: continue
                    api.realm_get_object(realm, link).use(block)
                }
            }
        }

        fun eachRow(table: String, block: (RealmObjectPointer) -> Unit) {
            val key = this.table(table) ?: error("Realm table not found: $table")
            inputScope {
                api.realm_query_parse(realm, key, "TRUEPREDICATE", queryArgsOf(emptyList()))
            }.use { query ->
                api.realm_query_find_all(query).use { results ->
                    for (i in 0L until api.realm_results_count(results)) {
                        val link = getterScope {
                            with(RealmInterop) {
                                val value = realm_results_get(results, i)
                                if (value.getType() == ValueType.RLM_TYPE_LINK) value.getLink() else null
                            }
                        } ?: continue
                        api.realm_get_object(realm, link).use(block)
                    }
                }
            }
        }
    }

    private fun importSets(root: File, realm: RealmPointer): Report {
        val schema = Schema(realm)
        val setTable = listOf("BeatmapSet", "BeatmapSetInfo").firstOrNull { schema.table(it) != null }
            ?: error("不支持的 lazer Realm schema：未找到 BeatmapSet")
        val files = schema.required(setTable, "Files")
        val filename = schema.required(files.linkTarget, "Filename")
        val fileLink = schema.required(files.linkTarget, "File")
        val hash = schema.required(fileLink.linkTarget, "Hash")
        val deleted = schema.property(setTable, "DeletePending")
        val seen = mutableSetOf<String>()
        var added = 0
        var existing = 0
        var skipped = 0
        var firstError: String? = null
        fun skip(e: Exception) {
            skipped++
            if (firstError == null) firstError = e.message ?: e.javaClass.simpleName
        }

        schema.eachRow(setTable) row@{ set ->
            if (deleted != null && schema.bool(set, deleted)) return@row
            val mappings = linkedMapOf<String, String>()
            schema.eachLinked(set, files) usage@{ usage ->
                val name = schema.string(usage, filename) ?: return@usage
                val link = schema.link(usage, fileLink) ?: return@usage
                RealmInterop.realm_get_object(realm, link).use { file ->
                    val value = schema.string(file, hash)
                    if (value != null && hashPattern.matches(value)) {
                        mappings[normalize(name)] = value.lowercase(Locale.ROOT)
                    }
                }
            }
            // Parse each difficulty: different difficulties can use different audio.
            // Only import the main audio referenced in [General], not hitsounds.
            val beatmaps = mappings.entries.filter { it.key.endsWith(".osu") }.sortedBy { it.key }
            for ((_, mapHash) in beatmaps) {
                try {
                    val mapFile = hashedFile(root, mapHash)
                    val map = OsuBeatmap.read(mapFile)
                    val audioHash = mappings[normalize(map.audioFile)]
                        ?: error("找不到谱面音频："+map.audioFile)
                    val ext = map.audioFile.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    require(ext in audioExtensions) { "不支持的音频格式：$ext" }
                    if (audioHash in seen) continue
                    val audio = hashedFile(root, audioHash)
                    val coverHash = map.backgroundFile?.let { mappings[normalize(it)] }
                    val coverExt = map.backgroundFile?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
                    val cover = if (coverHash != null && coverExt in imageExtensions)
                        runCatching { hashedFile(root, coverHash) }.getOrNull() else null
                    val dir = File(exportRoot, audioHash)
                    check(dir.isDirectory || dir.mkdirs()) { "无法创建导出目录：$dir" }
                    // One audio file per hash, even if the title changes between imports.
                    val previous = dir.listFiles()?.firstOrNull {
                        it.isFile && it.extension.lowercase(Locale.ROOT) in audioExtensions
                    }
                    val title = safeName(listOf(map.artist, map.title).filter { it.isNotBlank() }.joinToString(" - "))
                    val target = previous ?: File(dir, "$title.$ext")
                    if (target.isFile && target.length() == audio.length()) {
                        existing++
                    } else {
                        atomicCopy(audio, target)
                        added++
                    }
                    val sidecar = File(dir, "beatmap.osu")
                    // Keep the selected difficulty stable across repeated imports.
                    if (!sidecar.isFile) atomicCopy(mapFile, sidecar)
                    if (cover != null && coverExt != null && dir.listFiles()?.none {
                            it.nameWithoutExtension == "cover" && it.isFile
                        } == true) {
                        atomicCopy(cover, File(dir, "cover.$coverExt"))
                    }
                    seen.add(audioHash)
                } catch (e: Exception) {
                    skip(e)
                }
            }
        }
        return Report(added, existing, skipped, firstError)
    }

    private fun normalize(value: String) =
        value.trim().replace('\\', '/').lowercase(Locale.ROOT)

    private fun hashedFile(root: File, hash: String): File {
        require(hashPattern.matches(hash))
        val result = File(root, "files/"+hash.take(1)+"/"+hash.take(2)+"/"+hash)
        require(result.isFile) { "缺失哈希文件：$hash" }
        return result
    }

    internal fun safeName(name: String): String {
        val clean = name.map { c ->
            if (c.code < 32 || c in "<>:\"/\\|?*") '_' else c
        }.joinToString("").take(120).trim().trimEnd('.', ' ')
        // Prefix avoids Windows reserved device names such as CON and NUL.
        return "osu - " + clean.ifBlank { "untitled" }
    }

    private fun atomicCopy(source: File, target: File) {
        val temp = Files.createTempFile(target.parentFile.toPath(), ".deskplayer-", ".part")
        try {
            Files.copy(source.toPath(), temp, StandardCopyOption.REPLACE_EXISTING)
            try {
                Files.move(temp, target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temp, target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    fun isExportedAudio(file: File): Boolean =
        file.parentFile?.let { parent ->
            hashPattern.matches(parent.name) && parent.parentFile?.canonicalFile == exportRoot.canonicalFile
        } == true

    fun coverFor(file: File): File? = if (isExportedAudio(file))
        file.parentFile.listFiles()?.firstOrNull {
            it.isFile && it.nameWithoutExtension == "cover" &&
                it.extension.lowercase(Locale.ROOT) in imageExtensions
        } else null
}
