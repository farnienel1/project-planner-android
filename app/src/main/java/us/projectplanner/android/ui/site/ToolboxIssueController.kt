package us.projectplanner.android.ui.site

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsRamsView
import us.projectplanner.android.data.HsTalkPdf
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.RamsSignatureRequest
import us.projectplanner.android.data.ToolboxAddPeopleRequest
import us.projectplanner.android.data.ToolboxIssueOutcome
import us.projectplanner.android.data.ToolboxIssueRequest
import us.projectplanner.android.data.ToolboxJob
import us.projectplanner.android.data.ToolboxPeople
import us.projectplanner.android.data.ToolboxPlatformTalks
import us.projectplanner.android.data.openableStoredFileRefs
import us.projectplanner.android.rulebook.RamsSignatureCopy
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ToolboxIssueCopy
import us.projectplanner.android.rulebook.ToolboxIssueOutcomeCopy
import us.projectplanner.android.rulebook.ToolboxPickerTalk
import us.projectplanner.android.rulebook.ToolboxRecipientChoices
import us.projectplanner.android.rulebook.ToolboxScheduleChoice
import us.projectplanner.android.rulebook.ToolboxScheduleTime
import us.projectplanner.android.rulebook.ToolboxTalkPicker
import us.projectplanner.android.rulebook.dayKeyTextEach
import us.projectplanner.android.rulebook.ramsRecipientChoices
import us.projectplanner.android.rulebook.ramsSignatureCopy
import us.projectplanner.android.rulebook.ramsSignatureRequest
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.toolboxIssueCopy
import us.projectplanner.android.rulebook.toolboxIssueOutcomeCopy
import us.projectplanner.android.rulebook.toolboxRecipientsSelectedText
import us.projectplanner.android.rulebook.toolboxScheduleDefaults
import us.projectplanner.android.rulebook.toolboxScheduleTime
import us.projectplanner.android.rulebook.toolboxTalkById
import us.projectplanner.android.rulebook.toolboxTalkNotNotifiedTexts
import us.projectplanner.android.rulebook.toolboxTalkPicker
import us.projectplanner.android.rulebook.toolboxTalkRecipientChoices
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.files.FilledFor
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled
import java.util.Locale
import java.util.UUID

/**
 * What a press came to, and the rulebook's sentences for it (`TOOLBOX_ISSUE_COPY`, `toolboxTalkNotNotifiedText`): empty when
 * it has none of its own (a refusal carries its message).
 */
data class ToolboxIssueEnd(
    val outcome: ToolboxIssueOutcome,
    val words: List<String>,
    /** A RAMS was being sent, not a talk. */
    val rams: Boolean = false,
)

/** The RAMS to be signed, with the sheet's words and the RAMS requests the page shows (`id`, `ramsDocumentId`, `recipientUserIds`). */
data class RamsToSign(val rams: HsRamsView, val copy: RamsSignatureCopy, val requests: List<JsonObject>)

/** What the open "Issue toolbox talk", "Send to further operatives" or "Send RAMS for signatures" page holds: only what the person typed and picked. */
@Serializable
data class ToolboxIssueForm(
    /** A new talk's or RAMS request's id, made once when the form opens; or the issue more people are sent. */
    val issueId: String,
    /** The talk already sent, when more people are being added to it; null on a new one. Kept with the page apart ([ToolboxIssueController.filled]). */
    @Transient val adding: HsIssueView? = null,
    /** The RAMS to be signed; null for a talk. Kept with the page apart, as [adding]. */
    @Transient val signing: RamsToSign? = null,
    val talk: ToolboxPickerTalk? = null,
    val talkSearch: String = "",
    val talkTrade: String? = null,
    val scheduled: Boolean = false,
    /** The day and time picked; null until one is, when the rulebook's own (`toolboxScheduleDefaults`) shows. */
    val time: ToolboxScheduleChoice? = null,
    val peopleSearch: String = "",
    /** The chip chosen, as the rulebook gave it; null: the first ("All"). */
    val peopleTrade: String? = null,
    val chosen: List<String> = emptyList(),
    /** "Sign as issuer", ticked when the page opens as on web (the iPhone has no such box). Not on "Send to further operatives". */
    val includeIssuer: Boolean = true,
) {
    /** A new talk: the page picks it, its time and "Sign as issuer". The other pages only choose people. */
    val newTalk: Boolean get() = adding == null && signing == null
}

/** A person chosen for the talk, for "Names selected recipients". */
data class ToolboxChosenPerson(val userId: String, val name: String)

/** When the talk goes live, as the page shows it. */
data class ToolboxSchedulePart(val choice: ToolboxScheduleChoice, val dayText: String, val time: ToolboxScheduleTime)

/** The page's rulebook answers for [ToolboxIssueForm]. */
data class ToolboxIssuePage(
    val copy: ToolboxIssueCopy,
    /** Null on "Send to further operatives" and for a RAMS: the talk or RAMS is chosen already. */
    val library: ToolboxTalkPicker?,
    /** A platform library document could not be read, so some of its talks may be missing. */
    val libraryIncomplete: Boolean,
    val people: ToolboxRecipientChoices,
    val chosen: List<ToolboxChosenPerson>,
    /** `toolboxRecipientsSelectedText`: "Select at least one recipient." or "3 selected". */
    val selectedText: String,
    val schedule: ToolboxSchedulePart,
    /** The people were not read: nobody to choose is then not the rulebook's "nobody". */
    val peopleUnread: NotRead? = null,
)

/** What the Library tab holds: what was typed, the chip tapped (null: the first, "All") and the talk whose page is open. */
data class ToolboxBrowse(val search: String = "", val trade: String? = null, val openTalkId: String? = null)

/** The Library tab's list: `toolboxTalkPicker`, the one "Issue toolbox talk" picks from, with what each row says. */
data class ToolboxLibraryPage(val picker: ToolboxTalkPicker, val incomplete: Boolean)

/** One talk's own page (iOS `HSToolboxTalkDetailView`), from `toolboxTalkById` and its row of `toolboxTalkPicker`. */
data class ToolboxTalkPage(
    /** The talk as the issue form holds a picked one. */
    val talk: ToolboxPickerTalk,
    val tradeText: String,
    val purpose: String,
    val keyPoints: List<String>,
    /** The organisation uploaded it (`source` `uploaded`): its file is the talk. */
    val uploaded: Boolean,
    /** An uploaded talk's file, when the rulebook lets it be opened. */
    val fileUrl: String?,
    /** The talk as its PDF is laid out from. */
    val pdf: HsTalkPdf,
)

/**
 * The state behind the three pages (parity A54; iOS `HSIssueTalkSheet`, and `HSAddRecipientsSheet` for a talk and for a RAMS). Every list, chip, word and
 * time is the rulebook's; this only holds what was typed and picked and hands it over. One per Health & Safety page.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ToolboxIssueController(
    private val engine: RulebookEngine,
    private val timeZone: String,
    private val scope: CoroutineScope,
    /** The job as the page shows it, and its `talks` as stored. */
    job: Flow<JobTalks>,
    platformTalks: Flow<ToolboxPlatformTalks>,
    people: Flow<ToolboxPeople>,
    private val issue: suspend (ToolboxIssueRequest) -> ToolboxIssueOutcome,
    private val addPeople: suspend (ToolboxAddPeopleRequest) -> ToolboxIssueOutcome,
    private val askToSign: suspend (RamsSignatureRequest) -> ToolboxIssueOutcome,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase(Locale.ROOT) },
    /** Whose form it is, and on which job: one kept with the page goes back to them alone. */
    private val filledFor: FilledFor,
) {
    data class JobTalks(val job: ToolboxJob, val storedTalks: JsonArray)

    private val _form = MutableStateFlow<ToolboxIssueForm?>(null)

    /** The open page; null while none is. */
    val form: StateFlow<ToolboxIssueForm?> = _form

    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending

    private val _outcome = MutableStateFlow<ToolboxIssueEnd?>(null)

    /** The last press the page still has to word (an alert); null when there is nothing to say. */
    val outcome: StateFlow<ToolboxIssueEnd?> = _outcome

    private val open: Flow<ToolboxIssueForm> = form.filterNotNull()
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    /** The built-in talks show at once; the platform's join them when read. */
    private val platform: Flow<ToolboxPlatformTalks> = platformTalks
        .onStart { emit(ToolboxPlatformTalks.Ready(JsonArray(emptyList()), failed = false)) }
        .shareIn(scope, sharing, 1)

    private sealed interface Part<out T> {
        data object Loading : Part<Nothing>
        data object NoAnswer : Part<Nothing>
        data class Value<T>(val value: T) : Part<T>
    }

    private fun <T : Any> part(value: T?): Part<T> = value?.let { Part.Value(it) } ?: Part.NoAnswer

    private data class Talks(val job: ToolboxJob, val stored: JsonArray, val platform: JsonArray, val failed: Boolean)

    private val talks: Flow<Part<Talks>> = combine(job, platform) { job, platform ->
        when (platform) {
            ToolboxPlatformTalks.RulesUnavailable -> Part.NoAnswer
            is ToolboxPlatformTalks.Ready -> Part.Value(Talks(job.job, job.storedTalks, platform.talks, platform.failed))
        }
    }.distinctUntilChanged()

    private data class Library(val picker: ToolboxTalkPicker?, val talks: Talks)

    private data class LibraryAsk(val newTalk: Boolean, val search: String, val trade: String?)

    private val library: Flow<Part<Library>> = combine(
        open.map { LibraryAsk(it.newTalk, it.talkSearch, it.talkTrade) }.distinctUntilChanged(), talks,
    ) { ask, talks -> ask to talks }.mapLatest { (ask, talks) ->
        when (talks) {
            Part.Loading -> Part.Loading
            Part.NoAnswer -> Part.NoAnswer
            is Part.Value ->
                if (!ask.newTalk) Part.Value(Library(null, talks.value))
                else part(engine.toolboxTalkPicker(talks.value.platform, talks.value.stored, ask.search, ask.trade)?.let { Library(it, talks.value) })
        }
    }

    private data class People(val ask: PeopleAsk, val shown: ToolboxRecipientChoices, val names: Map<String, String>, val roster: List<JsonObject>, val offline: Boolean, val unread: NotRead?)

    /** [sent]: who has the talk already; for a RAMS ([signing]) its request says it. */
    private data class PeopleAsk(val sent: List<String>, val signing: RamsToSign?, val search: String, val trade: String?) {
        fun isFor(form: ToolboxIssueForm) = sent == form.adding?.recipientUserIds.orEmpty() && signing == form.signing
    }

    private val peopleShown: Flow<Part<People>> = combine(
        open.map { PeopleAsk(it.adding?.recipientUserIds.orEmpty(), it.signing, it.peopleSearch, it.peopleTrade) }.distinctUntilChanged(), people, talks,
    ) { ask, people, talks -> Triple(ask, people, talks) }.mapLatest { (ask, people, talks) ->
        when {
            people is ToolboxPeople.RulesUnavailable || talks is Part.NoAnswer -> Part.NoAnswer
            people !is ToolboxPeople.Ready || talks !is Part.Value -> Part.Loading
            else -> part(peopleFor(ask, people, talks.value.job.jobId))
        }
    }

    /** The rulebook's answer to which of a RAMS's [RamsToSign.requests] is its own: the only one kept with the page. */
    private var ownRequest: Pair<RamsToSign, JsonObject?>? = null

    private suspend fun peopleFor(ask: PeopleAsk, people: ToolboxPeople.Ready, jobId: String): People? {
        val sent = if (ask.signing == null) ask.sent
        else {
            val request = (engine.ramsSignatureRequest(ask.signing.requests, ask.signing.rams.id) ?: return null).value
            ownRequest = ask.signing to request
            request?.let { recipientIds(it) }.orEmpty()
        }
        suspend fun choices(search: String, trade: String?) =
            if (ask.signing == null) engine.toolboxTalkRecipientChoices(people.sources, jobId, sent, search, trade)
            else engine.ramsRecipientChoices(people.sources, jobId, sent, search, trade)
        // Everybody first: a person chosen under another chip or search keeps their name in the chosen list.
        val all = choices("", null) ?: return null
        val shown = if (ask.search.isBlank() && ask.trade == null) all else choices(ask.search, ask.trade) ?: return null
        return People(ask, shown, all.groups.flatMap { it.people }.associate { it.userId to it.name }, people.roster, people.offline, people.unread)
    }

    private fun recipientIds(issue: JsonObject): List<String> =
        (issue["recipientUserIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()

    private val schedule: Flow<Part<ToolboxSchedulePart>> = open.map { it.time }.distinctUntilChanged().mapLatest { time ->
        val choice = time ?: engine.toolboxScheduleDefaults(nowMs(), timeZone) ?: return@mapLatest Part.NoAnswer
        val answer = engine.toolboxScheduleTime(choice, nowMs(), timeZone) ?: return@mapLatest Part.NoAnswer
        part(engine.dayKeyTextEach(listOf(choice.dayKey))?.singleOrNull()?.let { ToolboxSchedulePart(choice, it, answer) })
    }

    private val copy: Flow<Part<ToolboxIssueCopy>> = flow { emit(part(engine.toolboxIssueCopy())) }

    /** The answers a press needs beside what the page shows, for the form with this [issueId]. */
    private data class Built(val issueId: String, val page: ToolboxIssuePage, val talks: Talks, val eligible: Set<String>, val roster: List<JsonObject>)

    private val built: StateFlow<PageState<Built>> = combine(open, copy, library, peopleShown, schedule) { form, copy, library, people, schedule ->
        listOf(form, copy, library, people, schedule)
    }.mapLatest { (form, copy, library, people, schedule) ->
        form as ToolboxIssueForm
        val parts = listOf(copy, library, people, schedule)
        if (parts.any { it is Part.NoAnswer }) return@mapLatest PageState.RulesUnavailable
        if (parts.any { it is Part.Loading }) return@mapLatest PageState.Loading
        val lib = (library as Part.Value<*>).value as Library
        val folk = (people as Part.Value<*>).value as People
        // The lists still answer for the form opened before this one: wait for this one's.
        if (!folk.ask.isFor(form) || (lib.picker != null) != form.newTalk) return@mapLatest PageState.Loading
        val chosen = form.chosen.mapNotNull { id -> folk.names[id]?.let { ToolboxChosenPerson(id, it) } }
        val selected = engine.toolboxRecipientsSelectedText(chosen.size) ?: return@mapLatest PageState.RulesUnavailable
        PageState.Ready(
            Built(
                form.issueId,
                ToolboxIssuePage(
                    copy = (copy as Part.Value<*>).value as ToolboxIssueCopy,
                    library = lib.picker, libraryIncomplete = lib.talks.failed,
                    people = folk.shown, chosen = chosen, selectedText = selected,
                    schedule = (schedule as Part.Value<*>).value as ToolboxSchedulePart,
                    peopleUnread = folk.unread,
                ),
                lib.talks, folk.names.keys, folk.roster,
            ),
            offline = folk.offline,
        )
    }.stateIn(scope, sharing, PageState.Loading)

    val page: StateFlow<PageState<ToolboxIssuePage>> = combine(built, form) { state, form ->
        when (state) {
            PageState.Loading -> PageState.Loading
            PageState.RulesUnavailable -> PageState.RulesUnavailable
            is PageState.RecordUnread -> state
            is PageState.Ready -> if (state.value.issueId == form?.issueId) PageState.Ready(state.value.page, state.offline) else PageState.Loading
        }
    }.stateIn(scope, sharing, PageState.Loading)

    /** `RAMS_SIGNATURE_COPY`, for the button on a RAMS's own page too; null until the rulebook has answered. */
    val ramsCopy: StateFlow<RamsSignatureCopy?> = flow { emit(engine.ramsSignatureCopy()) }.stateIn(scope, sharing, null)

    // MARK: The Library tab

    private val _browse = MutableStateFlow(ToolboxBrowse())
    val browse: StateFlow<ToolboxBrowse> = _browse

    fun editBrowse(change: (ToolboxBrowse) -> ToolboxBrowse) = _browse.update(change)

    /** The Library tab's talks for its own search and chip, whatever the open form has picked. Asked for while the tab shows. */
    val libraryPage: StateFlow<PageState<ToolboxLibraryPage>> = combine(
        browse.map { it.search to it.trade }.distinctUntilChanged(), talks,
    ) { ask, talks -> ask to talks }.mapLatest { (ask, talks) ->
        when (talks) {
            Part.Loading -> PageState.Loading
            Part.NoAnswer -> PageState.RulesUnavailable
            is Part.Value -> {
                val picker = engine.toolboxTalkPicker(talks.value.platform, talks.value.stored, ask.first, ask.second)
                if (picker == null) PageState.RulesUnavailable else PageState.Ready(ToolboxLibraryPage(picker, talks.value.failed))
            }
        }
    }.stateIn(scope, sharing, PageState.Loading)

    /** The open talk's page; null while none is, or when the talk is no longer in the library. */
    val talkPage: StateFlow<PageState<ToolboxTalkPage>?> = browse.map { it.openTalkId }.distinctUntilChanged().flatMapLatest { id ->
        if (id == null) flowOf(null)
        else talks.mapLatest { talks ->
            when (talks) {
                Part.Loading -> PageState.Loading
                Part.NoAnswer -> PageState.RulesUnavailable
                is Part.Value -> talkPage(talks.value, id)
            }
        }.onStart { emit(PageState.Loading) }
    }.stateIn(scope, sharing, null)

    private suspend fun talkPage(talks: Talks, id: String): PageState<ToolboxTalkPage>? {
        val talk = (engine.toolboxTalkById(talks.platform, talks.stored, id) ?: return PageState.RulesUnavailable).value ?: return null
        val list = engine.toolboxTalkPicker(talks.platform, talks.stored, search = "", trade = null) ?: return PageState.RulesUnavailable
        val row = list.groups.firstNotNullOfOrNull { group -> group.talks.firstOrNull { it.id == id } } ?: return null
        val facts = list.facts.getValue(id)
        val file = listOf(talk.text("fileURL").takeIf { facts.uploaded })
        val open = engine.openableStoredFileRefs(file) ?: return PageState.RulesUnavailable
        return PageState.Ready(
            ToolboxTalkPage(
                row, facts.tradeText, facts.purpose,
                (talk["keyPoints"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty(),
                facts.uploaded, open.single(), HsTalkPdf.of(talk),
            ),
        )
    }

    // MARK: What the person does

    /** iOS "Issue a talk" / "Issue a toolbox talk": a new form with its own issue id; [talk] is picked already from the Library tab. */
    fun openIssue(talk: ToolboxPickerTalk? = null) {
        if (_form.value == null) _form.value = ToolboxIssueForm(issueId = newId(), talk = talk)
    }

    /** iOS `HSTrackIssueView`'s "Send to further operatives": the same people list, on the talk already sent. */
    fun openAdd(sent: HsIssueView) {
        if (_form.value == null) _form.value = ToolboxIssueForm(issueId = sent.id, adding = sent)
    }

    /** iOS `HSRamsDocumentDetailView`'s "Send for signatures": who must sign [rams]. [issues] are the page's, [copy] is [ramsCopy]. */
    fun openSign(rams: HsRamsView, issues: List<HsIssueView>, copy: RamsSignatureCopy) {
        if (_form.value != null) return
        val requests = issues.filter { it.rams }.map { issue ->
            JsonObject(mapOf(
                "id" to JsonPrimitive(issue.id), "ramsDocumentId" to JsonPrimitive(issue.reference.orEmpty()),
                "recipientUserIds" to JsonArray(issue.recipientUserIds.map(::JsonPrimitive)),
            ))
        }
        _form.value = ToolboxIssueForm(issueId = newId(), signing = RamsToSign(rams, copy, requests))
    }

    /**
     * The open page as Health & Safety keeps it for when Android closes the app. [more]: the talk that "Send to further operatives" is
     * for; [sign]: the RAMS that "Send RAMS for signatures" is for.
     */
    @Serializable
    private data class Filled(val of: FilledFor, val form: ToolboxIssueForm, val more: MorePeople?, val sign: ToSign?)

    /** What that page uses of the talk or RAMS already sent. Its signatures stay out: they are not the page's, and their pictures are long. */
    @Serializable
    private data class MorePeople(val title: String, val rams: Boolean, val status: String, val recipientUserIds: List<String>) {
        fun issue(id: String) = HsIssueView(
            id, title, reference = null, trade = null, rams = rams, weekDayKey = null, sentAtMs = null, weekText = null, sentText = null, status = status,
            recipients = recipientUserIds.size, recipientUserIds = recipientUserIds,
        )
    }

    /** What that page uses of the RAMS, and the request it has already. Its file and its link stay out, and so do the job's other requests. */
    @Serializable
    private data class ToSign(val id: String, val title: String, val trade: String, val version: String, val copy: RamsSignatureCopy, val requests: List<JsonObject>) {
        fun signing() = RamsToSign(
            HsRamsView(id, title, trade, version, status = "", uploadedAtMs = null, uploadedText = null, fileName = null, url = null, active = false), copy, requests,
        )
    }

    /** All its requests until the rulebook has said which is its own ([ownRequest]). */
    private fun toSign(signing: RamsToSign) = signing.rams.let { rams ->
        ToSign(rams.id, rams.title, rams.trade, rams.version, signing.copy, ownRequest?.takeIf { it.first == signing }?.let { listOfNotNull(it.second) } ?: signing.requests)
    }

    /** The open page for `KeepFilledForm`, its [ToolboxIssueForm.issueId] with it; null while none is, and while a press is being sent. */
    fun filled(): String? = _form.value?.takeUnless { _sending.value }
        ?.let { form -> Filled(filledFor, form, form.adding?.let { MorePeople(it.title, it.rams, it.status, it.recipientUserIds) }, form.signing?.let(::toSign)).asFilled() }

    /** [filled] back after Android closed the app; a page already open stays. */
    fun reopen(filled: String) {
        val before = readFilled<Filled>(filled)?.takeIf { it.of == filledFor } ?: return
        if (_form.value == null) _form.value = before.form.copy(adding = before.more?.issue(before.form.issueId), signing = before.sign?.signing())
    }

    /** Closes the page. Not while a press is being sent: its answer still has to be shown. */
    fun close() {
        if (!_sending.value) _form.value = null
    }

    fun dismissOutcome() {
        _outcome.value = null
    }

    /** Changes the open form ([change] gets the newest copy). Nothing changes while a press is being sent. */
    fun edit(change: (ToolboxIssueForm) -> ToolboxIssueForm) {
        if (!_sending.value) _form.update { it?.let(change) }
    }

    /** A tap on a person: chosen, or no longer. */
    fun togglePerson(userId: String) = edit { it.copy(chosen = if (userId in it.chosen) it.chosen - userId else it.chosen + userId) }

    /** "Select all" / "Clear" on one trade's people as they are shown. */
    fun setPeople(userIds: List<String>, on: Boolean) =
        edit { it.copy(chosen = if (on) (it.chosen + userIds).distinct() else it.chosen - userIds.toSet()) }

    /**
     * "Issue now" / "Schedule talk" / "Add recipients" / "Send for signatures". A press while one is being sent does nothing. Saved, or already
     * sent: the page closes and [onSent] gets the issue whose people should be shown (null: nothing to open). Anything
     * else keeps the page open with everything picked, and the same issue id for the next press; only when an earlier
     * press had sent another talk does the one picked now get an id of its own, so the next press sends it.
     */
    fun send(onOutcome: (ToolboxIssueOutcome) -> Unit = {}, onSent: (alreadySentIssueId: String?) -> Unit) {
        val form = _form.value ?: return
        val ready = (built.value as? PageState.Ready)?.value?.takeIf { it.issueId == form.issueId } ?: return
        if (!_sending.compareAndSet(expect = false, update = true)) return
        val rams = form.signing != null || form.adding?.rams == true
        scope.launch {
            val end = try {
                loadWords(form.chosen.size, rams)?.let { words -> submit(form, ready).let { ToolboxIssueEnd(it, words.of(it), rams) } }
                    ?: ToolboxIssueEnd(ToolboxIssueOutcome.RulesUnavailable, emptyList(), rams)
            } finally {
                _sending.value = false
            }
            val outcome = end.outcome
            onOutcome(outcome)
            when (outcome) {
                is ToolboxIssueOutcome.Saved -> {
                    _form.value = null
                    if (end.words.isNotEmpty()) _outcome.value = end
                    onSent(null)
                }
                is ToolboxIssueOutcome.AlreadySent -> {
                    _form.update { if (outcome.sameTalk) null else it?.copy(issueId = newId()) }
                    _outcome.value = end
                    if (outcome.sameTalk) onSent(outcome.issueId)
                }
                else -> _outcome.value = end
            }
        }
    }

    /**
     * The rulebook's sentences for whatever a press may come to, loaded before it is sent: once the talk is saved its page
     * closes, and "Couldn't load the rules — try again" then would make somebody send it twice.
     */
    private class Words(val copy: ToolboxIssueOutcomeCopy, val rams: Boolean, private val saved: List<String>, private val scheduled: List<String>) {
        fun notTold(count: Int, scheduled: Boolean): String? = (if (scheduled) this.scheduled else saved).getOrNull(count)
    }

    /** [Words] with the "could not be notified" sentence, a RAMS's own when [rams], for every count up to [people]; null: no answer, so nothing is sent. */
    private suspend fun loadWords(people: Int, rams: Boolean): Words? {
        val counts = (0..people).toList()
        return Words(
            engine.toolboxIssueOutcomeCopy() ?: return null,
            rams,
            engine.toolboxTalkNotNotifiedTexts(counts, scheduled = false, rams) ?: return null,
            engine.toolboxTalkNotNotifiedTexts(counts, scheduled = true, rams) ?: return null,
        )
    }

    /** [ToolboxIssueEnd.words]. */
    private suspend fun Words.of(outcome: ToolboxIssueOutcome): List<String> = when (outcome) {
        is ToolboxIssueOutcome.Saved -> notToldLines(outcome.notTold, outcome.scheduled)
        is ToolboxIssueOutcome.AlreadySent -> listOf(
            when {
                !outcome.sameTalk -> copy.otherTalkSent
                outcome.scheduled -> if (outcome.addedNow) copy.alreadyScheduledAdded else copy.alreadyScheduled
                else -> if (outcome.addedNow) copy.alreadySentAdded else copy.alreadySent
            },
        ) + notToldLines(outcome.notTold, outcome.scheduled)
        ToolboxIssueOutcome.NobodyNew -> listOf(copy.nobodyNew)
        ToolboxIssueOutcome.Unconfirmed -> listOf(copy.notConfirmed)
        is ToolboxIssueOutcome.Refused, is ToolboxIssueOutcome.Offline, ToolboxIssueOutcome.RulesUnavailable, is ToolboxIssueOutcome.Failed -> emptyList()
    }

    /** More people than were loaded for (those on a talk an earlier press stored): asked now, and left out without an answer. */
    private suspend fun Words.notToldLines(count: Int, scheduled: Boolean): List<String> =
        if (count > 0) listOfNotNull(notTold(count, scheduled) ?: engine.toolboxTalkNotNotifiedTexts(listOf(count), scheduled, rams)?.single()) else emptyList()

    private suspend fun submit(form: ToolboxIssueForm, ready: Built): ToolboxIssueOutcome {
        val people = form.chosen.filter { it in ready.eligible }
        form.adding?.let { return addPeople(ToolboxAddPeopleRequest(ready.talks.job, form.issueId, it.title, people, ready.roster)) }
        form.signing?.let { return askToSign(RamsSignatureRequest(ready.talks.job, form.issueId, it.rams.id, people, ready.roster)) }
        val talk = form.talk?.let { picked ->
            (engine.toolboxTalkById(ready.talks.platform, ready.talks.stored, picked.id) ?: return ToolboxIssueOutcome.RulesUnavailable).value
        }
        // Asked again at the press: a time that has just passed is issued now, as the rulebook says.
        val time = if (!form.scheduled) null
        else engine.toolboxScheduleTime(form.time ?: ready.page.schedule.choice, nowMs(), timeZone) ?: return ToolboxIssueOutcome.RulesUnavailable
        return issue(
            ToolboxIssueRequest(
                job = ready.talks.job, issueId = form.issueId, talk = talk, recipientUserIds = people, includeIssuer = form.includeIssuer,
                scheduled = form.scheduled, publishAtMs = time?.publishAtMs, roster = ready.roster,
            ),
        )
    }
}
