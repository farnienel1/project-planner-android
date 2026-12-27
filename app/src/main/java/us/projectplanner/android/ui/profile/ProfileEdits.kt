package us.projectplanner.android.ui.profile

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.LinkedRowCopyResult
import us.projectplanner.android.data.MyProfile
import us.projectplanner.android.data.OwnAccountWriter
import us.projectplanner.android.data.offline.OutboxEntry

/*
 * My Profile's editors as plain state (wave 3 slice 1, A18), so the glue is tested on the JVM. Text-field state only,
 * after iOS `SettingsProfileDetailView` (`mobileDraft`, `savedMobile`) and `SensitiveFieldDraft`: which fields a save
 * writes and what a value may hold are the rulebook's (`userProfileWriteFields`, `sensitiveProfileChangeFields`).
 */

/** iOS `SensitiveFieldDraft` over a saved value: what was typed over it, and Remove. */
data class SensitiveDraft(val typed: String = "", val removed: Boolean = false) {
    /** iOS `valueToSave`: what was typed (trimmed), else blank after Remove (blank clears), else the saved value. */
    fun valueToSave(saved: String): String {
        val replacement = typed.trim()
        if (replacement.isNotEmpty()) return replacement
        return if (removed) "" else saved
    }

    fun isDirty(saved: String): Boolean = valueToSave(saved) != saved

    /** What a save changes: [valueToSave], or null when it is not touched and stays as it is stored (`sensitiveProfileChangeFields`). */
    fun change(saved: String): String? = valueToSave(saved).takeIf { it != saved }
}

/**
 * Values this visit queued offline (they are not in Firestore's copy yet, so the live document still shows the old
 * ones): the editors start from these for as long as they wait there ([followQueue]). Masks are the rulebook's (`maskSensitiveValue`).
 */
data class QueuedValues(
    val mobile: String? = null,
    val vat: String? = null,
    val vatMasked: String? = null,
    val utr: String? = null,
    val utrMasked: String? = null,
)

/** What the last save said, worded by the page. */
sealed interface ProfileNote {
    /** "Mobile number saved." / "Billing details saved." */
    data object Saved : ProfileNote

    /** The rulebook's "Pending sync": Firestore holds it. */
    data class PendingSync(val label: String) : ProfileNote

    /** Queued on the phone while offline. */
    data object SavedOffline : ProfileNote

    /** "UTR and VAT number can be up to N characters each." with the rulebook's `SENSITIVE_VALUE_MAX`. */
    data class TooLong(val max: Int) : ProfileNote

    data object RulesUnavailable : ProfileNote

    /** Typed when Android closed the app and not kept with the page, as it is private ([FilledProfile]). */
    data class NotKept(val vat: Boolean, val utr: Boolean) : ProfileNote

    /** Not saved; [message] is in the rulebook's words. */
    data class Failed(val message: String) : ProfileNote

    /**
     * The mobile number was saved, but the copy onto the person's own Operatives row was not (iOS
     * `LinkedRowCopyResult.errorMessage`): "Saved. Updating your Operatives record failed: …". [reason] is why in plain
     * words; null when the rulebook did not answer ("the rules could not be read on this phone").
     */
    data class RowCopyFailed(val reason: String?) : ProfileNote

    /**
     * The rulebook refused the values with a reason code (`missing_user`, …) that has no wording here: the page says
     * only "Could not save …". [code] is kept for tests, never shown.
     */
    data class Refused(val code: String) : ProfileNote
}

/** Why the [mobile] number (else the billing details) was not saved, in the words of the page's line (`NoteLine`); null: it was, or it is still to be typed. */
internal fun ProfileNote.lateReason(mobile: Boolean): LateReason? = when (this) {
    is ProfileNote.Failed -> LateReason.Own(if (mobile) R.string.profile_mobile_not_saved else R.string.profile_billing_not_saved, detail = message)
    is ProfileNote.Refused -> LateReason.Own(if (mobile) R.string.profile_mobile_not_saved_plain else R.string.profile_billing_not_saved_plain)
    is ProfileNote.TooLong -> LateReason.Own(R.string.profile_billing_too_long, detail = max.toString())
    ProfileNote.RulesUnavailable -> LateReason.NoRules()
    ProfileNote.Saved, is ProfileNote.PendingSync, ProfileNote.SavedOffline, is ProfileNote.NotKept, is ProfileNote.RowCopyFailed -> null
}

/**
 * What My Profile keeps for when Android closes the app behind the photo's camera (known issue #810). Never the VAT and UTR
 * numbers, which would be written to the phone: only that one was typed, so the page can say it has to be typed again.
 */
@Serializable
data class FilledProfile(
    val mobile: String? = null, val vatTyped: Boolean = false, val utrTyped: Boolean = false, val vatRemoved: Boolean = false, val utrRemoved: Boolean = false,
)

/** My Profile's editors: the drafts, what was queued, and the notes. */
data class ProfileEdit(
    /** The mobile number as typed; null while it follows the stored one. */
    val mobile: String? = null,
    /** The number the box had when [mobile] was first typed ([withMobile]). */
    val mobileOpened: String? = null,
    val vat: SensitiveDraft = SensitiveDraft(),
    val utr: SensitiveDraft = SensitiveDraft(),
    val queued: QueuedValues = QueuedValues(),
    val saving: Boolean = false,
    val mobileNote: ProfileNote? = null,
    val billingNote: ProfileNote? = null,
    /** What is still to be entered again after Android closed the app. Not [billingNote]: a Save says its own result there, and this stays. */
    val notKept: ProfileNote.NotKept? = null,
    /** `SENSITIVE_VALUE_MAX`: typing stops there (iOS `SensitiveFieldEditor`); null while unknown (Save still asks). */
    val maxLength: Int? = null,
) {
    fun savedMobile(p: MyProfile): String = queued.mobile ?: p.mobileSaved

    fun mobileShown(p: MyProfile): String = mobile ?: savedMobile(p)

    /**
     * With [text] in the mobile box ([p]: the profile it is typed over). Back at the number the box had, it is no change and follows
     * the stored one again: a number saved elsewhere meanwhile stays.
     */
    fun withMobile(text: String, p: MyProfile?): ProfileEdit {
        val had = mobileOpened?.takeIf { mobile != null } ?: p?.let(::savedMobile)
        val typed = text.takeIf { it != had }
        return copy(mobile = typed, mobileOpened = had.takeIf { typed != null }, mobileNote = null)
    }

    /** iOS `mobileDirty`: the trimmed draft differs from the saved number, and from the one the box had before. */
    fun mobileDirty(p: MyProfile): Boolean = mobile != null && mobile.trim() != savedMobile(p) && mobile.trim() != mobileOpened?.trim()

    fun vatSaved(p: MyProfile): String = queued.vat ?: p.vatSaved

    fun utrSaved(p: MyProfile): String = queued.utr ?: p.utrSaved

    fun vatMasked(p: MyProfile): String = queued.vatMasked ?: p.vat

    fun utrMasked(p: MyProfile): String = queued.utrMasked ?: p.utr

    /**
     * Only when the rulebook lets the person see their billing details (`canViewSensitiveProfile`), and only once they
     * have been read ([MyProfile.billingLoaded]; web `taxIdsChanged`): a save sends both numbers, never one it could not read.
     */
    fun billingDirty(p: MyProfile): Boolean = p.billingVisible && p.billingLoaded && (vat.isDirty(vatSaved(p)) || utr.isDirty(utrSaved(p)))

    fun dirty(p: MyProfile): Boolean = mobileDirty(p) || billingDirty(p)

    /**
     * iOS `ProfileLeaveGuard.onLeave` (Continue on "Unsaved changes"): the drafts and the notes go; what was queued
     * offline (a real pending write), a save in flight and [maxLength] stay.
     */
    fun discarded(): ProfileEdit = copy(mobile = null, mobileOpened = null, vat = SensitiveDraft(), utr = SensitiveDraft(), mobileNote = null, billingNote = null, notKept = null)

    /** With the queued values that still wait: the number ([mobile]), the VAT and UTR numbers ([billing]). "Saved offline" goes with the others. */
    fun waiting(mobile: Boolean, billing: Boolean): ProfileEdit = copy(
        queued = QueuedValues(
            mobile = queued.mobile.takeIf { mobile },
            vat = queued.vat.takeIf { billing }, vatMasked = queued.vatMasked.takeIf { billing },
            utr = queued.utr.takeIf { billing }, utrMasked = queued.utrMasked.takeIf { billing },
        ),
        mobileNote = mobileNote.takeIf { mobile || it != ProfileNote.SavedOffline },
        billingNote = billingNote.takeIf { billing || it != ProfileNote.SavedOffline },
    )

    /** With [vat] entered again or removed: what was said of the last Save goes, and [notKept] names only the UTR number, if that is still missing. */
    fun withVat(vat: SensitiveDraft): ProfileEdit = copy(vat = vat, billingNote = null, notKept = notKept?.copy(vat = false)?.takeIf { it.utr })

    /** [withVat] for the UTR number. */
    fun withUtr(utr: SensitiveDraft): ProfileEdit = copy(utr = utr, billingNote = null, notKept = notKept?.copy(utr = false)?.takeIf { it.vat })

    /** [FilledProfile] of what is typed and not saved; null: nothing is. */
    fun filled(): FilledProfile? {
        return FilledProfile(
            mobile, vatTyped = vat.typed.isNotBlank() || notKept?.vat == true, utrTyped = utr.typed.isNotBlank() || notKept?.utr == true,
            vatRemoved = vat.removed, utrRemoved = utr.removed,
        ).takeIf { it != FilledProfile() }
    }

    /** With [before] back; what was typed since stays. */
    fun back(before: FilledProfile): ProfileEdit {
        val withMobile = copy(mobile = mobile ?: before.mobile)
        if (vat != SensitiveDraft() || utr != SensitiveDraft() || billingNote != null || notKept != null) return withMobile
        return withMobile.copy(
            vat = SensitiveDraft(removed = before.vatRemoved), utr = SensitiveDraft(removed = before.utrRemoved),
            notKept = ProfileNote.NotKept(before.vatTyped, before.utrTyped).takeIf { it.vat || it.utr },
        )
    }

    /** Typing in a billing field, cut at [maxLength] as iOS cuts it; typing something undoes a Remove. */
    fun typed(current: SensitiveDraft, text: String): SensitiveDraft {
        val cut = maxLength?.let { if (text.length > it) text.take(it) else text } ?: text
        return SensitiveDraft(typed = cut, removed = if (cut.isNotEmpty()) false else current.removed)
    }
}

/**
 * Queued values are shown only while the phone's queue ([waiting]) holds their change, as My notifications' are: one that left it was
 * sent (the stored document has it), refused, or discarded in "Changes to sync", and the page then shows what is stored. The number
 * waits as a change of the account's own document (`users/{uid}`), the VAT and UTR numbers as one of another.
 */
internal suspend fun MutableStateFlow<ProfileEdit>.followQueue(waiting: StateFlow<List<OutboxEntry>>, uid: String) {
    combine(waiting, this) { _, _ -> }.collect {
        val ofTheAccount = waiting.value.filter { it.actionId == OwnAccountWriter.PROFILE_ACTION }.map { it.entityId == "users/$uid" }
        update { it.waiting(mobile = true in ofTheAccount, billing = false in ofTheAccount) }
    }
}

/**
 * The line a linked Operatives row copy leaves under the mobile number (iOS `LinkedRowCopyResult.errorMessage`, shown
 * instead of "Mobile number saved."): only a failed or unanswered copy says anything; every other outcome (written,
 * nothing to write, no row of theirs, row gone, not an operative, Pending sync) keeps the save's own line.
 */
fun LinkedRowCopyResult.rowCopyNote(): ProfileNote? = when (this) {
    LinkedRowCopyResult.RulesUnavailable -> ProfileNote.RowCopyFailed(null)
    is LinkedRowCopyResult.Failed -> ProfileNote.RowCopyFailed(message)
    else -> null
}
