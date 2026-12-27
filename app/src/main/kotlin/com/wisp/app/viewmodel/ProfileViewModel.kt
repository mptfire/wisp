package com.wisp.app.viewmodel

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wisp.app.nostr.ClientMessage
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.LocalSigner
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.BlossomRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.nostr.toHex
import com.wisp.app.repo.KeyRepository
import com.wisp.app.ui.util.GifToMp4Converter
import com.wisp.app.ui.util.MediaCompressor
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

class ProfileViewModel(app: Application) : AndroidViewModel(app) {
    private val keyRepo = KeyRepository(app)
    private val blossomRepo = BlossomRepository(app, keyRepo.getPubkeyHex())

    private val _name = MutableStateFlow("")
    val name: StateFlow<String> = _name

    private val _about = MutableStateFlow("")
    val about: StateFlow<String> = _about

    private val _picture = MutableStateFlow("")
    val picture: StateFlow<String> = _picture

    private val _nip05 = MutableStateFlow("")
    val nip05: StateFlow<String> = _nip05

    private val _banner = MutableStateFlow("")
    val banner: StateFlow<String> = _banner

    private val _lud16 = MutableStateFlow("")
    val lud16: StateFlow<String> = _lud16

    private val _publishing = MutableStateFlow(false)
    val publishing: StateFlow<Boolean> = _publishing

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    fun updateName(value: String) { _name.value = value }
    fun updateAbout(value: String) { _about.value = value }
    fun updatePicture(value: String) { _picture.value = value }
    fun updateNip05(value: String) { _nip05.value = value }
    fun updateBanner(value: String) { _banner.value = value }
    fun updateLud16(value: String) { _lud16.value = value }

    private val _uploading = MutableStateFlow<String?>(null)
    val uploading: StateFlow<String?> = _uploading

    private var refreshJob: Job? = null

    fun uploadImage(contentResolver: ContentResolver, uri: Uri, target: ImageTarget, signer: NostrSigner? = null) {
        viewModelScope.launch {
            try {
                _uploading.value = when (target) {
                    ImageTarget.PICTURE -> "Uploading avatar..."
                    ImageTarget.BANNER -> "Uploading banner..."
                }
                // F-186: validate URI, enforce bounded read cap, and reject non-image uploads.
                val app = getApplication<Application>()
                com.wisp.app.ui.util.MediaUploadHelper.validateReadableUri(app, uri)
                val raw = com.wisp.app.ui.util.MediaUploadHelper.openUriBytes(app, uri)
                val reportedMime = contentResolver.getType(uri) ?: "application/octet-stream"
                val srcMime = if (reportedMime == "application/octet-stream") {
                    MediaCompressor.sniffImageMime(raw.copyOf(minOf(16, raw.size))) ?: reportedMime
                } else {
                    reportedMime
                }
                if (!srcMime.startsWith("image/", ignoreCase = true)) {
                    throw IllegalArgumentException("Only image files can be used for profile pictures and banners")
                }
                val (bytes, mime, ext) = when {
                    srcMime.equals("image/gif", ignoreCase = true) -> GifToMp4Converter.convert(raw, app)
                    else -> MediaCompressor.compressForProfile(raw, srcMime).asTriple()
                }
                val url = blossomRepo.uploadMedia(bytes, mime, ext, signer)
                when (target) {
                    ImageTarget.PICTURE -> _picture.value = url
                    ImageTarget.BANNER -> _banner.value = url
                }
                _uploading.value = null
            } catch (e: Exception) {
                _error.value = "Upload failed: ${e.message}"
                _uploading.value = null
            }
        }
    }

    enum class ImageTarget { PICTURE, BANNER }

    fun loadCurrentProfile(eventRepo: EventRepository, relayPool: RelayPool? = null) {
        val pubkeyHex = keyRepo.getPubkeyHex() ?: return

        // Load from cache immediately
        val profile = eventRepo.getProfileData(pubkeyHex)
        if (profile != null) {
            _name.value = profile.displayName?.ifBlank { null } ?: profile.name ?: ""
            _about.value = profile.about ?: ""
            _picture.value = profile.picture ?: ""
            _nip05.value = profile.nip05 ?: ""
            _banner.value = profile.banner ?: ""
            _lud16.value = profile.lud16 ?: ""
        }

        // Request fresh profile from relays
        if (relayPool == null) return
        val subId = "editprofile"
        relayPool.closeOnAllRelays(subId)
        val filter = Filter(kinds = listOf(0), authors = listOf(pubkeyHex), limit = 1)
        relayPool.sendToAll(ClientMessage.req(subId, filter))

        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            relayPool.relayEvents.collect { (event, _, subscriptionId) ->
                if (subscriptionId != subId) return@collect
                if (event.kind == 0 && event.pubkey == pubkeyHex) {
                    eventRepo.addEvent(event)
                    val updated = eventRepo.getProfileData(pubkeyHex) ?: return@collect
                    _name.value = updated.displayName?.ifBlank { null } ?: updated.name ?: ""
                    _about.value = updated.about ?: ""
                    _picture.value = updated.picture ?: ""
                    _nip05.value = updated.nip05 ?: ""
                    _banner.value = updated.banner ?: ""
                    _lud16.value = updated.lud16 ?: ""
                }
            }
        }
    }

    fun publishProfile(relayPool: RelayPool, signer: NostrSigner? = null): Boolean {
        val s = signer ?: keyRepo.getKeypair()?.let { LocalSigner(it.privkey, it.pubkey) }
        if (s == null) {
            _error.value = "Not logged in"
            return false
        }

        return try {
            _publishing.value = true
            val content = buildJsonObject {
                if (_name.value.isNotBlank()) {
                    put("display_name", JsonPrimitive(_name.value))
                    put("name", JsonPrimitive(_name.value))
                }
                if (_about.value.isNotBlank()) put("about", JsonPrimitive(_about.value))
                if (_picture.value.isNotBlank()) put("picture", JsonPrimitive(_picture.value))
                if (_nip05.value.isNotBlank()) put("nip05", JsonPrimitive(_nip05.value))
                if (_banner.value.isNotBlank()) put("banner", JsonPrimitive(_banner.value))
                if (_lud16.value.isNotBlank()) put("lud16", JsonPrimitive(_lud16.value))
            }.toString()

            viewModelScope.launch {
                try {
                    val event = s.signEvent(kind = 0, content = content)
                    val msg = ClientMessage.event(event)
                    relayPool.sendToWriteRelays(msg)
                    _error.value = null
                    _publishing.value = false
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _error.value = com.wisp.app.nostr.formatSigningError("Profile update", e)
                    _publishing.value = false
                }
            }
            true
        } catch (e: Exception) {
            _error.value = "Failed to publish: ${e.message}"
            _publishing.value = false
            false
        }
    }
}
