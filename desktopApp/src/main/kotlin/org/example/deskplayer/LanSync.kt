package org.example.deskplayer

import java.io.*
import java.net.Socket
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.*

internal const val SYNC_PORT = 39428
private const val MAGIC = 0x44535031
private val hashPattern = Regex("[0-9a-f]{64}")

internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
internal fun ByteArray.sha256() = MessageDigest.getInstance("SHA-256").digest(this).hex()

internal data class AssetRef(val hash: String, val bytes: Long) {
    init { require(hashPattern.matches(hash) && bytes in 1..4_294_967_296L) }
}

internal data class Entry(val id: String, val title: String, val audio: AssetRef,
                          val map: AssetRef?, val cover: AssetRef?) {
    init {
        require(hashPattern.matches(id) && title.length in 1..4096)
        require((map?.bytes ?: 0) <= 16_777_216 && (cover?.bytes ?: 0) <= 33_554_432)
    }
    val assets get() = listOfNotNull(audio, map, cover)
}

internal data class Changes(val added: Int, val updated: Int, val removed: Int, val bytes: Long) {
    override fun toString() = "新增 $added · 更新 $updated · 删除 $removed · 传输 ${bytes / 1048576} MB"
}

// Hashes are the only filenames on the receiver. Sender paths never cross the wire.
internal object LanSync {
    // The same six certificate digest bytes fit in eight URL-safe characters.
    internal fun pairingCode(cert: ByteArray): String =
        java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(cert).copyOf(6))

    fun validPin(pin: String) = pin.matches(Regex("[A-Za-z0-9_-]{8}|[0-9a-fA-F]{12}"))

    internal fun matchesPin(cert: ByteArray, pin: String): Boolean = when (pin.length) {
        8 -> pairingCode(cert) == pin
        12 -> cert.sha256().take(12).equals(pin, ignoreCase = true)
        else -> false
    }

    fun client(pin: String): SSLSocket {
        require(validPin(pin))
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<X509Certificate>, auth: String) = throw CertificateException()
            override fun checkServerTrusted(chain: Array<X509Certificate>, auth: String) {
                if (chain.size != 1 || !matchesPin(chain[0].encoded, pin))
                    throw CertificateException("配对码不匹配")
            }
        }), null)
        return ctx.socketFactory.createSocket() as SSLSocket
    }

    fun writeIndex(out: DataOutputStream, entries: List<Entry>) {
        require(entries.size <= 100_000)
        out.writeInt(MAGIC)
        out.writeInt(entries.size)
        for (item in entries) {
            out.writeUTF(item.id)
            out.writeUTF(item.title)
            for (asset in listOf(item.audio, item.map, item.cover)) {
                out.writeBoolean(asset != null)
                if (asset != null) { out.writeUTF(asset.hash); out.writeLong(asset.bytes) }
            }
        }
        out.flush()
    }

    fun readIndex(input: DataInputStream): List<Entry> {
        require(input.readInt() == MAGIC) { "不兼容的同步版本" }
        val count = input.readInt()
        require(count in 0..100_000)
        fun asset() = if (input.readBoolean()) AssetRef(input.readUTF(), input.readLong()) else null
        val ids = hashSetOf<String>()
        return List(count) {
            val id = input.readUTF()
            require(ids.add(id))
            Entry(id, input.readUTF(), requireNotNull(asset()), asset(), asset())
        }
    }

    fun index(dir: File): List<Entry> {
        val file = File(dir, "index")
        return if (file.exists()) file.inputStream().buffered().let { DataInputStream(it).use(::readIndex) }
            else emptyList()
    }

    fun send(socket: Socket, entries: List<Entry>, files: Map<String,File>, status: (String) -> Unit) {
        val out = DataOutputStream(socket.getOutputStream().buffered())
        val input = DataInputStream(socket.getInputStream().buffered())
        writeIndex(out, entries)
        status("等待手机确认变更")
        val count = input.readInt()
        require(count in 0..files.size)
        val sent = hashSetOf<String>()
        repeat(count) { i ->
            val key = input.readUTF()
            require(sent.add(key))
            val file = files.getValue(key)
            status("正在发送 ${i+1} / $count")
            file.inputStream().use { it.copyTo(out, 65536) }
            out.flush()
        }
        out.writeInt(MAGIC)
        out.flush()
        check(input.readInt() == MAGIC)
    }

    fun receive(socket: Socket, dir: File, confirm: (Changes) -> Boolean, status: (String) -> Unit): Changes {
        dir.mkdirs()
        val input = DataInputStream(socket.getInputStream().buffered())
        val out = DataOutputStream(socket.getOutputStream().buffered())
        val old = index(dir).associateBy { it.id }
        val entries = readIndex(input)
        val assets = entries.flatMap { it.assets }.distinctBy { it.hash }
        val missing = assets.filter { File(dir, it.hash).length() != it.bytes }
        val added = entries.count { it.id !in old }
        val changes = Changes(added, entries.count { it.id in old && old[it.id] != it },
            old.size - entries.size + added, missing.sumOf { it.bytes })
        check(confirm(changes)) { "已取消同步" }
        require(dir.usableSpace > changes.bytes + 16_777_216L) { "手机存储空间不足" }
        out.writeInt(missing.size)
        out.flush()
        val temp = File(dir, "incoming.tmp")
        try {
            val buffer = ByteArray(65536)
            missing.forEachIndexed { i, ref ->
                status("接收文件 ${i+1} / ${missing.size}")
                out.writeUTF(ref.hash)
                out.flush()
                val digest = MessageDigest.getInstance("SHA-256")
                temp.outputStream().use { file ->
                    var left = ref.bytes
                    while (left > 0) {
                        val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                        if (n < 0) throw EOFException("传输中断")
                        file.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        left -= n
                    }
                }
                check(digest.digest().hex() == ref.hash) { "校验失败，请重新同步" }
                Files.move(temp.toPath(), File(dir, ref.hash).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            }
            require(input.readInt() == MAGIC)
            // The single index swap commits additions, replacements and removals together.
            temp.outputStream().use { file ->
                writeIndex(DataOutputStream(file.buffered()), entries)
                file.fd.sync()
            }
            Files.move(temp.toPath(), File(dir, "index").toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            runCatching { out.writeInt(MAGIC); out.flush() }
            return changes
        } finally {
            temp.delete()
            // Keep only content referenced by the last committed manifest.
            val keep = index(dir).flatMap { it.assets }.mapTo(hashSetOf()) { it.hash }
            dir.listFiles()?.filter { it.name.matches(hashPattern) && it.name !in keep }?.forEach { it.delete() }
        }
    }
}
