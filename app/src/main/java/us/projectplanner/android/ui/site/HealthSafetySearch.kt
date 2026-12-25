package us.projectplanner.android.ui.site

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.R
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsOtherView
import us.projectplanner.android.data.HsRamsView
import us.projectplanner.android.rulebook.HealthSafetySearchKind
import us.projectplanner.android.rulebook.HealthSafetySearchWords
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.healthSafetyDocumentSearch
import us.projectplanner.android.rulebook.healthSafetyDocumentSearchWords
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.materials.SearchField

/** What one search box answers: its [words] (null: no answer, so no box) and the documents [found], in the list's order. */
internal data class HsSearchAnswer<T>(val words: HealthSafetySearchWords? = null, val found: PageState<List<T>> = PageState.Loading)

/** One document list's search box as the page shows it. */
internal class HsSearchTab<T>(val text: String, val answer: HsSearchAnswer<T>, val onSearch: (String) -> Unit)

/**
 * The search boxes over a job's RAMS and Other H&S documents (parity A54; iOS `ProjectHealthSafetyView` `ramsSearchText` and
 * `otherSearchText`, one text each). Which documents match and the words are the rulebook's (`healthSafetyDocumentSearch`,
 * `HEALTH_SAFETY_DOCUMENT_SEARCH_COPY`). Asked again for every letter and whenever the list changes; the last answer stays
 * until the next one is here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HealthSafetySearch(private val engine: RulebookEngine, page: Flow<HealthSafetyPage>, scope: CoroutineScope) {
    private val _ramsText = MutableStateFlow("")
    private val _otherText = MutableStateFlow("")
    internal val ramsText: StateFlow<String> = _ramsText
    internal val otherText: StateFlow<String> = _otherText

    internal val rams: StateFlow<HsSearchAnswer<HsRamsView>> =
        answers(HealthSafetySearchKind.RAMS, page.map { it.rams }, _ramsText) { fields(it.title, it.trade, "status" to it.status, it.fileName) }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), HsSearchAnswer())

    internal val others: StateFlow<HsSearchAnswer<HsOtherView>> =
        answers(HealthSafetySearchKind.OTHER, page.map { it.others }, _otherText) { fields(it.title, it.trade, "category" to it.category, it.fileName) }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), HsSearchAnswer())

    internal fun searchRams(text: String) {
        _ramsText.value = text
    }

    internal fun searchOthers(text: String) {
        _otherText.value = text
    }

    /** Both boxes empty again (the page starts again, as the iPhone's view does). */
    internal fun clear() {
        _ramsText.value = ""
        _otherText.value = ""
    }

    private fun <T> answers(kind: HealthSafetySearchKind, documents: Flow<List<T>>, text: Flow<String>, fields: (T) -> Map<String, String?>): Flow<HsSearchAnswer<T>> =
        combine(documents.distinctUntilChanged(), text) { rows, search -> rows to search }.mapLatest { (rows, search) ->
            val words = engine.healthSafetyDocumentSearchWords(kind) ?: return@mapLatest HsSearchAnswer(null, PageState.RulesUnavailable)
            // Each row goes in under its place in the list: two rows can carry one stored id, and each matches for itself.
            val places = engine.healthSafetyDocumentSearch(kind, rows.mapIndexed { place, row -> document(place, fields(row)) }, search)
            val found = places?.map { place -> place.toIntOrNull()?.let { rows.getOrNull(it) } ?: return@mapLatest HsSearchAnswer(words, PageState.RulesUnavailable) }
            HsSearchAnswer(words, found?.let { PageState.Ready(it) } ?: PageState.RulesUnavailable)
        }

    private fun fields(title: String, trade: String?, own: Pair<String, String>, fileName: String?): Map<String, String?> =
        mapOf("title" to title, "trade" to trade, own, "fileName" to fileName)

    private fun document(place: Int, fields: Map<String, String?>) =
        JsonObject(mapOf("id" to JsonPrimitive(place.toString())) + fields.mapValues { JsonPrimitive(it.value) })
}

@Composable
internal fun ramsSearchTab(search: HealthSafetySearch): HsSearchTab<HsRamsView> {
    val text by search.ramsText.collectAsStateWithLifecycle()
    val answer by search.rams.collectAsStateWithLifecycle()
    return HsSearchTab(text, answer, search::searchRams)
}

@Composable
internal fun otherSearchTab(search: HealthSafetySearch): HsSearchTab<HsOtherView> {
    val text by search.otherText.collectAsStateWithLifecycle()
    val answer by search.others.collectAsStateWithLifecycle()
    return HsSearchTab(text, answer, search::searchOthers)
}

/** iOS `HSSearchField` over the list's title, with its clear button while there is text. */
internal fun LazyListScope.documentSearchBox(search: HsSearchTab<*>?, tag: String) {
    val words = search?.answer?.words ?: return
    item(key = "$tag.search") {
        SearchField(search.text, words.placeholder, "$tag.search", clearLabel = stringResource(R.string.hs_search_clear), searchKey = true, onChange = search.onSearch)
    }
}

/**
 * A [row] for each document found (two rows can carry one [id], so its place is in the key too). None: the rulebook's words,
 * with no button (iOS `HSEmptyState` with none). No answer: "Couldn't load the rules — try again", never the whole list as
 * if nothing had been typed. [search] is null only before the page has its boxes: nothing can have been typed, so [all] show.
 */
internal fun <T> LazyListScope.documentsFound(search: HsSearchTab<T>?, all: List<T>, tag: String, id: (T) -> String, row: @Composable (T) -> Unit) {
    val answer = search?.answer ?: HsSearchAnswer(found = PageState.Ready(all))
    stateItems(answer.found, "$tag.search") { found ->
        if (found.isEmpty() && answer.words != null) item { Empty(answer.words.emptyTitle, answer.words.emptyMessage, "$tag.noMatch", Icons.Rounded.Search) }
        itemsIndexed(found, key = { index, document -> "$index-${id(document)}" }) { _, document -> row(document) }
    }
}
