package org.example.deskplayer

import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket
import kotlin.test.*

class LanSyncTest {
    @Test fun compactPairingCode() {
        val cert = "abc".toByteArray()
        val code = LanSync.pairingCode(cert)
        assertEquals("ungWv48B", code)
        assertTrue(LanSync.validPin(code))
        assertTrue(LanSync.matchesPin(cert, code))
        assertFalse(LanSync.matchesPin(cert, code.lowercase()))
        assertTrue(LanSync.matchesPin(cert, "BA7816BF8F01"))
        assertFalse(LanSync.validPin(code.dropLast(1)))
    }

    @Test fun mirrorOverTls() {
        val root = Files.createTempDirectory("desk-sync").toFile()
        val phone = File(root, "mirror")
        val files = mutableMapOf<String,File>()
        fun asset(content: String): AssetRef {
            val bytes = content.toByteArray()
            val hash = bytes.sha256()
            files[hash] = File(root, hash).apply { writeBytes(bytes) }
            return AssetRef(hash, bytes.size.toLong())
        }
        val a = Entry("1".repeat(64), "曲一", asset("audio1"), asset("beatmap"), asset("cover"))
        val b = Entry("2".repeat(64), "曲二", asset("audio2"), null, a.cover)
        fun transfer(entries: List<Entry>, approve: Boolean = true, wrongPin: Boolean = false, interrupt: Boolean = false): Changes {
            val (server, pin) = syncListener(0)
            server.soTimeout = 5000
            val sender = FutureTask {
                server.use {
                    (it.accept() as SSLSocket).use { socket ->
                        socket.soTimeout = 5000
                        socket.startHandshake()
                        if (interrupt) {
                            val out = java.io.DataOutputStream(socket.outputStream)
                            LanSync.writeIndex(out, entries)
                            val input = java.io.DataInputStream(socket.inputStream)
                            assertEquals(1, input.readInt())
                            input.readUTF()
                            out.writeByte(0)
                            out.flush()
                        } else LanSync.send(socket, entries, files) {}
                    }
                }
            }
            Thread(sender).apply { isDaemon = true; start() }
            val changes = LanSync.client(if (wrongPin) "000000000000" else pin).use {
                it.soTimeout = 5000
                it.connect(InetSocketAddress("127.0.0.1", server.localPort))
                it.startHandshake()
                LanSync.receive(it, phone, { approve }) {}
            }
            sender.get(5, TimeUnit.SECONDS)
            return changes
        }
        try {
            assertEquals(2, transfer(listOf(a,b)).added)
            assertEquals(0L, transfer(listOf(a,b)).bytes)
            assertFails { transfer(emptyList(), wrongPin = true) }
            assertFails { transfer(emptyList(), approve = false) }
            val broken = asset("fresh")
            assertFailsWith<java.io.EOFException> { transfer(listOf(b.copy(audio = broken)), interrupt = true) }
            assertEquals(listOf(a,b), LanSync.index(phone))
            files.getValue(broken.hash).writeText("wrong")
            assertFails { transfer(listOf(b.copy(audio = broken))) }
            assertEquals(listOf(a,b), LanSync.index(phone))
            assertTrue(File(phone,a.audio.hash).exists())
            val c = b.copy(title = "改名")
            assertEquals(Changes(0,1,1,0), transfer(listOf(c)))
            assertFalse(File(phone,a.audio.hash).exists())
            assertTrue(File(phone,b.cover!!.hash).exists())
            assertEquals(listOf(c), LanSync.index(phone))
            assertEquals(1, transfer(emptyList()).removed)
            assertTrue(LanSync.index(phone).isEmpty())
        } finally { root.deleteRecursively() }
    }
}
