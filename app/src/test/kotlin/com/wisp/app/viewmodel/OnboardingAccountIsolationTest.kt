package com.wisp.app.viewmodel

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.wisp.app.nostr.Keys
import com.wisp.app.nostr.Nip46
import com.wisp.app.nostr.toHex
import com.wisp.app.repo.FiatPreferences
import com.wisp.app.repo.SigningMode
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OnboardingAccountIsolationTest {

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
                    val name = inv.getArgument<String>(1)
                    app.getSharedPreferences("stub_enc_$name", Context.MODE_PRIVATE)
                }
                block()
            }
        }
    }

    @Test
    fun cancellingSecondAccountOnboardingPreservesExistingAccountsBunkerAndSparkPrefs() {
        val app = RuntimeEnvironment.getApplication() as Application
        withMockedEncryptedPrefs(app) {
            val auth1 = AuthViewModel(app)

            // Seed Account A (local) and Account B-bunker (bunker) + Spark seed storage for A
            val keysA = Keys.generate()
            val pubA = keysA.pubkey.toHex()
            auth1.keyRepo.saveKeypair(keysA)
            auth1.keyRepo.setKeyBackupConfirmed(true, pubA)
            auth1.keyRepo.reloadPrefs(pubA)
            auth1.keyRepo.markOnboardingComplete()
            keysA.wipe()

            // Simulate Spark wallet seed stored in per-account encrypted prefs
            val sparkPrefsA = EncryptedSharedPreferences.create(
                app,
                "wisp_spark_$pubA",
                MasterKey.Builder(app).build(),
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            sparkPrefsA.edit().putString("spark_mnemonic", "abandon abandon about").apply()

            val clientKeys = Keys.generate()
            val bunkerSession = Nip46.BunkerSession(
                userPubkeyHex = "b".repeat(64),
                remoteSignerPubkeyHex = "c".repeat(64),
                clientPrivkeyHex = clientKeys.privkey.toHex(),
                relays = listOf("wss://relay.firewisp.de"),
                useNip04 = false
            )
            auth1.loginWithBunkerSession(bunkerSession)
            auth1.keyRepo.markOnboardingComplete()
            clientKeys.wipe()

            // Switch active back to Account A and set custom Fiat preference
            auth1.switchAccount(pubA)
            val fiatPrefs = FiatPreferences.get(app)
            fiatPrefs.setFiatMode(false)
            fiatPrefs.setCurrency("EUR")

            // Begin adding a new account C via signUp()
            auth1.previousAccountPubkey = pubA
            auth1.isAddingAccount = true
            assertTrue(auth1.signUp())

            val pubC = auth1.keyRepo.getPubkeyHex()!!
            assertFalse(pubC == pubA)
            assertFalse(auth1.keyRepo.isKeyBackupConfirmed(pubC))
            assertTrue(auth1.keyRepo.isKeyBackupConfirmed(pubA))
            // Existing user's Fiat settings must not be clobbered by adding an account
            assertFalse(fiatPrefs.isFiatMode())
            assertEquals("EUR", fiatPrefs.getCurrency())

            // Cancel / Back on onboarding backup or profile screen
            val restored = auth1.cancelPendingOnboarding()
            assertEquals(pubA, restored)
            assertEquals(pubA, auth1.keyRepo.getPubkeyHex())
            assertEquals(SigningMode.LOCAL, auth1.signingModeFlow.value)

            // Account C is gone; Account A and Bunker Account B remain intact
            val remainingPubkeys = auth1.keyRepo.getAccountList().map { it.pubkeyHex }
            assertEquals(2, remainingPubkeys.size)
            assertTrue(pubA in remainingPubkeys)
            assertTrue(bunkerSession.userPubkeyHex in remainingPubkeys)
            assertFalse(pubC in remainingPubkeys)

            // Bunker session & Spark wallet mnemonic remain intact
            assertEquals("abandon abandon about", sparkPrefsA.getString("spark_mnemonic", null))
            auth1.switchAccount(bunkerSession.userPubkeyHex)
            assertEquals(bunkerSession, auth1.keyRepo.getBunkerSession())
            assertNotNull(auth1.keyRepo.getAccountList().find { it.pubkeyHex == pubA })
        }
    }

    @Test
    fun cancellingAfterProcessDeathMidOnboardingStillRestoresPriorAccount() {
        val app = RuntimeEnvironment.getApplication() as Application
        withMockedEncryptedPrefs(app) {
            val authBeforeKill = AuthViewModel(app)
            val keysA = Keys.generate()
            val pubA = keysA.pubkey.toHex()
            authBeforeKill.keyRepo.saveKeypair(keysA)
            authBeforeKill.keyRepo.setKeyBackupConfirmed(true, pubA)
            authBeforeKill.keyRepo.reloadPrefs(pubA)
            authBeforeKill.keyRepo.markOnboardingComplete()
            keysA.wipe()

            // Start onboarding Account B then confirm backup (stopped on ONBOARDING_PROFILE)
            authBeforeKill.previousAccountPubkey = pubA
            authBeforeKill.isAddingAccount = true
            assertTrue(authBeforeKill.signUp())
            val pubB = authBeforeKill.keyRepo.getPubkeyHex()!!
            authBeforeKill.keyRepo.setKeyBackupConfirmed(true, pubB)

            // Simulate process death: brand new AuthViewModel with previousAccountPubkey = null
            val authAfterRestart = AuthViewModel(app)
            assertNull(authAfterRestart.previousAccountPubkey)
            assertFalse(authAfterRestart.isAddingAccount)
            assertEquals(pubB, authAfterRestart.keyRepo.getPubkeyHex())
            assertTrue(authAfterRestart.keyRepo.isKeyBackupConfirmed(pubB))
            assertFalse(authAfterRestart.keyRepo.isOnboardingComplete())

            // Back / Cancel on relaunched ONBOARDING_PROFILE must restore Account A
            val restored = authAfterRestart.cancelPendingOnboarding()
            assertEquals(pubA, restored)
            assertEquals(pubA, authAfterRestart.keyRepo.getPubkeyHex())
            assertTrue(authAfterRestart.keyRepo.isKeyBackupConfirmed(pubA))
            assertTrue(authAfterRestart.keyRepo.isOnboardingComplete())
            assertEquals(listOf(pubA), authAfterRestart.keyRepo.getAccountList().map { it.pubkeyHex })
        }
    }

    @Test
    fun cancellingSingleAccountOnboardingClearsToLoggedOutState() {
        val app = RuntimeEnvironment.getApplication() as Application
        withMockedEncryptedPrefs(app) {
            val auth = AuthViewModel(app)
            assertTrue(auth.signUp())
            val pub = auth.keyRepo.getPubkeyHex()!!
            assertTrue(auth.isLoggedIn)

            val restored = auth.cancelPendingOnboarding(pub)
            assertNull(restored)
            assertFalse(auth.isLoggedIn)
            assertNull(auth.npub.value)
            assertNull(auth.signingModeFlow.value)
            assertTrue(auth.keyRepo.getAccountList().isEmpty())
        }
    }
}
