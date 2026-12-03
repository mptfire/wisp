package com.wisp.app.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.wisp.app.nostr.Keys
import com.wisp.app.nostr.Nip19
import com.wisp.app.nostr.Nip06
import com.wisp.app.nostr.Nip46
import com.wisp.app.nostr.Nip46Connector
import com.wisp.app.nostr.Nip49
import com.wisp.app.nostr.hexToByteArray
import com.wisp.app.nostr.toHex
import com.wisp.app.repo.AccountInfo
import com.wisp.app.repo.FiatPreferences
import com.wisp.app.repo.KeyRepository
import com.wisp.app.repo.SigningMode
import com.wisp.app.repo.SparkRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class AuthViewModel(app: Application) : AndroidViewModel(app) {
    val keyRepo = KeyRepository(app)

    private val _nsecInput = MutableStateFlow("")
    val nsecInput: StateFlow<String> = _nsecInput

    /** Set when the pasted key is an ncryptsec backup awaiting its passphrase. */
    private val _pendingNcryptsec = MutableStateFlow<String?>(null)
    val pendingNcryptsec: StateFlow<String?> = _pendingNcryptsec

    /** Set when the pasted/scanned input is a `bunker://` URI awaiting async handshake. */
    private val _pendingBunkerUri = MutableStateFlow<String?>(null)
    val pendingBunkerUri: StateFlow<String?> = _pendingBunkerUri

    private val _bunkerStatus = MutableStateFlow<String?>(null)
    val bunkerStatus: StateFlow<String?> = _bunkerStatus

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val _npub = MutableStateFlow<String?>(keyRepo.getNpub())
    val npub: StateFlow<String?> = _npub

    private val _signingMode = MutableStateFlow(if (keyRepo.isLoggedIn()) keyRepo.getSigningMode() else null)
    val signingModeFlow: StateFlow<SigningMode?> = _signingMode

    val accountsFlow: StateFlow<List<AccountInfo>> = keyRepo.accountsFlow

    var isAddingAccount: Boolean = false
    var previousAccountPubkey: String? = null

    val isLoggedIn: Boolean get() = keyRepo.isLoggedIn()

    fun getCurrentNsec(): String? {
        val keypair = keyRepo.getKeypair() ?: return null
        return Nip19.nsecEncode(keypair.privkey)
    }

    fun updateNsecInput(value: String) {
        _nsecInput.value = value
        _error.value = null
    }

    fun setError(message: String?) {
        _error.value = message
    }

    fun signUp(): Boolean {
        return try {
            val existingCount = keyRepo.getAccountList().size
            val keypair = Keys.generate()
            val pubkeyHex = keypair.pubkey.toHex()
            val npub = Nip19.npubEncode(keypair.pubkey)
            try {
                keyRepo.saveKeypair(keypair)
                keyRepo.setKeyBackupConfirmed(false, pubkeyHex)
                keyRepo.reloadPrefs(pubkeyHex)
            } finally {
                keypair.wipe()
            }
            _npub.value = npub
            _signingMode.value = SigningMode.LOCAL
            _error.value = null
            // Brand-new first accounts default to Fiat Mode (USD). Adding a secondary
            // account or returning-user logins do not overwrite existing preferences.
            if (!isAddingAccount && existingCount == 0) {
                val fiatPrefs = FiatPreferences.get(getApplication())
                fiatPrefs.setFiatMode(true)
                fiatPrefs.setCurrency("USD")
            }
            true
        } catch (e: Exception) {
            _error.value = "Failed to generate keys: ${e.message}"
            false
        }
    }

    fun logIn(): Boolean {
        val input = _nsecInput.value.trim()
        if (input.isBlank()) {
            _error.value = "Please enter your key"
            return false
        }
        // QR codes are often uppercase and may carry a nostr: prefix.
        val stripped = if (input.length >= 6 && input.substring(0, 6).equals("nostr:", ignoreCase = true)) {
            input.substring(6).trim()
        } else input
        val lowered = stripped.lowercase()
        return when {
            lowered.startsWith("bunker://") -> stageBunkerUri(stripped)
            lowered.startsWith("nsec1") -> loginWithNsec(lowered)
            lowered.startsWith("npub1") -> loginWithNpub(lowered)
            lowered.startsWith("nprofile1") -> loginWithNprofile(lowered)
            lowered.startsWith("ncryptsec1") -> loginWithNcryptsec(lowered)
            SparkRepository.normalizeMnemonic(stripped).split(Regex("\\s+")).size >= 12 -> loginWithMnemonic(stripped)
            lowered.length == 64 && lowered.all { it in '0'..'9' || it in 'a'..'f' } -> loginWithPubkeyHex(lowered)
            else -> {
                _error.value = "Invalid key format — enter an nsec, npub, bunker://, recovery phrase, or ncryptsec backup"
                false
            }
        }
    }

    private fun loginWithNsec(nsec: String): Boolean {
        return try {
            val privkey = Nip19.nsecDecode(nsec)
            val keypair = Keys.fromPrivkey(privkey)
            try {
                keyRepo.saveKeypair(keypair)
                keyRepo.setKeyBackupConfirmed(true)
            } finally {
                keypair.wipe()
            }
            keyRepo.reloadPrefs(keypair.pubkey.toHex())
            _npub.value = Nip19.npubEncode(keypair.pubkey)
            _signingMode.value = SigningMode.LOCAL
            _nsecInput.value = ""
            _error.value = null
            true
        } catch (e: Exception) {
            _error.value = "Invalid nsec key: ${e.message}"
            false
        }
    }

    /** An ncryptsec login needs its passphrase first - validate, stash, and ask. */
    private fun loginWithNcryptsec(ncryptsec: String): Boolean {
        val problem = try {
            Nip49.validatePayload(Nip49.ncryptsecDecode(ncryptsec))
        } catch (e: Exception) {
            "Not a valid encrypted key backup: ${e.message}"
        }
        if (problem != null) {
            _error.value = problem
            return false
        }
        _pendingNcryptsec.value = ncryptsec
        _error.value = null
        return false
    }

    fun clearPendingNcryptsec() {
        _pendingNcryptsec.value = null
        _error.value = null
    }

    /** Decrypts the pending ncryptsec with the given passphrase and logs in as LOCAL. */
    suspend fun completeNcryptsecLogin(passphrase: String): Boolean {
        val ncryptsec = _pendingNcryptsec.value ?: return false
        return try {
            val privkey = Nip49.decrypt(ncryptsec, passphrase)
            // Keys.fromPrivkey stores the SAME array reference, so the key
            // must stay intact until it is persisted; wipe only afterwards.
            val keypair = Keys.fromPrivkey(privkey)
            try {
                keyRepo.saveKeypair(keypair)
                keyRepo.setKeyBackupConfirmed(true)
            } finally {
                keypair.wipe()
            }
            keyRepo.reloadPrefs(keypair.pubkey.toHex())
            _npub.value = Nip19.npubEncode(keypair.pubkey)
            _signingMode.value = SigningMode.LOCAL
            _nsecInput.value = ""
            _pendingNcryptsec.value = null
            _error.value = null
            true
        } catch (e: Exception) {
            _error.value = "Wrong passphrase or corrupted backup"
            false
        }
    }

    private fun loginWithMnemonic(mnemonic: String): Boolean {
        return try {
            val privkey = Nip06.privkeyOrNull(mnemonic)
            if (privkey == null) {
                _error.value = "Invalid recovery phrase (check spelling and word count)"
                return false
            }
            val keypair = Keys.fromPrivkey(privkey)
            try {
                keyRepo.saveKeypair(keypair)
                keyRepo.setKeyBackupConfirmed(true)
            } finally {
                keypair.wipe()
            }
            keyRepo.reloadPrefs(keypair.pubkey.toHex())
            _npub.value = Nip19.npubEncode(keypair.pubkey)
            _signingMode.value = SigningMode.LOCAL
            _nsecInput.value = ""
            _error.value = null
            true
        } catch (e: Exception) {
            _error.value = "Invalid recovery phrase"
            false
        }
    }

    private fun loginWithNpub(npub: String): Boolean {
        return try {
            val pubkey = Nip19.npubDecode(npub)
            val pubkeyHex = pubkey.toHex()
            keyRepo.savePubkeyReadOnly(pubkeyHex)
            keyRepo.setKeyBackupConfirmed(true)
            keyRepo.reloadPrefs(pubkeyHex)
            _npub.value = Nip19.npubEncode(pubkey)
            _signingMode.value = SigningMode.READ_ONLY
            _nsecInput.value = ""
            _error.value = null
            true
        } catch (e: Exception) {
            _error.value = "Invalid npub: ${e.message}"
            false
        }
    }

    private fun loginWithNprofile(nprofile: String): Boolean {
        return try {
            val profile = Nip19.nprofileDecode(nprofile)
            keyRepo.savePubkeyReadOnly(profile.pubkey)
            keyRepo.setKeyBackupConfirmed(true)
            keyRepo.reloadPrefs(profile.pubkey)
            _npub.value = Nip19.npubEncode(profile.pubkey.hexToByteArray())
            _signingMode.value = SigningMode.READ_ONLY
            _nsecInput.value = ""
            _error.value = null
            true
        } catch (e: Exception) {
            _error.value = "Invalid nprofile: ${e.message}"
            false
        }
    }

    private fun loginWithPubkeyHex(hex: String): Boolean {
        return try {
            keyRepo.savePubkeyReadOnly(hex)
            keyRepo.setKeyBackupConfirmed(true)
            keyRepo.reloadPrefs(hex)
            _npub.value = Nip19.npubEncode(hex.hexToByteArray())
            _signingMode.value = SigningMode.READ_ONLY
            _nsecInput.value = ""
            _error.value = null
            true
        } catch (e: Exception) {
            _error.value = "Invalid pubkey: ${e.message}"
            false
        }
    }

    private fun stageBunkerUri(uri: String): Boolean {
        if (Nip46.parseBunkerUri(uri) == null) {
            _error.value = "Invalid bunker:// URI — include a valid 64-char pubkey and wss:// relay"
            return false
        }
        _pendingBunkerUri.value = uri
        _error.value = null
        return false
    }

    fun clearPendingBunkerUri() {
        _pendingBunkerUri.value = null
        _bunkerStatus.value = null
    }

    suspend fun connectWithBunkerUri(uri: String): Boolean {
        return try {
            _error.value = null
            _bunkerStatus.value = "Connecting to bunker…"
            val session = Nip46Connector.connectWithBunkerUri(uri) { status ->
                _bunkerStatus.value = status
            }
            loginWithBunkerSession(session)
            _nsecInput.value = ""
            _pendingBunkerUri.value = null
            _bunkerStatus.value = null
            true
        } catch (e: Exception) {
            _bunkerStatus.value = null
            _pendingBunkerUri.value = null
            _error.value = e.message ?: "Failed to connect to bunker"
            false
        }
    }

    suspend fun connectWithNostrConnect(
        clientKeypair: Keys.Keypair,
        relays: List<String>,
        secret: String,
        onRelaysReady: () -> Unit = {}
    ): Boolean {
        return try {
            _error.value = null
            _bunkerStatus.value = "Waiting for remote signer…"
            val session = Nip46Connector.awaitNostrConnect(
                clientKeypair = clientKeypair,
                relaysList = relays,
                secret = secret,
                onRelaysReady = onRelaysReady
            ) { status ->
                _bunkerStatus.value = status
            }
            loginWithBunkerSession(session)
            _bunkerStatus.value = null
            true
        } catch (e: Exception) {
            _bunkerStatus.value = null
            _error.value = e.message ?: "Nostr Connect failed"
            false
        }
    }

    fun loginWithBunkerSession(session: Nip46.BunkerSession) {
        keyRepo.setKeyBackupConfirmed(true, session.userPubkeyHex)
        keyRepo.saveBunkerSession(session)
        keyRepo.reloadPrefs(session.userPubkeyHex)
        _npub.value = Nip19.npubEncode(session.userPubkeyHex.hexToByteArray())
        _signingMode.value = SigningMode.BUNKER
        _error.value = null
    }

    fun loginWithSigner(pubkeyHex: String, signerPackage: String?) {
        keyRepo.setKeyBackupConfirmed(true, pubkeyHex)
        keyRepo.savePubkeyOnly(pubkeyHex, signerPackage)
        keyRepo.reloadPrefs(pubkeyHex)
        _npub.value = Nip19.npubEncode(pubkeyHex.hexToByteArray())
        _signingMode.value = SigningMode.REMOTE
        _error.value = null
    }

    fun switchAccount(pubkeyHex: String) {
        keyRepo.switchToAccount(pubkeyHex)
        keyRepo.reloadPrefs(pubkeyHex)
        _npub.value = Nip19.npubEncode(pubkeyHex.hexToByteArray())
        _signingMode.value = keyRepo.getSigningMode()
    }

    /** Reorder the account list in the switcher — offset -1 moves it up, +1 moves it down. */
    fun moveAccount(pubkeyHex: String, offset: Int) {
        keyRepo.moveAccount(pubkeyHex, offset)
    }

    /**
     * Cancels an in-progress onboarding flow (Back / Up / Cancel / post-process-death abort)
     * strictly for the pending account [pendingPubkey], leaving any previously signed-in
     * accounts, signer sessions, and Spark wallet prefs untouched.
     *
     * Returns the pubkeyHex of the restored previous/remaining account, or null if none remain.
     */
    fun cancelPendingOnboarding(pendingPubkey: String? = null): String? {
        val aborted = pendingPubkey ?: keyRepo.getPubkeyHex()
        if (aborted != null) {
            keyRepo.removeAccount(aborted)
            keyRepo.clearOnboardingStateForAccount(aborted)
        }
        val preferred = previousAccountPubkey
        isAddingAccount = false
        previousAccountPubkey = null

        val remaining = keyRepo.getAccountList()
        val fallback = preferred
            ?.takeIf { p -> remaining.any { it.pubkeyHex == p } }
            ?: remaining.firstOrNull()?.pubkeyHex

        if (fallback != null) {
            switchAccount(fallback)
            return fallback
        }

        keyRepo.reloadPrefs(null)
        _npub.value = null
        _signingMode.value = null
        return null
    }

    /**
     * Logs out the current account. Returns true if other accounts remain
     * (caller should switch to the next one), false if no accounts left
     * (caller should navigate to AUTH).
     */
    fun logOut(): Boolean {
        val currentPubkey = keyRepo.getPubkeyHex()
        if (currentPubkey != null) {
            keyRepo.removeAccount(currentPubkey)
        } else {
            keyRepo.clearKeypair()
        }
        _npub.value = null
        _signingMode.value = null

        // If other accounts remain, switch to the first one
        val remaining = keyRepo.getAccountList()
        if (remaining.isNotEmpty()) {
            switchAccount(remaining.first().pubkeyHex)
            return true
        }
        return false
    }
}
