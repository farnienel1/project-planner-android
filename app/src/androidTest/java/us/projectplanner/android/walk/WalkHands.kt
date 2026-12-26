package us.projectplanner.android.walk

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

/** Continue to sign, a signature, Confirm and send. */
internal fun WalkRig.signMyTimesheet() {
    tap("pay.sheet.sign")
    sign("pay.sign.pad")
    shot("timesheet signature")
    tap("pay.sign.confirm")
    await(30) { "pay.sign.confirm" !in it.tags }
}

/** The project's H&S, the talk's button with [words], "I have read…", a signature, Submit. */
internal fun WalkRig.signTheTalk(words: String) {
    openAll("tab.more", "menu.projects", "projects.row.${WalkSeed.PROJECT}", "job.tile.HealthSafety")
    whole("health and safety")
    tapWords(words)
    tap("hsSignTalk.readConfirmed")
    sign("hsSignaturePad.canvas")
    shot("talk signed")
    tap("hsSignTalk.submitSignature")
    await(30) { "healthSafety.signOutcome.ok" in it.tags || "hsSignTalk.submitSignature" !in it.tags }
    shot("talk submitted")
    if ("healthSafety.signOutcome.ok" in seen().tags) tap("healthSafety.signOutcome.ok")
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
    if (title !in whole("timesheet with the expense")) fault("\"$title\" is not on the timesheet")
    return camera
}

/** What a camera asks the first time it is used. */
private val ASKED_ONCE = Regex("^(While using the app|Allow|Next|NEXT|Got it|Continue|No thanks|Skip|Not now)$")
