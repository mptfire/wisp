package com.wisp.app.relay

import android.app.Application
import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RelayAuthDenialTest {

    @Test
    fun denyAuthPersistsAcrossPoolReloadAndNormalizesUrl() {
        val app = RuntimeEnvironment.getApplication() as Application
        val prefs = app.getSharedPreferences("auth_denial_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val pool = RelayPool(prefs)
        val req = RelayPool.PendingAuthRequest("wss://Restricted.Relay.Example/", "challenge-1")
        pool.setPendingAuthForTest(req)
        pool.denyAuth(req)

        assertNull(pool.pendingAuthRequest.value)
        assertTrue(pool.isAuthDeniedForTest("wss://restricted.relay.example"))

        val stored = prefs.getStringSet(RelayPool.PREF_DENIED_AUTH_RELAYS, emptySet())
        assertTrue("wss://restricted.relay.example" in stored.orEmpty())

        val reloaded = RelayPool(prefs)
        assertTrue(reloaded.isAuthDeniedForTest("wss://restricted.relay.example/"))

        reloaded.rekeyAuthPrefs(app.getSharedPreferences("other_account_prefs", Context.MODE_PRIVATE))
        assertFalse(reloaded.isAuthDeniedForTest("wss://restricted.relay.example"))
    }
}
