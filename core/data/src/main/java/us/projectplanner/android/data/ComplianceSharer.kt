package us.projectplanner.android.data

import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.ComplianceShareLink
import us.projectplanner.android.rulebook.ComplianceShareOutcome
import us.projectplanner.android.rulebook.ComplianceShareRequest
import us.projectplanner.android.rulebook.ComplianceShareRoute
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.complianceShareLinkStatusTexts
import us.projectplanner.android.rulebook.orgComplianceShareOutcome
import us.projectplanner.android.rulebook.orgComplianceShareRequest
import us.projectplanner.android.rulebook.orgComplianceShareSelection
import us.projectplanner.android.rulebook.text

/** One active link of the list. Its address is not here: the server keeps none, and gives it once, when the link is made. */
data class ComplianceShareLinkRow(
    /** The server's own id of the link, for turning it off. */
    val id: String,
    /** How many documents it shares. */
    val documentCount: Int,
    /** `complianceShareLinkStatusText`: why it stopped; null while it works. */
    val stopped: String?,
)

/** What came of asking for something about share links. */
sealed interface ComplianceShareResult<out T> {
    data class Done<out T>(val value: T) : ComplianceShareResult<T>

    /**
     * It did not go through, in the rulebook's or the server's own words. [maybeDone]: there was no clear answer, so the
     * server may have done it all the same.
     */
    data class Said(val message: String, val maybeDone: Boolean = false) : ComplianceShareResult<Nothing>

    /** No rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : ComplianceShareResult<Nothing>
}

/** The website's answer: its HTTP [status] and its text; 0 and null when there was none. */
class ComplianceShareAnswer(val status: Int, val body: String?) {
    companion object {
        val NONE = ComplianceShareAnswer(0, null)
    }
}

/** Asks the website, signed in as [uid] ([WebComplianceShareWebsite]; a fake in the tests). */
fun interface ComplianceShareWebsite {
    suspend fun ask(request: ComplianceShareRequest, uid: String): ComplianceShareAnswer
}

/**
 * Share links of the insurance & accreditations (parity A47; iOS `OrgComplianceShareClient`, RULEBOOK §31): the website's
 * server makes, lists and turns off a link and decides who may, by the security rules. Here is only the way there and back:
 * the documents a link may take are `orgComplianceShareSelection`'s, the request `orgComplianceShareRequest`'s, and what an
 * answer means, none included, `orgComplianceShareOutcome`'s. Online only (`compliance.share`). No Firestore write.
 */
class ComplianceSharer(
    private val engine: RulebookEngine,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val website: ComplianceShareWebsite,
) {
    /** Whether a link may be made or turned off now. */
    suspend fun gate(): ActionGate = gate.gate(ComplianceActions.SHARE, online.value)

    /** A link to the [ticked] ones ("section:id") of [documents] (`parseOrgComplianceDocuments`, [CompliancePage.documents]). */
    suspend fun create(session: Session, documents: JsonObject, ticked: List<String>): ComplianceShareResult<ComplianceShareLink> {
        val selection = engine.orgComplianceShareSelection(documents, ticked) ?: return ComplianceShareResult.RulesUnavailable
        selection.error?.let { return ComplianceShareResult.Said(it) }
        return ask(session, ComplianceShareRoute.CREATE, documents = selection.refs) { it.link }
    }

    /** The links that are on, as the server orders them (the rulebook: "the lists show the active ones"; the state is the server's). */
    suspend fun list(session: Session): ComplianceShareResult<List<ComplianceShareLinkRow>> = ask(session, ComplianceShareRoute.LIST) { outcome ->
        val active = outcome.links.orEmpty().filter { it.text("state") == "active" }
        val stopped = engine.complianceShareLinkStatusTexts(active) ?: return@ask null
        active.mapIndexed { i, link -> ComplianceShareLinkRow(link.text("id").orEmpty(), (link["documents"] as? JsonArray)?.size ?: 0, stopped[i]) }
    }

    /** Turns the link with this [id] off. */
    suspend fun revoke(session: Session, id: String): ComplianceShareResult<Unit> = ask(session, ComplianceShareRoute.REVOKE, id = id) { Unit }

    /** Asks once, never again by itself: a second try could make a second link. */
    private suspend fun <T : Any> ask(
        session: Session,
        route: ComplianceShareRoute,
        documents: List<String> = emptyList(),
        id: String? = null,
        read: suspend (ComplianceShareOutcome) -> T?,
    ): ComplianceShareResult<T> {
        when (val g = gate()) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return ComplianceShareResult.Said(g.message)
            ActionGate.RulesUnavailable -> return ComplianceShareResult.RulesUnavailable
        }
        val request = engine.orgComplianceShareRequest(route, session.organizationId, documents, id) ?: return ComplianceShareResult.RulesUnavailable
        val answer = website.ask(request, session.uid)
        val body = answer.body?.let { text -> runCatching { Json.parseToJsonElement(text) }.getOrNull() }
        val outcome = engine.orgComplianceShareOutcome(route, answer.status, body) ?: return ComplianceShareResult.RulesUnavailable
        if (outcome.kind != "ok") {
            return ComplianceShareResult.Said(outcome.message ?: return ComplianceShareResult.RulesUnavailable, maybeDone = outcome.kind == "tryAgain")
        }
        return ComplianceShareResult.Done(read(outcome) ?: return ComplianceShareResult.RulesUnavailable)
    }
}

/**
 * The website itself, over the app's one client for its signed-in routes ([WebPasswordResetRoute]: the host that does not
 * redirect, no redirect followed, one time limit, sent once). [idToken] is the Firebase ID token of that person, null when
 * somebody else or nobody is signed in: then nothing is asked.
 */
class WebComplianceShareWebsite(
    private val idToken: suspend (uid: String) -> String?,
    private val route: (endpoint: String) -> WebPasswordResetRoute = { WebPasswordResetRoute(endpoint = it) },
) : ComplianceShareWebsite {
    override suspend fun ask(request: ComplianceShareRequest, uid: String): ComplianceShareAnswer {
        val token = try {
            withTimeoutOrNull(WebPasswordResetRoute.TIMEOUT_MS.toLong()) { idToken(uid) }?.ifBlank { null }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return ComplianceShareAnswer.NONE
        val website = route(SITE + request.path)
        val answer = if (request.method == "GET") website.get(token) else website.post(request.body.toString(), token)
        return when (answer) {
            is PasswordResetAnswer.Response -> ComplianceShareAnswer(answer.status, answer.body)
            PasswordResetAnswer.NoConnection, PasswordResetAnswer.Unclear -> ComplianceShareAnswer.NONE
        }
    }

    companion object {
        /** `ORG_COMPLIANCE_SHARE_ROUTES`: never `www`, whose redirect drops the sign-in. */
        const val SITE = "https://projectplanner.us"

        fun of(auth: FirebaseAuth): WebComplianceShareWebsite =
            WebComplianceShareWebsite(idToken = { uid -> auth.currentUser?.takeIf { it.uid == uid }?.getIdToken(false)?.await()?.token })
    }
}
