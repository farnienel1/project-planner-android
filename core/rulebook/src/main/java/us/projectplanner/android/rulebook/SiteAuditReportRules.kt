package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

// The site audit report PDF (RULEBOOK §29 "One report, the same on both apps", "One input, composed the same way",
// "Shared fixture"). Web `lib/canonical/siteAuditReport.ts`; iOS `Rulebook+SiteAuditReport.swift`, drawn by
// `SiteAuditPDFBuilder.swift`. Kotlin passes the audit, the job and the pixel sizes it loaded, and draws the answer.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

/**
 * `siteAuditReportInput({ audit, organizationName, job, photos, logo, timeZone })`: the layout's input, composed by the
 * rulebook (the job's client and address lines, each photo's size or `SITE_AUDIT_REPORT_MISSING_PHOTO` for a stored photo
 * that was not loaded). Null when the engine had no answer. iOS: `CanonicalBusinessEngine.siteAuditReportInput`.
 */
suspend fun RulebookEngine.siteAuditReportInput(request: JsonObject): JsonObject? =
    call("siteAuditReportInput", args(request)).valueOrNull() as? JsonObject

/**
 * `siteAuditReportLayout(input)`: the whole report as pages of drawing ops, its file name and reference, as JSON (the
 * shared fixture test compares it with `siteAuditReportTextLines`). Null when the engine had no answer.
 * iOS: `CanonicalBusinessEngine.siteAuditReportLayout`.
 */
suspend fun RulebookEngine.siteAuditReportLayoutJson(input: JsonObject): JsonObject? =
    call("siteAuditReportLayout", args(input)).valueOrNull() as? JsonObject

/** [siteAuditReportLayoutJson] read as a [DrawingLayout]. Null when the engine had no answer or it was not a layout. iOS: same. */
suspend fun RulebookEngine.siteAuditReportLayout(input: JsonObject): DrawingLayout? =
    parseDrawingLayout(siteAuditReportLayoutJson(input))

/**
 * `siteAuditReportTextWidth(text, size, bold)` for every text op of [layout], in drawing order: the Helvetica widths the
 * layout was made with (`siteAuditReportFont.ts`). Android has no Helvetica, so each line is drawn to exactly this width
 * and never wider than the rulebook planned. Null when any answer is missing. iOS draws real Helvetica and does not ask.
 */
suspend fun RulebookEngine.siteAuditReportTextWidths(layout: DrawingLayout): List<Double>? {
    val texts = layout.pages.flatMap { page -> page.ops.filterIsInstance<LayoutOp.Text>() }
    if (texts.isEmpty()) return emptyList()
    return batchInTrips(texts.map { RuleCall("siteAuditReportTextWidth", args(JsonPrimitive(it.text), JsonPrimitive(it.size), JsonPrimitive(it.bold))) })
        .map { (it.valueOrNull() as? JsonPrimitive)?.takeUnless { p -> p.isString }?.doubleOrNull ?: return null }
}

/**
 * `siteAuditReportPageLabel(page, total)` for each of a document's [total] pages: "Page 2 of 3", the shared page number of
 * the report PDFs (P94). Null when any answer is missing. iOS: `PayeClaimReportCanvas.drawFooter`.
 */
suspend fun RulebookEngine.siteAuditReportPageLabels(total: Int): List<String>? {
    if (total <= 0) return emptyList()
    return batchInTrips((1..total).map { RuleCall("siteAuditReportPageLabel", args(JsonPrimitive(it), JsonPrimitive(total))) })
        .map { (it.valueOrNull() as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }
}

/**
 * `SITE_AUDIT_REPORT_COLORS`: the report's colours by name (`ink`, `muted`, `border`, …), `#RRGGBB`. Android fills the
 * box of a picture that did not load with `border` (#EEF0F3), the grey iOS `SiteAuditPDFBuilder.draw` and web
 * `siteAuditReportPdf.ts` write themselves. Null when the engine had no answer. iOS: not read (the colour is in Swift).
 */
suspend fun RulebookEngine.siteAuditReportColors(): Map<String, String>? =
    (constant("SITE_AUDIT_REPORT_COLORS").valueOrNull() as? JsonObject)?.mapValues { (_, v) ->
        (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    }

/**
 * `siteAuditPhotosNotLoadedText({ photos, notLoaded })`: what is said before a PDF with grey boxes is shared; `.value` null
 * when every photo is in it. [photos]: the audit's items with a photo. Null when the engine had no answer.
 * iOS: `SiteAuditPDFBuilder.photosNotDrawnNotice` (Swift).
 */
suspend fun RulebookEngine.siteAuditPhotosNotLoadedText(photos: Int, notLoaded: Int): Answered<String>? =
    when (val answer = call("siteAuditPhotosNotLoadedText", args(JsonObject(mapOf("photos" to JsonPrimitive(photos), "notLoaded" to JsonPrimitive(notLoaded))))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> (answer as? JsonPrimitive)?.takeIf { it.isString }?.let { Answered(it.content) }
    }

/** What one photo's download came to (`siteAuditPhotoAnswer`). */
enum class SiteAuditPhotoAnswer(val stored: String) {
    SHOWN("shown"),
    /** The file is gone, too large, or not a picture this phone can show: asking again brings the same. */
    NEVER("never"),
    TRY_AGAIN("tryAgain"),
}

/**
 * `siteAuditPhotoAnswer({ status, drawable })` (1.187.0, #164) for each of [photos], in their order: [first] is the HTTP status
 * of its download (null: no answer came), [second] false when what came is no picture this phone can show. Null when any has
 * no answer. iOS: `CanonicalBusinessEngine.siteAuditPhotoAnswer`.
 */
suspend fun RulebookEngine.siteAuditPhotoAnswers(photos: List<Pair<Int?, Boolean?>>): List<SiteAuditPhotoAnswer>? =
    batchInTrips(photos.map { (status, drawable) ->
        RuleCall("siteAuditPhotoAnswer", args(JsonObject(buildMap {
            put("status", JsonPrimitive(status))
            if (drawable != null) put("drawable", JsonPrimitive(drawable))
        })))
    }).map { answer ->
        val text = (answer.valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content
        SiteAuditPhotoAnswer.entries.firstOrNull { it.stored == text } ?: return null
    }

/**
 * `siteAuditPdfPhotosNotice({ photos, photosNotDrawn, photosUnreadable, device: 'phone' })` (1.187.0, #164): what is said beside
 * a PDF with grey boxes; `.value` null when every photo is in it. [photos]: the audit's items with a photo;
 * [photosUnreadable]: those of [photosNotDrawn] that [siteAuditPhotoAnswers] calls [SiteAuditPhotoAnswer.NEVER]. Null when the
 * engine had no answer. iOS: `CanonicalBusinessEngine.siteAuditPdfPhotosNotice`.
 */
suspend fun RulebookEngine.siteAuditPdfPhotosNotice(photos: Int, photosNotDrawn: Int, photosUnreadable: Int): Answered<String>? {
    val input = JsonObject(mapOf(
        "photos" to JsonPrimitive(photos), "photosNotDrawn" to JsonPrimitive(photosNotDrawn),
        "photosUnreadable" to JsonPrimitive(photosUnreadable), "device" to JsonPrimitive("phone"),
    ))
    return when (val answer = call("siteAuditPdfPhotosNotice", args(input)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> (answer as? JsonPrimitive)?.takeIf { it.isString }?.let { Answered(it.content) }
    }
}

/**
 * `siteAuditReportTextLines(layout)`: each page's text, in drawing order (the shared fixture compares these). Null when
 * the engine had no answer. iOS: `CanonicalBusinessEngine.siteAuditReportTextLines`.
 */
suspend fun RulebookEngine.siteAuditReportTextLines(layout: JsonObject): List<List<String>>? =
    (call("siteAuditReportTextLines", args(layout)).valueOrNull() as? JsonArray)?.map { page ->
        (page as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null } ?: return null
    }

/**
 * `siteAuditReportFixtureForApps()`: `{ inputs: [{ name, input }], expected: [{ name, fileName, pageCount, opCount, pages }] }`,
 * the shared fixture both apps must lay out and draw exactly. Tests only. iOS: `CanonicalBusinessEngine.siteAuditReportFixture`.
 */
suspend fun RulebookEngine.siteAuditReportFixtureForApps(): JsonObject? =
    call("siteAuditReportFixtureForApps", JsonArray(emptyList())).valueOrNull() as? JsonObject
