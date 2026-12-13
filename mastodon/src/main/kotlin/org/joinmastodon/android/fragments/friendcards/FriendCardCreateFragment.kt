package org.joinmastodon.android.fragments.friendcards

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import me.grishka.appkit.Nav
import org.joinmastodon.android.R
import org.joinmastodon.android.api.MastodonAPIController
import org.joinmastodon.android.api.requests.friendcards.FriendCardInput
import org.joinmastodon.android.api.requests.friendcards.FriendCardRequest
import org.joinmastodon.android.api.requests.friendcards.FriendCardResponses
import org.joinmastodon.android.friendcards.*
import org.joinmastodon.android.fragments.settings.BabyVerificationFragment
import org.joinmastodon.android.model.FriendCard
import org.joinmastodon.android.ui.compose.friendcards.*

class FriendCardCreateFragment : FriendCardBaseFragment() {
    companion object {
        private const val DIAPERS = 6281
        private const val COVER = 6282

        @JvmStatic
        fun coverPickerIntent(context: Context): Intent {
            val picker = PickVisualMedia().createIntent(context, PickVisualMediaRequest(PickVisualMedia.ImageOnly))
            return if (picker.action == Intent.ACTION_OPEN_DOCUMENT) galleryPickerIntent() else picker
        }

        private fun galleryPickerIntent() = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            .setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    private lateinit var store: FriendCardDraftStore
    private var draft: FriendCardDraft? = null
    private var loadError: String? = null
    private var storageError: String? = null
    private var options: FriendCardResponses.Options? = null
    private var eligibilityError: String? = null
    private var currentError: String? = null
    private var checking = false
    private var busy = false
    private var preview = false
    private var completed = false
    private var uploader: FriendCardCoverUpload? = null
    private var coverBusy = false
    private var coverGeneration = 0
    private var pickerDraft: String? = null
    private var pickerRequestDraft: String? = null
    private val main = Handler(Looper.getMainLooper())
    private val back = Runnable { leaveEditor() }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setTitle(if (arguments?.getString("card_id") == null) R.string.friend_cards_create_title else R.string.friend_cards_edit_title)
        store = FriendCardDraftStore(activity)
        preview = state?.getBoolean("preview") ?: false
        pickerRequestDraft = state?.getString("cover_picker_draft")
        pickerDraft = state?.getString("diaper_picker_draft")
        restore()
    }
    private fun restore() {
        try {
            val id = arguments?.getString("card_id")
            draft = store.load(account, id) ?: FriendCardDraft(account, id).also { store.save(it) }
            loadError = null
        } catch (error: Exception) { loadError = error.message ?: getString(R.string.fc_draft_load_failed) }
    }
    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state); state.putBoolean("preview", preview); state.putString("cover_picker_draft", pickerRequestDraft); state.putString("diaper_picker_draft", pickerDraft)
        persist()
    }
    override fun refresh() {
        removeBackCallback(back); addBackCallback(back)
        if (completed || busy) return
        cancelRequests()
        if (draft == null) { restore(); if (draft == null) { changed(); return } }
        busy = false; globalError = null
        if (storageError == null) try { store.load(account, draft!!.cardId)?.takeIf { it.draftId == draft!!.draftId }?.let { draft = it } } catch (error: Exception) { storageError = error.message }
        checking = true; options = null; eligibilityError = null; currentError = null; changed()
        execute(FriendCardRequest.options(), { result ->
            checking = false
            if (result.schemaVersion != 1 || result.verificationState !in listOf("active", "not_started", "pending", "rejected", "revoked") || result.games == null || result.interestPresets == null) eligibilityError = getString(R.string.fc_options_incomplete)
            else { options = result; FriendCardGames.updateOptions(result.games) }
            changed()
        }, { checking = false; eligibilityError = message(it); changed() })
        val d = draft!!
        if (d.cardId == null) {
            execute(FriendCardRequest.me(), { result ->
                if (result.card != null && !result.card.isSupported) currentError = getString(R.string.fc_current_unsupported)
                else if (draft?.pending == null && draft?.currentLoaded == false) updateDraft { it.copy(expectedCurrentId = result.card?.id, currentLoaded = true) }
                changed()
            }, { currentError = message(it); changed() })
        } else if (!d.initialized || d.version <= 0) {
            execute(FriendCardRequest.detail(d.cardId), { result ->
                val value = result.card
                if (value?.isSupported == true && value.id == d.cardId && owner(value)) {
                    if (d.initialized) { updateDraft { it.copy(version = value.version) }; globalError = getString(R.string.fc_version_reloaded) }
                    else updateDraft { it.copy(input = FriendCardInput.fromCard(value), version = value.version, initialized = true, currentLoaded = true, coverUrl = value.coverUrl, diapers = value.diapers.orEmpty(), dirty = false) }
                }
                else loadError = getString(R.string.fc_own_card_unreadable)
                changed()
            }, { loadError = message(it); changed() })
        }
    }
    private fun updateDraft(transform: (FriendCardDraft) -> FriendCardDraft) {
        val current = draft ?: return
        val next = transform(current)
        draft = next
        try { store.save(next); storageError = null } catch (error: Exception) { storageError = error.message ?: getString(R.string.fc_draft_not_saved) }
        changed()
    }
    private fun persist(): Boolean {
        if (completed) return true
        val d = draft ?: return false
        return try { store.save(d); storageError = null; changed(); true } catch (error: Exception) { storageError = error.message ?: getString(R.string.fc_draft_save_failed); changed(); false }
    }
    private fun edit(change: (FriendCardInput) -> Unit) {
        val d = draft ?: return
        if (d.pending != null || busy) return
        val next = FriendCardRules.copy(d.input); change(next)
        updateDraft { it.copy(input = next, dirty = true) }
    }
    private fun stage(value: Int) { if (preview) preview = false; updateDraft { it.copy(stage = value.coerceIn(0, 2)) } }
    private fun addInterest(raw: String): String? {
        val d = draft ?: return getString(R.string.fc_draft_unavailable)
        val result = FriendCardRules.addTag(d.input.interests, raw, 12, 16)
        if (result.error == null) edit { it.interests = result.values }
        return result.error
    }
    private fun toggleInterest(value: String) { if (draft?.input?.interests?.contains(value) == true) edit { it.interests = it.interests - value } else addInterest(value)?.let { toast(it) } }
    private fun addGame(raw: String): String? {
        val d = draft ?: return getString(R.string.fc_draft_unavailable)
        val result = FriendCardRules.addGame(d.input.games, raw, options?.games.orEmpty())
        if (result.error == null) edit { it.games = result.values }
        return result.error
    }
    private fun toggleGame(value: String) {
        val games = options?.games.orEmpty()
        val selected = draft?.input?.games.orEmpty()
        val normalized = FriendCardRules.gameKey(value, games)
        if (selected.any { FriendCardRules.gameKey(it, games) == normalized }) edit { input -> input.games = input.games.filterNot { FriendCardRules.gameKey(it, games) == normalized } }
        else addGame(value)?.let { toast(it) }
    }
    private fun selectDiapers() {
        val d = draft ?: return
        if (d.pending != null || !persist()) return
        pickerDraft = d.draftId
        Nav.goForResult(activity, FriendCardDiaperSelectFragment::class.java, args().apply {
            putString("draft_id", d.draftId); putIntegerArrayList("selected_ids", ArrayList(d.input.diaperIds)); putString("diaper_json", FriendCardRules.gson.toJson(d.diapers))
        }, DIAPERS, this)
    }
    override fun onFragmentResult(requestCode: Int, success: Boolean, result: Bundle?) {
        super.onFragmentResult(requestCode, success, result)
        if (requestCode != DIAPERS) return
        val expected = pickerDraft; pickerDraft = null
        if (!success || result == null || !accountValid()) return
        val d = draft ?: return
        if (d.pending != null || result.getString("account") != account || result.getString("draft_id") != d.draftId || expected != d.draftId) return
        val ids = result.getIntegerArrayList("diaper_ids") ?: return
        if (ids.size > 8 || ids.any { it <= 0 } || ids.distinct().size != ids.size) { toast(getString(R.string.fc_product_result_invalid)); return }
        val products = try { FriendCardRules.gson.fromJson(result.getString("diaper_json"), Array<FriendCard.Diaper>::class.java)?.toList().orEmpty() } catch (_: Exception) { emptyList() }
        val known = (d.diapers + products).associateBy { it.id }
        val input = FriendCardRules.copy(d.input).apply { diaperIds = ids.toList() }
        updateDraft { it.copy(input = input, diapers = ids.map { id -> known[id] ?: FriendCard.Diaper().apply { this.id = id; available = true } }, dirty = true) }
    }
    private fun pickCover() {
        val d = draft ?: return
        val host = activity ?: return
        if (busy || coverBusy || pickerRequestDraft != null || d.pending != null || !accountValid() || !persist()) return
        val picker = coverPickerIntent(host)
        pickerRequestDraft = d.draftId
        try {
            try {
                startActivityForResult(picker, COVER)
            } catch (error: ActivityNotFoundException) {
                if (picker.action == Intent.ACTION_PICK) throw error
                startActivityForResult(galleryPickerIntent(), COVER)
            }
        } catch (_: ActivityNotFoundException) {
            pickerRequestDraft = null
            toast(getString(R.string.fc_picker_unavailable))
        } catch (_: SecurityException) {
            pickerRequestDraft = null
            toast(getString(R.string.fc_picker_unavailable))
        }
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != COVER) return
        val ticket = pickerRequestDraft; pickerRequestDraft = null
        val d = draft ?: return
        val uri = data?.data ?: return
        if (resultCode != Activity.RESULT_OK || ticket != d.draftId || d.pending != null || !accountValid() || isHidden) return
        val token = ++coverGeneration
        val upload = FriendCardCoverUpload(activity.applicationContext, account)
        uploader = upload; coverBusy = true; changed()
        MastodonAPIController.runInBackground {
            val outcome = runCatching { upload.upload(uri) }
            main.post {
                if (coverGeneration != token || !accountValid() || completed) return@post
                coverBusy = false; uploader = null
                outcome.onSuccess { (id, url) ->
                    val latest = draft
                    if (latest?.draftId == d.draftId && latest.pending == null) {
                        val input = FriendCardRules.copy(latest.input).apply { coverUploadId = id }
                        updateDraft { it.copy(input = input, coverUrl = url, dirty = true) }
                    }
                }.onFailure { globalError = it.message ?: getString(R.string.fc_cover_failed) }
                changed()
            }
        }
    }
    private fun publish() {
        val d = draft ?: return
        if (busy || coverBusy || !accountValid() || !shown) return
        if (d.pending == null) {
            if (!d.initialized || (d.cardId != null && d.version <= 0)) { globalError = getString(R.string.fc_reload_original_version); changed(); return }
            if (d.coverUrl != null && d.input.coverUploadId.isNullOrBlank()) { globalError = getString(R.string.fc_cover_id_unavailable); changed(); return }
            if (d.cardId == null && (options?.canCreate != true || options?.verificationState != "active" || !d.currentLoaded || currentError != null)) { globalError = getString(R.string.fc_reload_create_context); changed(); return }
            FriendCardRules.validate(d.input)?.let { globalError = it; changed(); return }
            if (d.input.socialAccounts != null && options?.capabilities?.socialAccounts != true) { globalError = getString(R.string.fc_social_service_unsupported); changed(); return }
        }
        if (!persist()) return
        val ready = try { store.prepare(d) } catch (error: Exception) { storageError = error.message; changed(); return }
        draft = ready
        val operation = ready.pending ?: return
        if (operation.rejected) { globalError = getString(R.string.fc_operation_rejected_edit); changed(); return }
        busy = true; globalError = null; changed()
        val request = if (operation.cardId == null) FriendCardRequest.create(operation.operationId, operation.expectedCurrentId, operation.input()) else FriendCardRequest.edit(operation.cardId, operation.expectedVersion, operation.input())
        execute(request, { result ->
            busy = false
            val value = result.card
            if (value?.isSupported != true || (operation.cardId != null && operation.cardId != value.id)) { globalError = getString(R.string.fc_publication_unconfirmed); changed(); return@execute }
            try { store.complete(operation); completed = true; removeBackCallback(back) }
            catch (error: Exception) { storageError = error.message; changed(); return@execute }
            toast(if (value.state == "active") if (operation.cardId == null) getString(R.string.fc_created_published) else getString(R.string.fc_updated_original) else getString(R.string.fc_saved_state, friendCardHubStateName(value.state, activity), value.reason ?: getString(R.string.fc_check_mine_state)))
            val host = activity; val bundle = args(value.id); Nav.finish(this); if (host != null) Nav.go(host, FriendCardDetailFragment::class.java, bundle)
        }, { error ->
            busy = false
            if (definitive(error)) {
                try { store.reject(operation)?.let { draft = it } } catch (failure: Exception) { storageError = failure.message }
                globalError = getString(R.string.fc_error_rejected, message(error))
            } else globalError = getString(R.string.fc_error_uncertain, message(error))
            changed()
        })
    }
    private fun unlock() {
        val d = draft ?: return
        try { draft = store.unlockRejected(d); preview = false; storageError = null; refresh() } catch (error: Exception) { storageError = error.message; changed() }
    }
    private fun openVerification() { if (persist()) go(BabyVerificationFragment::class.java) }
    private fun showPreview() {
        draft?.let { FriendCardRules.validate(it.input)?.let { error -> globalError = error; changed(); return } }
        if (persist()) { preview = true; changed() }
    }
    private fun leaveEditor() {
        if (completed) { removeBackCallback(back); finish(); return }
        if (preview && draft?.pending == null) { preview = false; changed(); return }
        val d = draft
        confirm(getString(R.string.fc_leave_editor), if (d?.pending != null) getString(R.string.fc_leave_pending_help) else getString(R.string.fc_leave_draft_help), getString(R.string.fc_save_leave)) { if (persist()) { removeBackCallback(back); finish() } }
    }
    override fun onToolbarNavigationClick() { leaveEditor() }
    override fun onHiddenChanged(hidden: Boolean) { super.onHiddenChanged(hidden); if (hidden) pickerRequestDraft = null }
    override fun onHidden() {
        persist(); removeBackCallback(back); busy = false; coverGeneration++; uploader?.cancel(); uploader = null; coverBusy = false; super.onHidden()
    }
    override fun onDestroyView() { removeBackCallback(back); coverGeneration++; uploader?.cancel(); uploader = null; coverBusy = false; super.onDestroyView() }
    private data class ScreenState(
        val draft: FriendCardDraft?,
        val loadError: String?,
        val options: FriendCardResponses.Options?,
        val checking: Boolean,
        val eligibilityError: String?,
        val error: String?,
        val preview: Boolean,
        val busy: Boolean,
        val coverBusy: Boolean,
    )
    @Composable override fun Screen(revision: Int) {
        val state = remember(revision) {
            ScreenState(draft, loadError, options, checking, eligibilityError,
                listOfNotNull(storageError, currentError, globalError).joinToString("\n").takeIf { it.isNotBlank() },
                preview, busy, coverBusy)
        }
        val d = state.draft
        if (d == null || state.loadError != null) {
            FriendCardNotice(state.loadError ?: getString(R.string.fc_draft_unavailable), getString(R.string.fc_retry_load), { loadError = null; restore(); refresh() }); return
        }
        FriendCardEditorScreen(
            draft = d, options = state.options, checking = state.checking, eligibilityError = state.eligibilityError,
            error = state.error,
            preview = state.preview, busy = state.busy, coverBusy = state.coverBusy,
            onRetry = { if (storageError != null) persist(); refresh() }, onVerification = { openVerification() },
            onStage = { stage(it) }, onEdit = { edit(it) }, onPreview = { showPreview() }, onBackToEdit = { preview = false; changed() },
            onPublish = { publish() }, onUnlock = { unlock() }, onSave = { if (persist()) toast(getString(R.string.fc_draft_saved)) }, onCover = { pickCover() },
            onRemoveCover = { edit { it.coverUploadId = null }; updateDraft { it.copy(coverUrl = null, dirty = true) } },
            onInterest = { addInterest(it) }, onToggleInterest = { toggleInterest(it) }, onGame = { addGame(it) }, onToggleGame = { toggleGame(it) },
            onDiapers = { selectDiapers() }, onDiaperOpen = { diaper(it) }, onDiaperRemove = { id -> edit { it.diaperIds = it.diaperIds - id }; updateDraft { it.copy(diapers = it.diapers.filterNot { item -> item.id == id }) } },
        )
    }
}
