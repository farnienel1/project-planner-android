package us.projectplanner.android.walk

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Steps 44 to 48 of docs/release/PHONE_WALKTHROUGH.md: the settings and every row of More, as the admin. */
@RunWith(AndroidJUnit4::class)
class WalkAdminRestTest : WalkHands() {
    @Test fun steps() = part("part-4-admin-rest", WalkSeed.ADMIN) {
        signIn(WalkSeed.ADMIN)
        step("44", "Organisation Settings Hub, Material cut-off: 15:30, Save; then back to 16:00") {
            fun cutOff(minutes: Int): String {
                theHub("bellBadgeFill")
                tap("orgSettings.cutOff.time")
                choose("orgSettings.cutOff.time.$minutes")
                tap("orgSettings.cutOff.save")
                val s = await(30) { "Saved" in it }
                shot("material cut-off $minutes")
                if ("Saved" !in s) fault("It does not say Saved: ${s.texts.takeLast(6)}")
                return s.texts.firstOrNull { it.startsWith("Saved") }.orEmpty()
            }
            val said = cutOff(930)
            val stored = awaitStored("15:30", read = { WalkStore.read("").toString() }) { CUT_OFF.find(it)?.destructured?.let { (h, m) -> h.toInt() * 60 + m.toInt() } == 930 }
            theHub("bellBadgeFill")
            find("orgSettings.cutOff.time")
            await(20) { "15:30" in wordsOf("orgSettings.cutOff.time") }
            wordsOf("orgSettings.cutOff.time").let { if ("15:30" !in it) fault("Opened again, it shows \"$it\", not 15:30") }
            cutOff(960)
            awaitStored("16:00 again", read = { WalkStore.read("").toString() }) { CUT_OFF.find(it)?.destructured?.let { (h, m) -> h.toInt() * 60 + m.toInt() } == 960 }
            "\"$said\"; stored ${Regex("\"materialCutOff[^}]*").find(stored)?.value.orEmpty().take(200)}; put back"
        }
        step("45", "Insurance & accreditations: add a PDF, open it. A subcontractor: Upload a document, open it, Edit expiry") {
            val name = aFileOnThePhone()
            theHub("insuranceAccreditations")
            tap("orgCompliance.upload.insurance")
            chooseFile("orgCompliance.form.chooseFile", name)
            await(20) { "orgCompliance.form.fileName" in it.tags }
            type("orgCompliance.form.title", "Public liability")
            whole("a certificate, the form")
            tap("orgCompliance.form.save")
            await(60) { s -> s.tags.any { it.startsWith("orgCompliance.row.insurance.") } }
            whole("insurance and accreditations")
            tap(tagLike("orgCompliance\\.menu\\.insurance\\..*"))
            tap(tagLike("orgCompliance\\.view\\.insurance\\..*"))
            val browser = browserOpens("the certificate")

            home()
            listOf("tab.more", "menu.subcontractors", "subcontractors.row.SUB-1").forEach(::open)
            chooseFile("firm.documents.upload.insurance", name)
            tap("subdocs.upload.confirm")
            await(60) { s -> s.tags.any(ROW::matches) }
            whole("the subcontractor's documents")
            val row = tagLike(ROW.pattern)
            tap("$row.menu")
            tap("$row.view")
            opensAsPdf("the subcontractor's document")
            tap("$row.menu")
            tap("$row.editExpiry")
            tap("subdocs.editExpiry.expiry.toggle")
            tap("subdocs.editExpiry.expiry.day")
            fun the15th(s: Seen) = s.tags.filter { it.startsWith(DAY) && it.endsWith("-15") }
            val thisMonth = the15th(await(10) { the15th(it).size == 1 }).singleOrNull() ?: throw NotThere("The calendar shows no 15th")
            tap("subdocs.editExpiry.expiry.day.calendar.next")
            val day = the15th(await(10) { the15th(it).singleOrNull().let { d -> d != null && d != thisMonth } }).firstOrNull { it != thisMonth } ?: throw NotThere("The next month did not come")
            tap(day)
            shot("a new expiry date")
            tap("subdocs.editExpiry.expiry.day.ok")
            tap("subdocs.editExpiry.save")
            await(30) { "subdocs.editExpiry" !in it.tags }
            val picked = day.removePrefix(DAY)
            val stored = awaitStored("the expiry date $picked, and no other", read = { storedExpiry(row.substringAfterLast('.')) }) { it == picked }
            whole("the subcontractor's new expiry date")
            // The rulebook says it one way or the other, by how far off it is; both name the picked date exactly.
            val date = LocalDate.parse(picked)
            val right = setOf("Expires in ${ChronoUnit.DAYS.between(LocalDate.now(WalkStore.ZONE), date)} days", "Expires ${date.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))}")
            find("$row.expiry")
            await(20) { wordsOf("$row.expiry") in right }
            val says = wordsOf("$row.expiry")
            if (says !in right) fault("The picked date is $picked, but the row says \"$says\", not one of $right")
            "The certificate went to the phone's browser ($browser), as on the iPhone; the subcontractor's PDF opened inside the app. Picked $picked, stored $stored, the row says \"$says\""
        }
        step("46", "My Profile: Take Photo, Choose; a mobile number, Save. My notifications: one off, away and back") {
            settings("settings.personFill")
            tap("settingsProfileDetail.change")
            takePhoto("settingsProfileSheetsModifier.takePhoto", "my profile, the camera")
            await(30) { "profilePhoto.crop.picture" in it.tags }
            shot("move and scale")
            tap("profilePhoto.crop.choose")
            val photo = await(60) { "Profile photo updated" in it }
            shot("my profile, the photo")
            if ("Profile photo updated" !in photo) fault("It does not say Profile photo updated: ${photo.texts.takeLast(6)}")
            if ("settingsProfileSheetsModifier.ok" in photo.tags) tap("settingsProfileSheetsModifier.ok")
            type("settingsProfileDetail.mobileNumber", "07700 900123")
            tap("settingsProfileDetail.save")
            val mobile = await(30) { "Mobile number saved" in it }
            shot("my profile, the mobile number")
            if ("Mobile number saved" !in mobile) fault("It does not say Mobile number saved: ${mobile.texts.takeLast(6)}")
            val stored = awaitStored("the mobile number and the photo", read = { WalkStore.read("/users/${WalkSeed.ADMIN.uid}") }) { "900123" in it.said("mobileNumber").replace(" ", "") && it.said("profilePhotoURL").startsWith("http") }

            val switch = "settingsNotificationsHub.row.variations.toggle"
            settings("settings.navigationLink")
            if (isOn(switch) != true) fault("The switch was not on to begin with")
            tap(switch)
            // The page keeps a change once Save is pressed, as on the iPhone.
            if ("settingsNotificationsHub.save" in seen().tags) tap("settingsNotificationsHub.save")
            pass(3_000)
            shot("my notifications, one off")
            settings("settings.navigationLink")
            await(20) { switch in it.tags }
            if (isOn(switch) != false) fault("The switch is on again")
            shot("my notifications, opened again")
            "${photo.texts.filter { "updated" in it }} ${mobile.texts.filter { "saved" in it.lowercase() }}; stored mobile ${stored.said("mobileNumber")}; the switch is still off"
        }
        step("47", "My Projects, the gear: tick a project, save. Then Sign-in & password: a new password") {
            home()
            open("tab.projects")
            tap("projects.filter.mine")
            await(10) { "projects.myList.picker" in it.tags }
            if ("projects.row.${WalkSeed.PROJECT}" in whole(null).tags) fault("The project was under My Projects before it was ticked")
            tap("projects.myList.picker")
            tap("myWorksPicker.row.${WalkSeed.PROJECT}")
            shot("choose my projects")
            tap("myWorksPicker.save")
            await(20) { "projects.row.${WalkSeed.PROJECT}" in it.tags && "myWorksPicker.save" !in it.tags }
            val mine = whole("my projects")
            if ("projects.row.${WalkSeed.PROJECT}" !in mine.tags) fault("The ticked project is not under My Projects")
            if ("projects.row.${WalkSeed.SECOND}" in mine.tags) fault("My Projects has a project that was not ticked")
            settings("settings.keyFill")
            type("changePassword.current", WalkSeed.PASSWORD)
            type("changePassword.new", "walk-Password-2!")
            type("changePassword.confirm", "walk-Password-2!")
            tap("changePassword.save")
            val s = await(40) { "changePassword.changed" in it.tags || "changePassword.error" in it.tags }
            shot("change password")
            if ("Password changed successfully" !in s) fault("It says ${s.texts.takeLast(8)}")
            "My Projects: ${mine.texts.filter { "My Projects" in it }}; ${s.texts.filter { "assword changed" in it }}"
        }
        step("48", "Data health, Check now; Switch organisation and Delete my account, and back") {
            settings("settings.dataHealth")
            val before = "all lists match" in await(20) { "dataCheck.checkNow" in it.tags }
            tap("dataCheck.checkNow")
            val ran = "Checking" in await(5) { "Checking" in it }
            await(60) { "Checking" !in it }
            expect("all lists match", 60)
            if (before && !ran) remark("the page said that all lists match before Check now was tapped too, and it was not seen checking")
            shot("data health")
            val said = seen().texts.filter { "Data check" in it || "lists match" in it }
            settings("settings.building2Fill")
            whole("switch organisation")
            back()
            if ("settings.page" !in await(10) { "settings.page" in it.tags }.tags) fault("Back from Switch organisation does not end on Settings")
            settings("settings.deleteMyAccount")
            whole("delete my account")
            back()
            if ("settings.page" !in await(10) { "settings.page" in it.tags }.tags) fault("Back from Delete my account does not end on Settings")
            "$said; both pages opened and closed"
        }
        for (row in MORE) step("48 More, $row", "More, $row") {
            home()
            open("tab.more")
            open("menu.$row")
            val s = whole("more $row")
            s.texts.take(8).joinToString(", ")
        }
        byHand("57 to 60, 64 to 70", "An older and a cheap phone, and the shrunk build", "Needs those phones: the virtual one is a fast Android 16")
    }

    /** The expiry stored on the subcontractor's insurance document [id]. */
    private fun storedExpiry(id: String): String {
        val insurance = (WalkStore.read("subcontractors/SUB-1")?.get("documents") as? JsonObject)?.get("insurance") as? JsonArray
        return insurance.orEmpty().map { it as JsonObject }.singleOrNull { it.said("id") == id }.said("expiresOn")
    }

    private fun settings(row: String) {
        home()
        listOf("tab.more", "menu.settings", row).forEach(::open)
    }

    private fun theHub(row: String) {
        settings("settings.building2Fill2")
        open("organisationSettingsHub.$row")
        await(20) { !it.loading }
    }

    private companion object {
        /** The cut-off as the company's document has it: the hour, then the minutes. */
        val CUT_OFF = Regex("\"materialCutOffHour\":\"?(\\d+)\"?,\"materialCutOffMinute\":\"?(\\d+)")
        val ROW = Regex("firm\\.documents\\.row\\.[^.]+")
        const val DAY = "subdocs.editExpiry.expiry.day.calendar.day."
        val MORE = listOf(
            "projects", "smallWorks", "operatives", "managers", "clients", "annualLeave", "siteMap", "siteAudit", "timesheets", "qualifications", "jobTypes", "wholesalers",
            "materialCatalogue", "subcontractors", "addUser", "manageUsers", "settings", "help",
        )
    }
}
