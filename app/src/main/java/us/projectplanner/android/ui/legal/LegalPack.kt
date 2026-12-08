package us.projectplanner.android.ui.legal

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The customer legal pack, word for word from web `lib/legal/customerLegalPack.ts`
 * (`scripts/sync-legal-pack-from-web.mjs` writes `assets/legal/customer-legal-pack.json`). Text only: whether it must
 * be accepted is the rulebook's `legalPackNeedsAcceptance`.
 */
@Serializable
data class LegalPack(
    val source: String,
    val entityName: String,
    val tradingName: String,
    val version: String,
    val effectiveDate: String,
    val documents: List<LegalDocument>,
) {
    /** iOS `CustomerLegalPack.summary` / web `LegalPackGate`. */
    val summary: String get() = "$entityName · $tradingName · Version $version · Effective $effectiveDate"

    /** The Toolbox Talks paragraph, which iOS also shows in a box above the documents. */
    val toolboxTalkDisclaimer: String?
        get() = documents.flatMap { d -> d.sections.flatMap { it.paragraphs } }
            .firstOrNull { it.startsWith("The Toolbox Talks provided within this app") }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun load(context: Context): LegalPack =
            context.assets.open("legal/customer-legal-pack.json").use { json.decodeFromString(it.readBytes().decodeToString()) }
    }
}

@Serializable
data class LegalDocument(
    val id: String,
    val title: String,
    val intro: String,
    val acceptLabel: String,
    val acknowledgeOnly: Boolean,
    val sections: List<LegalSection>,
)

@Serializable
data class LegalSection(val title: String, val paragraphs: List<String>, val bullets: List<String> = emptyList())
