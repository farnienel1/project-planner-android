package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.runningReduce
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.text

/** A site page's data (Variations, Site audits, Health & Safety, Site map): waiting, no rules, or ready. */
sealed interface SiteState<out T> {
    /** A source has not answered yet: unknown, never shown as empty. */
    data object Loading : SiteState<Nothing>

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : SiteState<Nothing>

    data class Ready<T>(
        val value: T,
        /** A source failed and is retrying: the page shows its offline "Last updated" line. */
        val offline: Boolean,
        /** The page's own list has nothing in it and was not read ([NotRead]): never "No … yet", never 0. */
        val unread: NotRead? = null,
        /** What is not in [value] was not read ([missingNotRead]): a page of one record that is not there says so, never "not found". */
        val missing: NotRead? = null,
    ) : SiteState<T>
}

/**
 * What is shown stays while it is read again. A page's lists stop a few seconds after the app is left (a phone call, the
 * screen off) and start from "not read yet" when it is back: without this the page went back to its spinner then, and took
 * down whatever stood over it, the toolbox talk being signed with its drawing too. Until something is there, Loading is
 * still Loading, and "Couldn't load the rules" always comes through.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun <T> Flow<SiteState<T>>.keptWhileReadAgain(): Flow<SiteState<T>> =
    runningReduce { shown, next -> if (next == SiteState.Loading && shown is SiteState.Ready) shown else next }

/** The job a site page belongs to, as `parseJobDocument` read it: its number and site name for the header. */
data class SiteJob(val id: String, val kind: String, val jobNumber: String, val siteName: String) {
    companion object {
        /**
         * The job with document id [id] among the session's jobs (`jobQueryPlan`, `parseJobDocument`), or a bare one when
         * this person's lists do not hold it (the page still shows; the header has no number then).
         */
        fun find(jobs: List<JsonObject>, id: String, kind: String): SiteJob {
            val job = row(jobs, id)
            return SiteJob(id, kind, job?.text("jobNumber").orEmpty(), job?.text("siteName").orEmpty())
        }

        /** The job's row among the organisation's jobs, as [find] looks it up; null while it is not loaded. */
        fun row(jobs: List<JsonObject>, id: String): JsonObject? = jobs.firstOrNull { it.text("id") == id }
    }
}

/** The organisation's document path of a job page's single documents (plumbing, as iOS builds its references). */
internal fun siteDocumentPath(organizationId: String, vararg parts: String): String =
    (listOf("organizations", organizationId) + parts).joinToString("/")
