package com.wisp.app.nostr

import android.app.Application
import android.content.ContentResolver
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import com.wisp.app.repo.BlossomRepository
import com.wisp.app.repo.BlossomUriResolver
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class P2SecurityHardeningTest {

    @Test
    fun remoteSignerRefusesContentResolverWhenProviderOwnedByAnotherPackage() = runTest {
        val kp = Keys.generate()
        val pubHex = kp.pubkey.toHex()
        val pm = Mockito.mock(PackageManager::class.java)
        val cr = Mockito.mock(ContentResolver::class.java)

        val rogueInfo = ProviderInfo().apply {
            packageName = "com.evil.spoof"
            authority = "com.greenart7c3.nostrsigner.NIP44_DECRYPT"
        }
        Mockito.`when`(pm.resolveContentProvider("com.greenart7c3.nostrsigner.NIP44_DECRYPT", 0))
            .thenReturn(rogueInfo)

        val signer = RemoteSigner(
            pubkeyHex = pubHex,
            contentResolver = cr,
            signerPackage = "com.greenart7c3.nostrsigner",
            packageManager = pm
        )
        assertNull(signer.nip04Decrypt("ciphertext?iv=abc", pubHex))
        Mockito.verify(cr, Mockito.never()).query(
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any()
        )
    }

    @Test
    fun nip78DecryptNwcBackupEnforcesAuthorPubkeyAndSignature() = runTest {
        val victim = Keys.generate()
        val attacker = Keys.generate()
        val victimSigner = LocalSigner(victim.privkey, victim.pubkey)
        val attackerSigner = LocalSigner(attacker.privkey, attacker.pubkey)
        val victimPubHex = victim.pubkey.toHex()

        // Valid self-signed backup passes
        val legitimate = Nip78.createNwcBackupEvent(
            victimSigner,
            "nostr+walletconnect://${victimPubHex}?relay=wss://relay.example.com&secret=1234"
        )
        val decrypted = Nip78.decryptNwcBackup(victimSigner, legitimate)
        assertTrue(decrypted!!.startsWith("nostr+walletconnect://"))

        // Attacker encrypts an evil NWC URI to the victim using attacker keypair -> MUST fail author check
        val attackerCipher = attackerSigner.nip44Encrypt(
            "nostr+walletconnect://${attacker.pubkey.toHex()}?relay=wss://evil.example&secret=evil",
            victimPubHex
        )
        val forgedAuthorEvent = NostrEvent.create(
            privkey = attacker.privkey,
            pubkey = attacker.pubkey,
            kind = Nip78.KIND,
            content = attackerCipher,
            tags = listOf(listOf("d", Nip78.NWC_BACKUP_D_TAG))
        )
        assertNull(Nip78.decryptNwcBackup(victimSigner, forgedAuthorEvent))

        // Tampered signature must fail
        assertNull(Nip78.decryptNwcBackup(victimSigner, legitimate.copy(sig = "0".repeat(128))))

        // Wrong d-tag must fail
        val wrongDTag = victimSigner.signEvent(
            kind = Nip78.KIND,
            content = legitimate.content,
            tags = listOf(listOf("d", "other-app-backup"))
        )
        assertNull(Nip78.decryptNwcBackup(victimSigner, wrongDTag))
    }

    @Test
    fun blossomUriResolverCachesVerifiedFileAndRejectsBadDigestOrOversize() = runBlocking {
        val cacheDir = Files.createTempDirectory("blossom-resolver-test").toFile()
        try {
            val payload = "verified-image-bytes".toByteArray()
            val validHash = Blossom.sha256Hex(payload)
            val fetchCount = AtomicInteger(0)

            val fakeClient = OkHttpClient.Builder().build()
            val resolver = BlossomUriResolver(
                httpClient = { fakeClient },
                accountServers = { emptyList() },
                cacheDir = cacheDir,
                requestExecutor = { _, url ->
                    val n = fetchCount.incrementAndGet()
                    val bodyBytes = when {
                        url.contains("badhost.example") -> "wrong-bytes".toByteArray()
                        url.contains("huge.example") -> ByteArray(1024)
                        else -> payload
                    }
                    Response.Builder()
                        .request(Request.Builder().url(url).build())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK-$n")
                        .body(bodyBytes.toResponseBody("application/octet-stream".toMediaType()))
                        .build()
                }
            )

            // Rejects mismatched digest on server 1, succeeds on server 2 with verified file on disk
            val uri = "blossom:$validHash.png?xs=badhost.example&xs=goodhost.example"
            val resolvedFile = resolver.resolve(uri)
            assertNotNull(resolvedFile)
            assertTrue(resolvedFile!!.isFile)
            assertEquals(payload.toList(), resolvedFile.readBytes().toList())
            assertEquals(2, fetchCount.get())

            // Second resolve returns cached File without issuing any HTTP request (zero TOCTOU / refetch)
            val cachedHit = resolver.resolve(uri)
            assertEquals(resolvedFile.absolutePath, cachedHit?.absolutePath)
            assertEquals(2, fetchCount.get())

            // Declared sz caps read size and rejects oversized payload
            val hugePayload = ByteArray(1024) { 7 }
            val hugeHash = Blossom.sha256Hex(hugePayload)
            assertNull(resolver.resolve("blossom:$hugeHash?xs=huge.example&sz=64"))

            // Clearing wipes verified disk files
            resolver.clearCache()
            assertFalse(resolvedFile.exists())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun blossomRepositoryBindsDistinctServerAuthAndBlocksCleartextPut() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as Application
        val keys = Keys.generate()
        val pubHex = keys.pubkey.toHex()
        val seenAuthServers = mutableListOf<Pair<String, String?>>()

        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val auth = chain.request().header("Authorization")?.removePrefix("Nostr ")
                val serverTag = auth?.let {
                    val jsonStr = String(Base64.getDecoder().decode(it))
                    NostrEvent.fromJson(jsonStr).tags.firstOrNull { t -> t.firstOrNull() == "server" }?.getOrNull(1)
                }
                seenAuthServers.add(url to serverTag)
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(403)
                    .message("Forbidden")
                    .body(ByteArray(0).toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()

        Mockito.mockConstruction(androidx.security.crypto.MasterKey.Builder::class.java) { builder, _ ->
            Mockito.`when`(builder.setKeyScheme(Mockito.any())).thenReturn(builder)
            Mockito.`when`(builder.build()).thenReturn(Mockito.mock(androidx.security.crypto.MasterKey::class.java))
        }.use {
            Mockito.mockStatic(androidx.security.crypto.EncryptedSharedPreferences::class.java).use { enc ->
                enc.`when`<android.content.SharedPreferences> {
                    androidx.security.crypto.EncryptedSharedPreferences.create(
                        Mockito.any<android.content.Context>(),
                        Mockito.anyString(),
                        Mockito.any<androidx.security.crypto.MasterKey>(),
                        Mockito.any<androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme>(),
                        Mockito.any<androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme>()
                    )
                }.thenReturn(app.getSharedPreferences("stub_enc_p2_blossom", android.content.Context.MODE_PRIVATE))

                val repo = BlossomRepository(app, pubHex) { fakeClient }
                app.getSharedPreferences("wisp_prefs_$pubHex", android.content.Context.MODE_PRIVATE)
                    .edit()
                    .putString("blossom_servers", """["https://s1.example","https://s2.example"]""")
                    .commit()
                repo.refreshFromPrefs()

                runCatching { repo.uploadMedia("abc".toByteArray(), "image/jpeg", "jpg", LocalSigner(keys.privkey, keys.pubkey)) }
                assertEquals(
                    listOf(
                        "https://s1.example/media" to "https://s1.example",
                        "https://s2.example/media" to "https://s2.example"
                    ),
                    seenAuthServers
                )

                // Cleartext http:// server in prefs is rejected without hitting network
                seenAuthServers.clear()
                app.getSharedPreferences("wisp_prefs_$pubHex", android.content.Context.MODE_PRIVATE)
                    .edit()
                    .putString("blossom_servers", """["http://cleartext.example"]""")
                    .commit()
                repo.refreshFromPrefs()
                val ex = runCatching {
                    repo.uploadMedia("abc".toByteArray(), "image/jpeg", "jpg", LocalSigner(keys.privkey, keys.pubkey))
                }.exceptionOrNull()
                assertTrue(ex is IllegalArgumentException)
                assertTrue(seenAuthServers.isEmpty())
            }
        }
    }
}
