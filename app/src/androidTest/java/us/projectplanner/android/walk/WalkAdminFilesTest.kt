package us.projectplanner.android.walk

import android.content.ClipboardManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/** Steps 38 to 43 of docs/release/PHONE_WALKTHROUGH.md: the admin's site work, with the phone's camera, files and share list. */
@RunWith(AndroidJUnit4::class)
class WalkAdminFilesTest : WalkHands() {
    @Test fun steps() = part("part-4-admin-site-work", WalkSeed.ADMIN) {
        signIn(WalkSeed.ADMIN)
        step("38", "Site audit, New site audit: the project, an item with a photo, Preview, Submit, Share PDF, Open audit") {
            home()
            open("home.row.staff-audit")
            tap("siteAudit.new")
            tap("siteAuditCreate.job")
            tap("siteAuditJob.row.${WalkSeed.PROJECT}")
            shot("site audit, the job")
            tap("siteAuditCreate.next")
            tap("siteAuditItems.add")
            takePhoto("siteAuditItem.addPhoto", "site audit, the camera")
            if ("siteAuditItem.photo" !in await(30) { "siteAuditItem.photo" in it.tags }.tags) fault("The photo is not on the item")
            type("siteAuditItem.field.title", "Loose cable")
            type("siteAuditItem.field.location", "Riser 2")
            shot("site audit, the item")
            tap("siteAuditItem.save")
            tap("siteAuditItems.preview")
            whole("site audit, the preview")
            val since = now()
            tap("siteAuditPreview.submit")
            if (!expect("Audit submitted", 60)) throw NotThere("Not submitted: ${seen().texts.takeLast(12)}")
            await(60) { "siteAuditSubmitted.pdf.size" in it.tags }
            val done = whole("audit submitted")
            if ("siteAuditSubmitted.pdf" !in done.tags || done.texts.none(FILE_SIZE::containsMatchIn)) fault("The PDF's name and size do not show")
            val shared = shareOpens("siteAuditSubmitted.share", "sharing the audit's PDF")
            val pdf = pdf(made(".pdf", since), "site audit")
            val stored = awaitStored("the audit with its photo", 60, ::audits) { all -> all.any { "Loose cable" in it && "http" in it } }
            await(60) { "siteAuditSubmitted.open" in it.tags }
            open("siteAuditSubmitted.open")
            val page = whole("the submitted audit")
            if ("Loose cable" !in page) fault("Open audit does not show the item")
            if ((page + await(30) { s -> s.tags.any(AUDIT_PHOTO::matches) }).tags.none(AUDIT_PHOTO::matches)) fault("Open audit does not show the item's photo")
            "${done.texts.take(10).joinToString(" · ")}. PDF: $pdf; share list $shared. ${stored.size} audits stored"
        }
        step("39", "Site audit, Personal, Create, Take photo, Save audit, open it, Share PDF") {
            home()
            open("home.row.staff-audit")
            open("siteAudit.personal")
            tap("personalAudits.create")
            type("personalAuditCreate.jobNumber", "J-100")
            type("personalAuditCreate.jobName", "Harbour Street")
            type("personalAuditCreate.customTitle", "My own snags")
            takePhoto("personalAuditCreate.takePhoto", "personal audit, the camera")
            // "Each photo needs a title before the audit can be saved."
            type(tagLike("personalAuditCreate\\.photo\\.[^.]+\\.title", 30), "Scratched door")
            whole("personal audit, the form")
            tap("personalAuditCreate.save")
            val left = await(60) { "personalAuditCreate.page" !in it.tags }
            if ("personalAuditCreate.page" in left.tags) fault("The form stayed open: ${left.texts.takeLast(6)}")
            await(30) { s -> s.tags.any { it.startsWith("personalAudits.row.") } }
            shot("personal audits")
            open(tagLike("personalAudits\\.row\\.[^.]+"))
            val page = whole("the personal audit")
            if ("My own snags" !in page) fault("The audit's title is not on its page")
            if ((page + await(30) { s -> s.tags.any(OWN_PHOTO::matches) }).tags.none(OWN_PHOTO::matches)) fault("The photo is not on its page")
            val since = now()
            val shared = shareOpens("personalAudit.share", "sharing the personal audit's PDF")
            "PDF: ${pdf(made(".pdf", since), "personal audit")}; share list $shared"
        }
        step("40", "Variations, Add variation with a photo under Evidence, Save, then the export") {
            theJob("Variations")
            tap("variations.add")
            type("variationEditor.heading", "Move the light switch")
            type("variationEditor.description", "The door opens the other way")
            tap("variationEditor.takePhotosOrChooseFiles")
            takePhoto("variationEditor.takePhoto", "variation, the camera")
            await(30) { "variationEditor.evidence.0" in it.tags }
            whole("variation, the form")
            tap(if ("variationEditor.saveVariation" in whole(null).tags) "variationEditor.saveVariation" else "variationEditor.save")
            await(60) { s -> s.tags.any { it.startsWith("variations.row.") } }
            val list = whole("variations")
            if ("Move the light switch" !in list) fault("The new variation is not in the list")
            val stored = awaitStored("the variation with its photo", 60, { WalkStore.all("variations").values.firstOrNull { it.said("heading") == "Move the light switch" } }) { it != null && "http" in it["evidence"].toString() }
            tapWords("Move the light switch")
            await(20) { s -> s.tags.any { it.startsWith("variation.evidence.") } }
            val page = whole("the variation")
            if (page.tags.none { it.startsWith("variation.evidence.") }) fault("The photo is not under Evidence")
            back()
            await(10) { "variations.export" in it.tags }
            val since = now()
            val shared = shareOpens("variations.export", "sharing the variations")
            val cells = excel(made(".xlsx", since), "variations")
            for (words in listOf("Extra lighting", "Move the light switch")) if (cells.none { words in it }) fault("$words is not in the Excel file")
            "Number ${stored.said("voNumber")}. Excel: ${cells.take(30)}; share list $shared"
        }
        step("41", "Materials, Add one item, the paper plane, Send via WhatsApp, Order, Copy message") {
            theJob("Materials")
            tap("materials.add")
            type("materialLine.search", "Copper pipe")
            tap("materialLine.useCustom")
            type("materialLine.category", "Plumbing")
            type("materialLine.quantity", "5")
            shot("add a material")
            tap("materialLine.save")
            await(30) { "materials.page" in it.tags && "Copper pipe" in it }
            whole("materials")
            tap("materials.send")
            whole("the send list")
            // The iPhone asks for somebody to send it to as well (`beginWhatsApp`): the wholesaler's contact.
            tap("materialsSendList.wholesaler.W-1")
            tap("materialsSendList.contact.wc-1")
            shot("the send list, a contact ticked")
            tap("materialsSendList.whatsApp")
            tapWords("Order", inside = "materialsWhatsApp.type")
            val s = whole("the WhatsApp message")
            if ("Copper pipe" !in s) fault("The item is not in the message")
            // This phone has no WhatsApp: the message is copied, as the walkthrough says.
            tap("materialsWhatsApp.copy")
            await(10) { "materialsWhatsApp.hint" in it.tags }
            shot("the message is copied")
            var copied = ""
            instrumentation.runOnMainSync {
                copied = instrumentation.targetContext.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
            }
            if ("Copper pipe" !in copied) fault("The copied message is \"${copied.take(120)}\"")
            "Copied: ${copied.take(300)}"
        }
        step("42", "Material catalogue, Add item, Save and straight after it Cancel; Edit it; Remove from catalogue") {
            home()
            listOf("tab.more", "menu.materialCatalogue").forEach(::open)
            tap("catalogue.addItem")
            type("catalogueEditor.name", "Cable tray 100mm")
            type("catalogueEditor.brand", "Traymaker")
            type("catalogueEditor.code", "CT100")
            tagLike("catalogueEditor\\.chips\\..*").let(::choose)
            await(20) { canBeTapped("catalogueEditor.save") }
            shot("add to the catalogue")
            if (!canBeTapped("catalogueEditor.save")) fault("Save is greyed out although the item has a name")
            tap("catalogueEditor.save")
            // As fast as a finger: usually the page has closed by then.
            val quick = "catalogueEditor.cancel" in seen().tags && runCatching { tap("catalogueEditor.cancel", 1) }.isSuccess
            await(20) { "catalogueEditor.cancel" !in it.tags && "catalogue.addItem" in it.tags }
            val id = awaitStored("the item", read = ::trays) { it.isNotEmpty() }.firstOrNull() ?: throw NotThere("The item was not saved")
            theCatalogueRow(id)
            shot("the catalogue")
            open("catalogue.row.$id")
            whole("the catalogue item")
            tap("catalogueItem.edit")
            type("catalogueEditor.brand", "Traymaker Pro")
            await(20) { canBeTapped("catalogueEditor.save") }
            shot("the catalogue item, being changed")
            tap("catalogueEditor.save")
            val closed = await(40) { "catalogueEditor.save" !in it.tags }
            if ("catalogueEditor.save" in closed.tags) fault("Save did not close the page: ${closed.texts.takeLast(8)}")
            awaitStored("the new brand", read = { WalkStore.read("materialCatalogue/$id") }) { it.said("brand") == "Traymaker Pro" }
            val stored = SystemClock.elapsedRealtime()
            if (!expect("Traymaker Pro")) {
                back()
                theCatalogueRow(id)
                val list = wordsOf("catalogue.row.$id")
                open("catalogue.row.$id")
                fault("Stored, but ${(SystemClock.elapsedRealtime() - stored) / 1000} s later the item's page still had the old brand; the list says \"$list\"; opened again: ${"Traymaker Pro" in await(10) { "Traymaker Pro" in it }}")
            }
            shot("the catalogue item, changed")
            tap("catalogueItem.remove")
            if ("catalogueItem.removeConfirm" !in await(10) { "catalogueItem.removeConfirm" in it.tags }.tags) fault("Removing does not ask first")
            shot("remove from the catalogue")
            tap("catalogueItem.removeConfirm.remove")
            awaitStored("the item's removal", read = ::trays) { it.isEmpty() }
            val gone = await(20) { "catalogue.page" in it.tags && "catalogue.row.$id" !in it.tags }
            whole("the catalogue after it")
            if ("catalogue.row.$id" in gone.tags || "catalogue.row.$id" in whole(null).tags) fault("The removed item is still in the list after 20 s")
            "Saved ${if (quick) "with Cancel pressed straight after" else "before Cancel could be reached"}, changed and removed"
        }
        step("43", "Tasks, the task with files: its PDF opens; press on it for a second, Report a problem with this file, Send report") {
            home()
            open("home.tasks")
            open("tasks.row.T-FILES")
            whole("the task with files")
            tap("task.attachment.file")
            opensAsPdf("the task's PDF")
            await(10) { "task.attachment.file" in it.tags && it.layers == 1 }
            hold("task.attachment.file")
            shot("the file's menu")
            tapWords("Report a problem with this file")
            tap(tagLike("fileReport\\.reason\\.[^.]+"))
            whole("report this file")
            tap("fileReport.send")
            val s = await(30) { "fileReport.sent" in it.tags || "fileReport.failed" in it.tags }
            shot("the report is sent")
            if ("fileReport.sent" !in s.tags || "an admin will review this" !in s) fault("It says ${s.texts.takeLast(6)}")
            s.texts.takeLast(4).joinToString(" · ")
        }
    }

    private fun audits() = WalkStore.all("siteAudits").values.map { it.toString() }
    private fun trays() = WalkStore.all("materialCatalogue").filterValues { it.said("name") == "Cable tray 100mm" && it.said("isDeleted") != "true" }.keys

    private fun theCatalogueRow(id: String) {
        // A category's items show once its heading is open.
        val shows = { s: Seen -> "catalogue.row.$id" in s.tags }
        if (shows(await(10, shows)) || shows(whole(null))) return
        whole(null).tags.filter { it.startsWith("catalogue.group.") }.forEach { if (!shows(whole(null))) tap(it) }
    }

    private fun theJob(tile: String) {
        home()
        open("tab.projects")
        tap("projects.filter.all")
        open("projects.row.${WalkSeed.PROJECT}")
        open("job.tile.$tile")
    }

    private companion object {
        val FILE_SIZE = Regex("\\d ?(KB|MB)")

        /** The photo itself, drawn: until it has come there are other tags in its place. */
        val AUDIT_PHOTO = Regex("siteAuditDetail\\.item\\.[^.]+\\.photo\\.image")
        val OWN_PHOTO = Regex("personalAudit\\.item\\.[^.]+\\.photo")
    }
}
