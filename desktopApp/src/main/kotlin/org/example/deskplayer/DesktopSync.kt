package org.example.deskplayer

import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.io.File
import java.math.BigInteger
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.*
import java.util.Date
import javax.net.ssl.*
import javax.swing.SwingUtilities
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

internal object PlayerPlatform {
    fun audioFile(path: String) = File(path)
    fun preparePlayback() = true
    fun onMain(block: () -> Unit) = SwingUtilities.invokeLater(block)
}

internal fun syncListener(port: Int = SYNC_PORT): Pair<SSLServerSocket, String> {
    val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    val name = X500Name("CN=DeskPlayer")
    val now = System.currentTimeMillis()
    val cert = JcaX509CertificateConverter().getCertificate(
        JcaX509v3CertificateBuilder(name, BigInteger.valueOf(now), Date(now - 60000),
            Date(now + 86400000), name, pair.public).build(
            JcaContentSignerBuilder("SHA256withECDSA").build(pair.private)))
    val keys = KeyStore.getInstance("PKCS12").apply {
        load(null, null)
        setKeyEntry("sync", pair.private, charArrayOf(), arrayOf(cert))
    }
    val manager = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
    manager.init(keys, charArrayOf())
    val tls = SSLContext.getInstance("TLS")
    tls.init(manager.keyManagers, null, null)
    val server = tls.serverSocketFactory.createServerSocket(port, 1) as SSLServerSocket
    server.soTimeout = 300000
    return server to cert.encoded.sha256().take(12)
}

private fun SyncSession.serve(files: List<MusicFile>) {
    val addresses = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp }
        .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>()
        .filter { it.isSiteLocalAddress }.joinToString(" 或 ") { it.hostAddress }
    check(addresses.isNotEmpty()) { "未找到局域网 IPv4 地址" }
    val (listener, pin) = syncListener()
    attach(listener)
    listener.use {
        status = "手机连接地址  $addresses\n配对码  $pin\n等待手机连接 · 5 分钟内有效"
        (listener.accept() as SSLSocket).use { peer ->
            attach(peer)
            listener.close()
            require(peer.inetAddress.isSiteLocalAddress)
            peer.soTimeout = 150000
            peer.startHandshake()
            val code = java.io.DataInputStream(peer.inputStream).readInt()
            require(code in 100000..999999)
            status = "手机 ${peer.inetAddress.hostAddress} · 核对码 $code"
            check(confirm("请核对手机显示的六位数字。允许这台手机接收全部 ${files.size} 首曲目吗？"))
            val store = mutableMapOf<String, File>()
            val buffer = ByteArray(131072)
            fun ref(file: File): AssetRef {
                val digest = MessageDigest.getInstance("SHA-256")
                file.inputStream().use { stream ->
                    while (true) {
                        check(!cancelled)
                        val size = stream.read(buffer)
                        if (size < 0) break
                        digest.update(buffer, 0, size)
                    }
                }
                val key = digest.digest().hex()
                store[key] = file
                return AssetRef(key, file.length())
            }
            val entries = files.mapIndexed { index, song ->
                status = "核对文件 ${index + 1} / ${files.size}"
                val audio = File(song.path)
                val map = File(audio.parentFile, "beatmap.osu").takeIf { song.osuBeatmap != null && it.isFile }
                val cover = OsuLazerSync.coverFor(audio)
                Entry(audio.absolutePath.toByteArray().sha256(), song.name, ref(audio), map?.let(::ref),
                    cover?.takeIf { it.length() in 1..33_554_432L }?.let(::ref))
            }
            LanSync.send(peer, entries, store) { message -> status = message }
            status = "同步完成 · 共 ${entries.size} 首"
        }
    }
}

@Composable
internal fun DesktopSyncButton(enabled: Boolean) {
    var session by remember { mutableStateOf<SyncSession?>(null) }
    Button(onClick = { session = SyncSession() }, enabled = enabled,
        modifier = Modifier.height(50.dp), colors = ButtonDefaults.buttonColors(Color(0xFF00BCFF))) {
        Text("同步")
    }
    session?.let { current ->
        DisposableEffect(current) { onDispose { current.cancel() } }
        LaunchedEffect(current) {
            try {
                MusicLibrary.reloadMusic()
                val files = MusicLibrary.musicList.toList()
                current.start { serve(files) }
            } catch (e: Exception) {
                current.status = "读取曲库失败 · ${e.message}"
            }
        }
        AlertDialog(onDismissRequest = { session = null },
            title = { Text("同步到手机") },
            text = {
                Column {
                    Text(current.status)
                    current.prompt?.let { Text(it.message, Modifier.padding(top = 12.dp)) }
                }
            },
            confirmButton = { current.prompt?.let { TextButton(onClick = it.accept) { Text("允许") } } },
            dismissButton = { TextButton(onClick = { session = null }) { Text("关闭") } })
    }
}
