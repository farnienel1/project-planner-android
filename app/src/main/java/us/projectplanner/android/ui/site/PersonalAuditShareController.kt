package us.projectplanner.android.ui.site

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.ui.pay.claims.AuditCopyMade
import java.io.File

/** What Share PDF shows. */
data class PersonalAuditShareUi(
    /** "Making PDF…" while the PDF is drawn (iOS `busy`). */
    val busy: Boolean = false,
    /** The PDF to hand to the share sheet once. */
    val share: File? = null,
    /** The rulebook had no answer: "Couldn't load the rules — try again" with Try again. */
    val rulesUnavailable: Boolean = false,
    /** The PDF could not be made (iOS "The PDF could not be made."). */
    val failed: Boolean = false,
)

/**
 * Share PDF on a personal site audit's page (iOS `PersonalSiteAuditDetailView.share`, parity A53): the same frozen copy
 * that is attached to a claim, drawn from `personalSiteAuditPdfRows` by [make] (`AuditCopyPdf.makeChecked` into the
 * viewer folder in the app). Nothing is stored.
 */
class PersonalAuditShareController(
    private val scope: CoroutineScope,
    private val make: suspend (audit: JsonObject) -> AuditCopyMade,
) {
    private val _ui = MutableStateFlow(PersonalAuditShareUi())
    val ui: StateFlow<PersonalAuditShareUi> = _ui
    private var last: JsonObject? = null

    fun share(audit: JsonObject) {
        if (_ui.value.busy) return
        last = audit
        _ui.value = PersonalAuditShareUi(busy = true)
        scope.launch {
            val made = try {
                make(audit)
            } finally {
                _ui.update { it.copy(busy = false) }
            }
            _ui.value = when (made) {
                is AuditCopyMade.Made -> PersonalAuditShareUi(share = made.file)
                AuditCopyMade.RulesUnavailable -> PersonalAuditShareUi(rulesUnavailable = true)
                AuditCopyMade.Failed -> PersonalAuditShareUi(failed = true)
            }
        }
    }

    /** Try again after "Couldn't load the rules". */
    fun retry() {
        last?.let(::share)
    }

    /** The share sheet has the file. */
    fun shared() = _ui.update { it.copy(share = null) }
}
