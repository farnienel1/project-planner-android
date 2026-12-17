package us.projectplanner.android.data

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
    ) : SiteState<T>
}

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
