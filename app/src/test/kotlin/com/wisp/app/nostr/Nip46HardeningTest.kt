package com.wisp.app.nostr

import android.app.Application
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class Nip46HardeningTest {

    @Test
    fun buildFollowTagsDeduplicatesPreservesHintsAndStripsTrailingBlanks() {
        val pk1 = "a".repeat(64)
        val pk2 = "b".repeat(64)
        val tags = Nip02.buildFollowTags(
            listOf(
                Nip02.FollowEntry(pk1.uppercase(), relayHint = " ", petname = ""),
                Nip02.FollowEntry(pk1, relayHint = "wss://relay.firewisp.de", petname = "alice"),
                Nip02.FollowEntry(pk2, relayHint = null, petname = null)
            )
        )
        assertEquals(
            listOf(
                listOf("p", pk1, "wss://relay.firewisp.de", "alice"),
                listOf("p", pk2)
            ),
            tags
        )
    }

    @Test
    fun oversizedNip46PayloadFailsClosedWithoutNip04Downgrade() {
        val clientKeys = Keys.generate()
        val remoteKeys = Keys.generate()
        val remotePubHex = remoteKeys.pubkey.toHex()
        val huge = "x".repeat(Nip46.MAX_NIP44_PLAINTEXT_BYTES + 1)
        val req = Nip46.RpcRequest(id = "req-huge", method = "sign_event", params = listOf(huge))

        val ex = assertThrows(BunkerSignerException::class.java) {
            Nip46.buildRequestEvent(
                clientPrivkey = clientKeys.privkey,
                remoteSignerPubkeyHex = remotePubHex,
                request = req,
                useNip04 = false
            )
        }
        assertTrue(ex.message!!.contains("65535"))
    }

    @Test
    fun rpcTimeoutsScaleUpUnderTor() {
        assertEquals(90_000L, Nip46Signer.defaultRpcTimeoutMs(torEnabled = true))
        assertEquals(45_000L, Nip46Signer.defaultRpcTimeoutMs(torEnabled = false))
    }

    @Test
    fun pendingMapNeverLeaksWhenSendRpcFailsAtBuildRequestEvent() = runTest {
        val clientKeys = Keys.generate()
        val remoteKeys = Keys.generate()
        val server = ServerSocket(0)
        val executor = Executors.newSingleThreadExecutor()
        val socketTask = executor.submit {
            val client = server.accept()
            val reader = BufferedReader(InputStreamReader(client.getInputStream()))
            var wsKey: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Sec-WebSocket-Key:", ignoreCase = true)) {
                    wsKey = line.substringAfter(":").trim()
                }
            }
            val accept = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-1")
                    .digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.ISO_8859_1))
            )
            val response = ("HTTP/1.1 101 Switching Protocols\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(Charsets.ISO_8859_1)
            client.getOutputStream().write(response)
            client.getOutputStream().flush()
            Thread.sleep(1500)
            client.close()
        }

        val session = Nip46.BunkerSession(
            userPubkeyHex = remoteKeys.pubkey.toHex(),
            remoteSignerPubkeyHex = remoteKeys.pubkey.toHex(),
            clientPrivkeyHex = clientKeys.privkey.toHex(),
            relays = listOf("ws://127.0.0.1:${server.localPort}"),
            useNip04 = false
        )
        val signer = Nip46Signer(session)
        try {
            // 900 follow tags pushes serialized unsigned event + JSON-RPC wrapper past 65,535 bytes
            val manyFollows = (0 until 900).map { i ->
                listOf("p", "%064x".format(i + 1))
            }
            var thrown: Throwable? = null
            try {
                signer.signEvent(kind = 3, content = "", tags = manyFollows)
            } catch (t: Throwable) {
                thrown = t
            }
            assertTrue("Expected BunkerSignerException, got $thrown", thrown is BunkerSignerException)
            assertTrue("Expected bunker relays to set reconnectOnNormalClose", signer.allRelaysReconnectOnNormalCloseForTest())
            assertEquals(0, signer.pendingCountForTest())
            assertEquals(0, signer.inFlightCountForTest())
        } finally {
            signer.disconnect()
            // Safe no-op after dispose
            signer.onAppResume(pausedMs = 5_000L)
            server.close()
            socketTask.cancel(true)
            executor.shutdownNow()
        }
    }

    @Test
    fun onAppResumeIsNoOpBeforeEnsureConnected() {
        val clientKeys = Keys.generate()
        val remoteKeys = Keys.generate()
        val session = Nip46.BunkerSession(
            userPubkeyHex = remoteKeys.pubkey.toHex(),
            remoteSignerPubkeyHex = remoteKeys.pubkey.toHex(),
            clientPrivkeyHex = clientKeys.privkey.toHex(),
            relays = listOf("wss://relay.firewisp.de"),
            useNip04 = false
        )
        val signer = Nip46Signer(session)
        signer.onAppResume(pausedMs = 10_000L)
        signer.disconnect()
    }

    @Test
    fun sendRpcClearsBackoffCooldownAndReconnectsBunkerRelay() = runTest {
        val clientKeys = Keys.generate()
        val remoteKeys = Keys.generate()
        val server = ServerSocket(0)
        val executor = Executors.newSingleThreadExecutor()
        val acceptedSockets = mutableListOf<java.net.Socket>()
        val acceptLoop = executor.submit {
            while (!server.isClosed) {
                try {
                    val client = server.accept()
                    synchronized(acceptedSockets) { acceptedSockets.add(client) }
                    val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                    var wsKey: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Sec-WebSocket-Key:", ignoreCase = true)) {
                            wsKey = line.substringAfter(":").trim()
                        }
                    }
                    val accept = Base64.getEncoder().encodeToString(
                        MessageDigest.getInstance("SHA-1")
                            .digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.ISO_8859_1))
                    )
                    val response = ("HTTP/1.1 101 Switching Protocols\r\n" +
                        "Upgrade: websocket\r\n" +
                        "Connection: Upgrade\r\n" +
                        "Sec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(Charsets.ISO_8859_1)
                    client.getOutputStream().write(response)
                    client.getOutputStream().flush()
                } catch (_: Exception) {
                    break
                }
            }
        }

        val session = Nip46.BunkerSession(
            userPubkeyHex = remoteKeys.pubkey.toHex(),
            remoteSignerPubkeyHex = remoteKeys.pubkey.toHex(),
            clientPrivkeyHex = clientKeys.privkey.toHex(),
            relays = listOf("ws://127.0.0.1:${server.localPort}"),
            useNip04 = false
        )
        val signer = Nip46Signer(session)
        try {
            signer.ensureConnected()
            // Simulate a cooled-down disconnected relay (5-minute backoff)
            signer.setRelayCooldownForTest(System.currentTimeMillis() + 300_000L)
            assertTrue(signer.relayCooldownsForTest().all { it > 0L })

            // onAppResume / sendRpc path resets backoff and attempts immediate reconnect
            val huge = "x".repeat(Nip46.MAX_NIP44_PLAINTEXT_BYTES + 1)
            try {
                signer.signEvent(kind = 1, content = huge)
            } catch (_: BunkerSignerException) {
            }
            assertEquals(listOf(0L), signer.relayCooldownsForTest())

            signer.setRelayCooldownForTest(System.currentTimeMillis() + 300_000L)
            signer.onAppResume(pausedMs = 5_000L)
            val deadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadline && signer.relayCooldownsForTest().any { it != 0L }) {
                Thread.sleep(20)
            }
            assertEquals(listOf(0L), signer.relayCooldownsForTest())
        } finally {
            signer.disconnect()
            server.close()
            synchronized(acceptedSockets) { acceptedSockets.forEach { runCatching { it.close() } } }
            acceptLoop.cancel(true)
            executor.shutdownNow()
        }
    }

    @Test
    fun rejectsForgedSignatureAndRuntimeNip04Downgrade() {
        val clientKeys = Keys.generate()
        val signerKeys = Keys.generate()
        val signerPubHex = signerKeys.pubkey.toHex()
        val clientPubHex = clientKeys.pubkey.toHex()

        val payload = """{"id":"rpc-1","result":"ok"}"""
        val nip44Cipher = Nip46.encryptPayload(payload, signerKeys.privkey, clientPubHex, useNip04 = false)
        val validEv = NostrEvent.create(
            privkey = signerKeys.privkey,
            pubkey = signerKeys.pubkey,
            kind = Nip46.KIND_NOSTR_CONNECT,
            content = nip44Cipher,
            tags = listOf(listOf("p", clientPubHex))
        )
        org.junit.Assert.assertNotNull(
            Nip46.parseResponseEvent(validEv, clientKeys.privkey, signerPubHex, allowNip04 = false)
        )

        // Tampered Schnorr signature on kind-24133 response must be rejected
        val badSigEv = validEv.copy(sig = "0".repeat(128))
        org.junit.Assert.assertNull(
            Nip46.parseResponseEvent(badSigEv, clientKeys.privkey, signerPubHex, allowNip04 = true)
        )

        // Tampered Schnorr signature on kind-24133 nostrconnect handshake must be rejected
        val hsPayload = """{"id":"hs-1","result":"mysecret"}"""
        val hsCipher = Nip46.encryptPayload(hsPayload, signerKeys.privkey, clientPubHex, useNip04 = false)
        val hsEv = NostrEvent.create(
            privkey = signerKeys.privkey,
            pubkey = signerKeys.pubkey,
            kind = Nip46.KIND_NOSTR_CONNECT,
            content = hsCipher,
            tags = listOf(listOf("p", clientPubHex))
        )
        org.junit.Assert.assertNull(
            Nip46.parseNostrConnectHandshake(hsEv.copy(sig = "0".repeat(128)), clientKeys.privkey, "mysecret")
        )

        // Legacy NIP-04 ?iv= response must be rejected when allowNip04 = false
        val nip04Cipher = Nip46.encryptPayload(payload, signerKeys.privkey, clientPubHex, useNip04 = true)
        val nip04Ev = NostrEvent.create(
            privkey = signerKeys.privkey,
            pubkey = signerKeys.pubkey,
            kind = Nip46.KIND_NOSTR_CONNECT,
            content = nip04Cipher,
            tags = listOf(listOf("p", clientPubHex))
        )
        org.junit.Assert.assertNull(
            Nip46.parseResponseEvent(nip04Ev, clientKeys.privkey, signerPubHex, allowNip04 = false)
        )
        org.junit.Assert.assertNotNull(
            Nip46.parseResponseEvent(nip04Ev, clientKeys.privkey, signerPubHex, allowNip04 = true)
        )
    }
}
