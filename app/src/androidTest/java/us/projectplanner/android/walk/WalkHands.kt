package us.projectplanner.android.walk

import com.google.firebase.auth.FirebaseAuth
import kotlinx.serialization.json.JsonObject

/*
 * What more than one part does with its hands: the operative's timesheet, an expense with a photo, the signatures, the phone's
 * camera and pickers. The manager's part does the operative's side first, so that there is something to sign off.
 */

internal fun WalkRig.openAll(vararg tags: String) {
    home()
    tags.forEach { open(it) }
}

/** More, Timesheets, My Timesheets, the current pay run. */
internal fun WalkRig.myTimesheet() = openAll("tab.more", "menu.timesheets", "pay.landing.mine", "pay.mine.current")

/**
 * Continue to sign, a signature, Confirm and send; then My Timesheets again, where the timesheet must be a row under Pending
 * timesheets. The words of that row. (The page's counter is called "Pending manager signature" whether anything waits or not.)
 */
internal fun WalkRig.signMyTimesheet(): String {
    tap("pay.sheet.sign")
    sign("pay.sign.pad")
    shot("timesheet signature")
    tap("pay.sign.confirm")
    val after = await(40) { "pay.sign.confirm" !in it.tags }
    if ("pay.sign.confirm" in after.tags) throw WalkRig.NotThere("Confirm and send did not close the signing page: ${after.texts.takeLast(12)}")
    openAll("tab.more", "menu.timesheets", "pay.landing.mine")
    val page = await(30) { s -> s.tags.any(PENDING_SHEET::matches) }
    shot("my timesheets")
    val row = page.tags.firstOrNull(PENDING_SHEET::matches) ?: throw WalkRig.NotThere("No timesheet is under Pending timesheets: ${page.texts.takeLast(12)}")
    find(row)
    val words = wordsOf(row)
    if ("Timesheet pending manager signature" !in words) fault("The signed timesheet's row says \"$words\"")
    return words
}

/**
 * Operative Timesheets (User Timesheets for the admin), the list [tab], the operative's timesheet opened: their own row, with
 * the status that belongs to that list. The words of the row.
 */
internal fun WalkRig.operativeSheet(tab: String): String {
    openAll("tab.more", "menu.timesheets", "pay.landing.users")
    tap("pay.users.tab.$tab")
    fun theirs(s: WalkRig.Seen) = s.tags.filter(SHEET_ROW::matches).firstOrNull { WalkSeed.OPERATIVE.first in wordsOf(it) }
    val s = await(30) { "pay.users.section.$tab" in it.tags && theirs(it) != null }
    shot("timesheets $tab")
    if ("pay.users.section.$tab" !in s.tags) throw WalkRig.NotThere("The list $tab did not open: ${s.texts.takeLast(12)}")
    val row = theirs(s) ?: throw WalkRig.NotThere("${WalkSeed.OPERATIVE.first}'s timesheet is not under $tab: ${s.texts.takeLast(12)}")
    val words = wordsOf(row)
    if (tab == "signed" && "Signed off" !in wordsOf("$row.status")) fault("Under Signed off the row says \"${wordsOf("$row.status")}\"")
    open(row)
    return words
}

/** The project's H&S, the talk's button with [words], "I have read…", a signature, Submit; then the signature must be stored. */
internal fun WalkRig.signTheTalk(words: String) {
    openAll("tab.more", "menu.projects", "projects.row.${WalkSeed.PROJECT}", "job.tile.HealthSafety")
    whole("health and safety")
    tapWords(words)
    tap("hsSignTalk.readConfirmed")
    sign("hsSignaturePad.canvas")
    shot("talk signed")
    tap("hsSignTalk.submitSignature")
    val after = await(30) { "healthSafety.signOutcome.ok" in it.tags || "hsSignTalk.submitSignature" !in it.tags }
    shot("talk submitted")
    if ("healthSafety.signOutcome.ok" !in after.tags && "hsSignTalk.submitSignature" in after.tags) throw WalkRig.NotThere("Submit signature did not close the page: ${after.texts.takeLast(12)}")
    // The page closes at once; a box comes a moment later, and only when the signature was not saved.
    if ("healthSafety.signOutcome.ok" in await(5) { "healthSafety.signOutcome.ok" in it.tags }.tags) {
        fault("Submit signature says: ${wordsOf("healthSafety.signOutcome")}")
        tap("healthSafety.signOutcome.ok")
    }
    val me = FirebaseAuth.getInstance().currentUser?.uid
    // Not the drawing itself: it is thousands of letters.
    awaitStored("the signature of $me on the talk", read = {
        WalkStore.all("settings").values.flatMap { (it["signatureRecords"] as? JsonObject)?.values.orEmpty() }.map { it as? JsonObject }.map { "${it.said("userId")} ${it.said("status")}" }
    }) { "$me signed" in it }
}

/** A photo with the phone's own camera app, asked for by the app's button [tag]: the shutter, then its tick. */
internal fun WalkRig.takePhoto(tag: String): String {
    val handles = phone.shell("cmd package query-activities --brief -a android.media.action.IMAGE_CAPTURE")
    val camera = Regex("([\\w.]+)/[\\w.$]+").find(handles)?.groupValues?.get(1) ?: throw WalkRig.NotThere("This phone has no camera app: \"${handles.trim()}\"")
    // As if it had been used before: a phone asks for these once.
    for (permission in listOf("CAMERA", "RECORD_AUDIO", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION")) phone.shell("pm grant $camera android.permission.$permission")
    tap(tag)
    return useThePhone("camera", listOf(Regex("done_button$|^Done$|^OK$"), ASKED_ONCE, Regex("shutter_button$|^Shutter")))
}

/** The invented photo, from the phone's photo picker. */
internal fun WalkRig.choosePhoto(tag: String): String {
    phone.putFilesToPick()
    tap(tag)
    return useThePhone("photo picker", listOf(Regex("^(Done|Add)\\b"), Regex("(?i)\\b(photo|image|picture|media)\\b.*\\d"), Regex("icon_thumbnail$")))
}

/** The invented PDF, from the phone's files. */
internal fun WalkRig.chooseDocument(tag: String): String {
    phone.putFilesToPick()
    tap(tag)
    return useThePhone("files", listOf(Regex("^${Regex.escape(WalkPhone.DOCUMENT)}$"), Regex("^Downloads$"), Regex("^Show roots$")))
}

/** Under Add to this timesheet, Expenses: filled in, with a photo from the camera, and Add expense. What the camera did. */
internal fun WalkRig.addAnExpense(title: String, amount: String): String {
    myTimesheet()
    tap("pay.sheet.entries.addExpense")
    await { "pay.claims.form.title" in it.tags }
    type("pay.claims.form.title", title)
    type("pay.claims.form.details", "Two hours by the quay")
    type("pay.claims.form.jobNumber", "J-100")
    type("pay.claims.form.amount", amount)
    val camera = takePhoto("pay.claims.form.takePhoto")
    val form = await(30) { "pay.claims.form.pending.0" in it.tags || "pay.claims.form.evidenceError" in it.tags }
    shot("expense with its photo")
    if ("pay.claims.form.pending.0" !in form.tags) throw WalkRig.NotThere("The photo is not on the form after $camera: ${form.texts.takeLast(12)}")
    tap("pay.claims.form.save")
    val after = await(60) { "pay.claims.form.save" !in it.tags }
    if ("pay.claims.form.save" in after.tags) throw WalkRig.NotThere("Add expense did not close the form: ${after.texts.takeLast(12)}")
    val sheet = whole("timesheet with the expense")
    if (title !in sheet || "£$amount" !in sheet) fault("\"$title\", £$amount is not on the timesheet")
    return camera
}

private val PENDING_SHEET = Regex("pay\\.mine\\.pending\\.[^.]+")
private val SHEET_ROW = Regex("pay\\.users\\.row\\.[^.]+")

/** What a camera asks the first time it is used. */
private val ASKED_ONCE = Regex("^(While using the app|Allow|Next|NEXT|Got it|Continue|No thanks|Skip|Not now)$")
