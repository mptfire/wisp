package com.wisp.app.repo

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.wisp.app.nostr.Blossom
import com.wisp.app.nostr.Keys
import com.wisp.app.nostr.LocalSigner
import com.wisp.app.nostr.toHex
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class BlossomRepositoryHardeningTest {

    @Before
    fun clearMediaEndpointCache() {
        BlossomRepository.clearMediaEndpointCacheForTest()
    }

    private fun withMockedEncryptedPrefs(app: Application, block: () -> Unit) {
        Mockito.mockConstruction(MasterKey.Builder::class.java) { builder, _ ->
            Mockito.`when`(builder.setKeyScheme(Mockito.any())).thenReturn(builder)
            Mockito.`when`(builder.build()).thenReturn(Mockito.mock(MasterKey::class.java))
        }.use {
            Mockito.mockStatic(EncryptedSharedPreferences::class.java).use { enc ->
                enc.`when`<SharedPreferences> {
                    EncryptedSharedPreferences.create(
                        Mockito.any<Context>(),
                        Mockito.anyString(),
                        Mockito.any<MasterKey>(),
                        Mockito.any<EncryptedSharedPreferences.PrefKeyEncryptionScheme>(),
                        Mockito.any<EncryptedSharedPreferences.PrefValueEncryptionScheme>()
                    )
                }.thenAnswer { inv ->
                    app.getSharedPreferences("stub_enc_blossom_${inv.getArgument<String>(1)}", Context.MODE_PRIVATE)
                }
                block()
            }
        }
    }

    @Test
    fun uploadMediaFailsClosedWithXReasonAndZeroPublicFallbackRequests() {
        val app = RuntimeEnvironment.getApplication() as Application
        withMockedEncryptedPrefs(app) {
            runBlocking {
                val keys = Keys.generate()
                val pubHex = keys.pubkey.toHex()
                val signer = LocalSigner(keys.privkey, keys.pubkey)

                val contactedUrls = mutableListOf<String>()
                val fakeClient = OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        val url = chain.request().url.toString()
                        contactedUrls.add(url)
                        if (url.endsWith("/media")) {
                            Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(404)
                                .message("Not Found")
                                .body(ByteArray(0).toResponseBody("text/plain".toMediaType()))
                                .build()
                        } else {
                            Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(413)
                                .message("Payload Too Large")
                                .header("X-Reason", "File exceeds 10 MB limit")
                                .body(ByteArray(0).toResponseBody("text/plain".toMediaType()))
                                .build()
                        }
                    }
                    .build()

                val repo = BlossomRepository(app, pubHex) { fakeClient }
                repo.saveBlossomServers(listOf("https://custom.blossom.example"))

                var failure: Throwable? = null
                try {
                    repo.uploadMedia("hello world".toByteArray(), "text/plain", "txt", signer)
                } catch (t: Throwable) {
                    failure = t
                } finally {
                    keys.wipe()
                }

                assertTrue("Expected failure exception", failure != null)
                assertTrue("Expected HTTP 413 in error: ${failure?.message}", failure!!.message!!.contains("413"))
                assertTrue(
                    "Expected X-Reason in error: ${failure.message}",
                    failure.message!!.contains("File exceeds 10 MB limit")
                )
                // Strictly zero fallback calls to DEFAULT_SERVER or FALLBACK_SERVER
                assertEquals(
                    listOf(
                        "https://custom.blossom.example/media",
                        "https://custom.blossom.example/upload"
                    ),
                    contactedUrls
                )
                assertFalse(contactedUrls.any { Blossom.DEFAULT_SERVER.removePrefix("https://") in it })
                assertFalse(contactedUrls.any { Blossom.FALLBACK_SERVER.removePrefix("https://") in it })
            }
        }
    }

    @Test
    fun uploadEncryptedMediaFailsClosedWithoutPublicFallback() {
        val app = RuntimeEnvironment.getApplication() as Application
        withMockedEncryptedPrefs(app) {
            runBlocking {
                val keys = Keys.generate()
                val pubHex = keys.pubkey.toHex()
                val signer = LocalSigner(keys.privkey, keys.pubkey)

                val contactedUrls = mutableListOf<String>()
                val fakeClient = OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        contactedUrls.add(chain.request().url.toString())
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(401)
                            .message("Unauthorized")
                            .header("X-Reason", "Invalid BUD-02 signature")
                            .body(ByteArray(0).toResponseBody("text/plain".toMediaType()))
                            .build()
                    }
                    .build()

                val repo = BlossomRepository(app, pubHex) { fakeClient }
                repo.saveBlossomServers(listOf("https://dm.blossom.example"))

                var failure: Throwable? = null
                try {
                    repo.uploadEncryptedMedia("secret".toByteArray(), "image/jpeg", signer)
                } catch (t: Throwable) {
                    failure = t
                } finally {
                    keys.wipe()
                }

                assertTrue(failure != null)
                assertTrue(failure!!.message!!.contains("401"))
                assertTrue(failure.message!!.contains("Invalid BUD-02 signature"))
                assertEquals(listOf("https://dm.blossom.example/upload"), contactedUrls)
            }
        }
    }

    @Test
    fun uploadMediaFileStreamsSha256AndVerifiesDescriptorMatch() {
        val app = RuntimeEnvironment.getApplication() as Application
        withMockedEncryptedPrefs(app) {
            runBlocking {
                val keys = Keys.generate()
                val pubHex = keys.pubkey.toHex()
                val signer = LocalSigner(keys.privkey, keys.pubkey)

                val tmp = File.createTempFile("blossom_stream_", ".mp4", app.cacheDir)
                val payload = ByteArray(128 * 1024) { (it % 251).toByte() }
                tmp.writeBytes(payload)
                val expectedSha = Blossom.sha256Hex(payload)

                val fakeClient = OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        val url = chain.request().url.toString()
                        if (url.endsWith("/media")) {
                            Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(501)
                                .message("Not Implemented")
                                .body(ByteArray(0).toResponseBody("text/plain".toMediaType()))
                                .build()
                        } else {
                            val json = """{"url":"https://custom.blossom.example/$expectedSha.mp4","sha256":"$expectedSha"}"""
                            Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(json.toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                    }
                    .build()

                try {
                    val repo = BlossomRepository(app, pubHex) { fakeClient }
                    repo.saveBlossomServers(listOf("https://custom.blossom.example"))
                    val resultUrl = repo.uploadMediaFile(tmp, "video/mp4", "mp4", signer)
                    assertEquals("https://custom.blossom.example/$expectedSha.mp4", resultUrl)
                } finally {
                    keys.wipe()
                    tmp.delete()
                }
            }
        }
    }

    @Test
    fun uploadTimeoutsScaleUpUnderTor() {
        assertEquals(Triple(60L, 120L, 120L), BlossomRepository.uploadTimeoutsSeconds(torEnabled = true))
        assertEquals(Triple(30L, 60L, 60L), BlossomRepository.uploadTimeoutsSeconds(torEnabled = false))
    }

    @Test
    fun uploadMediaCachesUnsupportedMediaEndpointAndSkipsRedundantMediaSign() {
        val app = RuntimeEnvironment.getApplication() as Application
        withMockedEncryptedPrefs(app) {
            runBlocking {
                val keys = Keys.generate()
                val pubHex = keys.pubkey.toHex()
                val baseSigner = LocalSigner(keys.privkey, keys.pubkey)
                var signCallCount = 0
                val countingSigner = object : com.wisp.app.nostr.NostrSigner {
                    override val pubkeyHex: String = baseSigner.pubkeyHex
                    override suspend fun signEvent(kind: Int, content: String, tags: List<List<String>>, createdAt: Long): com.wisp.app.nostr.NostrEvent {
                        signCallCount++
                        return baseSigner.signEvent(kind, content, tags, createdAt)
                    }
                    override suspend fun nip44Encrypt(plaintext: String, peerPubkeyHex: String) =
                        baseSigner.nip44Encrypt(plaintext, peerPubkeyHex)
                    override suspend fun nip44Decrypt(ciphertext: String, peerPubkeyHex: String) =
                        baseSigner.nip44Decrypt(ciphertext, peerPubkeyHex)
                }

                val payload1 = "image-one".toByteArray()
                val sha1 = Blossom.sha256Hex(payload1)
                val payload2 = "image-two".toByteArray()
                val sha2 = Blossom.sha256Hex(payload2)
                val contactedUrls = mutableListOf<String>()

                val fakeClient = OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        val url = chain.request().url.toString()
                        contactedUrls.add(url)
                        if (url.endsWith("/media")) {
                            Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(404)
                                .message("Not Found")
                                .body(ByteArray(0).toResponseBody("text/plain".toMediaType()))
                                .build()
                        } else {
                            val sha = if (contactedUrls.count { it.endsWith("/upload") } == 1) sha1 else sha2
                            val json = """{"url":"https://upload-only.blossom.example/$sha.jpg","sha256":"$sha"}"""
                            Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(json.toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                    }
                    .build()

                try {
                    val repo = BlossomRepository(app, pubHex) { fakeClient }
                    repo.saveBlossomServers(listOf("https://upload-only.blossom.example"))

                    val url1 = repo.uploadMedia(payload1, "image/jpeg", "jpg", countingSigner)
                    assertEquals("https://upload-only.blossom.example/$sha1.jpg", url1)
                    assertEquals(2, signCallCount)

                    val url2 = repo.uploadMedia(payload2, "image/jpeg", "jpg", countingSigner)
                    assertEquals("https://upload-only.blossom.example/$sha2.jpg", url2)
                    assertEquals(3, signCallCount) // only 1 sign call (t=upload) on second upload
                    assertEquals(
                        listOf(
                            "https://upload-only.blossom.example/media",
                            "https://upload-only.blossom.example/upload",
                            "https://upload-only.blossom.example/upload"
                        ),
                        contactedUrls
                    )
                } finally {
                    keys.wipe()
                }
            }
        }
    }

    @Test
    fun uploadMediaFallsBackOnMedia401SendsHostnameServerTagAndCachesEndpoint() {
        val app = RuntimeEnvironment.getApplication() as Application
        withMockedEncryptedPrefs(app) {
            runBlocking {
                val keys = Keys.generate()
                val pubHex = keys.pubkey.toHex()
                val baseSigner = LocalSigner(keys.privkey, keys.pubkey)
                var signCallCount = 0
                val countingSigner = object : com.wisp.app.nostr.NostrSigner {
                    override val pubkeyHex: String = baseSigner.pubkeyHex
                    override suspend fun signEvent(kind: Int, content: String, tags: List<List<String>>, createdAt: Long): com.wisp.app.nostr.NostrEvent {
                        signCallCount++
                        return baseSigner.signEvent(kind, content, tags, createdAt)
                    }
                    override suspend fun nip44Encrypt(plaintext: String, peerPubkeyHex: String) =
                        baseSigner.nip44Encrypt(plaintext, peerPubkeyHex)
                    override suspend fun nip44Decrypt(ciphertext: String, peerPubkeyHex: String) =
                        baseSigner.nip44Decrypt(ciphertext, peerPubkeyHex)
                }

                val payload1 = "primal-one".toByteArray()
                val sha1 = Blossom.sha256Hex(payload1)
                val payload2 = "primal-two".toByteArray()
                val sha2 = Blossom.sha256Hex(payload2)
                val contactedUrls = mutableListOf<String>()
                val serverTags = mutableListOf<String?>()

                val fakeClient = OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        val req = chain.request()
                        val url = req.url.toString()
                        contactedUrls.add(url)
                        val auth = req.header("Authorization").orEmpty().removePrefix("Nostr ").trim()
                        val decodedJson = String(Base64.getDecoder().decode(auth))
                        val tags = Json.parseToJsonElement(decodedJson).jsonObject["tags"]!!.jsonArray
                        val serverTag = tags.firstOrNull {
                            it.jsonArray.firstOrNull()?.jsonPrimitive?.content == "server"
                        }?.jsonArray?.getOrNull(1)?.jsonPrimitive?.content
                        serverTags.add(serverTag)

                        if (url.endsWith("/media")) {
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(401)
                                .message("Unauthorized")
                                .body("invalid action in auth event".toResponseBody("text/plain".toMediaType()))
                                .build()
                        } else {
                            val sha = if (contactedUrls.count { it.endsWith("/upload") } == 1) sha1 else sha2
                            val json = """{"url":"https://blossom.primal.net/$sha.png","sha256":"$sha"}"""
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(json.toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                    }
                    .build()

                try {
                    val repo = BlossomRepository(app, pubHex) { fakeClient }
                    repo.saveBlossomServers(listOf("https://blossom.primal.net"))

                    val url1 = repo.uploadMedia(payload1, "image/png", "png", countingSigner)
                    assertEquals("https://blossom.primal.net/$sha1.png", url1)
                    assertEquals(2, signCallCount)

                    val url2 = repo.uploadMedia(payload2, "image/png", "png", countingSigner)
                    assertEquals("https://blossom.primal.net/$sha2.png", url2)
                    assertEquals(3, signCallCount)
                    assertEquals(
                        listOf(
                            "https://blossom.primal.net/media",
                            "https://blossom.primal.net/upload",
                            "https://blossom.primal.net/upload"
                        ),
                        contactedUrls
                    )
                    assertEquals(listOf("blossom.primal.net", "blossom.primal.net", "blossom.primal.net"), serverTags)
                } finally {
                    keys.wipe()
                }
            }
        }
    }
}
