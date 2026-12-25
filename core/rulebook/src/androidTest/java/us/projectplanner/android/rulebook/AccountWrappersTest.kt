package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wrappers of AccountRules.kt that the earlier tests do not call (Settings hub, My Profile, My notifications and the
 * notifications inbox), against the real packed rulebook. Every expected value is what node answered for the same input
 * against `canonical-business.js`. Inputs are shaped as `AccountData`, `PayData`, `DataHealthData` and `PushTapResolver`
 * build them: moments as ISO-8601 UTC or epoch ms where iOS sends ms, days in the organisation's zone.
 */
@RunWith(AndroidJUnit4::class)
class AccountWrappersTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private fun role(level: String) =
        """{"isSuperAdmin":false,"isAdmin":${level == "admin"},"isManager":${level == "manager"},"isOperativeMode":${level == "operative"}}"""

    // MARK: - Settings hub

    @Test fun thePayePaydayBannerShowsOnlyWhileNoPaydayIsSet() = runTest {
        assertEquals(
            Answered(
                "No PAYE payday is set. Set it in Settings → Payment runs and timesheets so PAYE overtime, price work and " +
                    "expenses can use payruns.",
            ),
            engine.payePaydayBanner(objOf("""{"invoicing":{}}"""), loaded = true, viewerIsAdmin = true),
        )
        // No organisation document counts as no payday; a non-admin is told to ask an admin.
        assertEquals(Answered("Ask an admin to set the PAYE payday"), engine.payePaydayBanner(null, loaded = true, viewerIsAdmin = false))
        assertEquals(Answered<String>(null), engine.payePaydayBanner(objOf("""{"invoicing":{"payePayday":25}}"""), loaded = true, viewerIsAdmin = true))
        // Not loaded yet: no banner, so it never flashes.
        assertEquals(Answered<String>(null), engine.payePaydayBanner(objOf("{}"), loaded = false, viewerIsAdmin = true))
    }

    /** P43: the Settings header (iOS `SettingsView` header). Expected values are node's answers at rulebook 1.125.0. */
    @Test fun theSettingsHeaderIsOneRulebookAnswer() = runTest {
        assertEquals(
            SettingsHeaderText("Sam Jones", "Acme Ltd", "Admin", "SJ"),
            engine.settingsHeaderText("Sam", "Jones", "sam@x.com", "Acme Ltd", level = "admin", isSuperAdmin = false),
        )
        // No name: the email before "@" capitalised; no company: "No organisation linked".
        assertEquals(
            SettingsHeaderText("Jo.smith", "No organisation linked", "Manager", "JO"),
            engine.settingsHeaderText("", "", "jo.smith@x.com", "", level = "manager", isSuperAdmin = false),
        )
        // Neither: "Account"; a single word gives its first two letters.
        assertEquals(
            SettingsHeaderText("Account", "No organisation linked", "Operative", "AC"),
            engine.settingsHeaderText(null, null, null, "  ", level = "operative", isSuperAdmin = false),
        )
        // The platform owner is "Admin" whatever the level; a level the rule does not know has no badge.
        assertEquals("Admin", engine.settingsHeaderText("Ana", "", null, "Acme", level = "member", isSuperAdmin = true)?.roleBadge)
        assertEquals(SettingsHeaderText("Ana", "Acme", null, "AN"), engine.settingsHeaderText("Ana", "", null, "Acme", level = "member", isSuperAdmin = false))
    }

    @Test fun theDataCheckPanelSwitchIsReadFromThePlatformConfig() = runTest {
        assertEquals(true, engine.dataCheckPanelEnabled(objOf("""{"dataCheckPanel":true}"""), "org-1"))
        assertEquals(true, engine.dataCheckPanelEnabled(objOf("""{"dataCheckPanel":false,"dataCheckPanelOrganizationIds":["org-1"]}"""), "org-1"))
        assertEquals(false, engine.dataCheckPanelEnabled(objOf("""{"dataCheckPanelOrganizationIds":["org-2"]}"""), "org-1"))
        assertEquals(false, engine.dataCheckPanelEnabled(null, "org-1"))

        assertEquals(true, engine.dataCheckPanelVisible(viewerIsAdmin = true, enabled = true))
        assertEquals(false, engine.dataCheckPanelVisible(viewerIsAdmin = true, enabled = false))
        assertEquals(false, engine.dataCheckPanelVisible(viewerIsAdmin = false, enabled = true))
    }

    // MARK: - My Profile

    @Test fun storedRatesKeepOnlyTheBasisRate() = runTest {
        assertEquals(
            objOf("""{"payBasis":"day","dayRate":180,"hourlyRate":null}"""),
            engine.readStoredRates(objOf("""{"id":"sam","payBasis":"day","dayRate":180,"hourlyRate":22.5}""")),
        )
        assertEquals(
            objOf("""{"payBasis":"hourly","dayRate":null,"hourlyRate":22.5}"""),
            engine.readStoredRates(objOf("""{"payBasis":"hourly","dayRate":180,"hourlyRate":22.5}""")),
        )
        // A day rate with no basis reads as a day rate; nothing stored reads as unset.
        assertEquals(objOf("""{"payBasis":"day","dayRate":150,"hourlyRate":null}"""), engine.readStoredRates(objOf("""{"dayRate":150}""")))
        assertEquals(objOf("""{"payBasis":null,"dayRate":null,"hourlyRate":null}"""), engine.readStoredRates(objOf("{}")))
    }

    @Test fun moneyIsWrittenInTheOrganisationsCurrency() = runTest {
        assertEquals("£1,234.50", engine.formatMoney(1234.5, "GBP"))
        assertEquals("€0.00", engine.formatMoney(-0.004, "EUR"))
        assertEquals("-$20.00", engine.formatMoney(-20.0, "USD"))
        // A code the rulebook does not list is the first option (pounds). The wrapper takes no null code (known issue
        // #124): every caller passes the organisation's, as iOS `OrgMoney.format` falls back to it.
        assertEquals("£1,500.00", engine.formatMoney(1500.0, "ZAR"))

        assertEquals(objOf("""{"code":"EUR","title":"Euro","symbol":"€"}"""), engine.currencyOption("eur"))
        assertEquals(objOf("""{"code":"GBP","title":"British pound","symbol":"£"}"""), engine.currencyOption(null))
        assertEquals(objOf("""{"code":"GBP","title":"British pound","symbol":"£"}"""), engine.currencyOption("XYZ"))
    }

    /**
     * Known issue #124: the single `formatMoney` sends `{ decimals: 2 }` as `formatMoneyEach` and iOS `OrgMoney.format`
     * do, so both give the same text for every amount and code (1.122.2's default is 2 decimals, so nothing changes on
     * screen). Node gave the same text with and without `{ decimals: 2 }` for 34,357 amount and code pairs.
     */
    @Test fun theSingleAndTheListMoneyWrappersWriteTheSameText() = runTest {
        val amounts = listOf(0.0, -0.0, 1250.0, 1234.5, -0.004, -0.005, 0.005, 1.005, 2.675, -1234.5, 123456789.987)
        for (code in listOf("GBP", "EUR", "USD", "ZAR", "gbp")) {
            assertEquals(amounts.map { engine.formatMoney(it, code) }, engine.formatMoneyEach(amounts, code))
        }
        assertEquals("£1,250.00", engine.formatMoney(1250.0, "GBP"))
        assertEquals("€1,250.00", engine.formatMoney(1250.0, "EUR"))
    }

    @Test fun theEmploymentTypeChangesOnTheOrganisationDay() = runTest {
        val user = objOf(
            """{"employmentType":"paye","employmentTypeTransitionFrom":"self_employed","employmentTypeEffectiveAt":"2026-12-01T00:00:00.000Z"}""",
        )
        // 23:30 UTC on 30 Nov is still 30 Nov in London (before the change) but 1 Dec in Berlin.
        assertEquals("self_employed", engine.employmentTypeOnDay(user, "2026-11-30T23:30:00.000Z", zone))
        assertEquals("paye", engine.employmentTypeOnDay(user, "2026-11-30T23:30:00.000Z", "Europe/Berlin"))
        assertEquals("paye", engine.employmentTypeOnDay(user, "2026-12-05T10:00:00.000Z", zone))
        val none = """{"employmentTypeTransitionFrom":null,"employmentTypeEffectiveAt":null"""
        assertEquals("self_employed", engine.employmentTypeOnDay(objOf("""$none,"employmentType":"self_employed"}"""), "2026-12-05T10:00:00.000Z", zone))
        assertEquals("self_employed", engine.employmentTypeOnDay(objOf("""$none,"employmentType":null}"""), "2026-12-05T10:00:00.000Z", zone))

        assertEquals(objOf("""{"paye":"PAYE","selfEmployed":"Self-employed"}"""), engine.employmentLabels())
    }

    @Test fun onlyThePersonAndAdminsSeeTaxIds() = runTest {
        assertEquals(true, engine.canViewSensitiveProfile("sam", "sam", objOf(role("operative"))))
        assertEquals(false, engine.canViewSensitiveProfile("boss", "sam", objOf(role("manager"))))
        assertEquals(true, engine.canViewSensitiveProfile("ad", "sam", objOf(role("admin"))))
        assertEquals(
            false,
            engine.canViewSensitiveProfile("ad", "sam", objOf("""{"isSuperAdmin":true,"isAdmin":true,"isManager":false,"isOperativeMode":true}""")),
        )

        assertEquals("users/sam/private/taxIds", engine.sensitiveProfileDocPath("sam"))
        assertEquals("users/sam/private/taxIds", engine.sensitiveProfileDocPath("  sam "))
        assertEquals("Include UTR and VAT number", engine.sensitiveExportOptionLabel())
    }

    @Test fun taxIdsComeFromThePrivateDocumentThenTheOldUserFields() = runTest {
        assertEquals(
            objOf("""{"utrNumber":"12345 67890","vatNumber":"","source":"private"}"""),
            engine.resolveSensitiveProfile(objOf("""{"utrNumber":" 12345 67890 ","vatNumber":null}"""), objOf("""{"utrNumber":"999"}""")),
        )
        assertEquals(
            objOf("""{"utrNumber":"","vatNumber":"GB123456789","source":"legacy"}"""),
            engine.resolveSensitiveProfile(null, objOf("""{"vatNumber":"GB123456789"}""")),
        )
        assertEquals(objOf("""{"utrNumber":"","vatNumber":"","source":"none"}"""), engine.resolveSensitiveProfile(null, objOf("{}")))

        assertEquals("•••• 7890", engine.maskSensitiveValue("12345 67890"))
        assertEquals("••••", engine.maskSensitiveValue("123"))
        assertEquals("", engine.maskSensitiveValue("  "))
    }

    @Test fun thePayProfileIsLaidOverThePerson() = runTest {
        assertEquals("organizations/org-1/payProfiles/sam", engine.payProfilePath("org-1", "sam"))
        assertEquals("organizations/org-1/payProfiles/sam", engine.payProfilePath(" org-1 ", " sam "))
        assertEquals(
            objOf("""{"id":"sam","firstName":"Sam","payBasis":"day","dayRate":180,"hourlyRate":null}"""),
            engine.overlayPayProfile(
                objOf("""{"id":"sam","firstName":"Sam","payBasis":"day","dayRate":150}"""),
                objOf("""{"subjectId":"sam","fields":{"dayRate":180,"hourlyRate":null}}"""),
            ),
        )
        // No profile: the person as stored.
        assertEquals(objOf("""{"id":"sam","dayRate":150}"""), engine.overlayPayProfile(objOf("""{"id":"sam","dayRate":150}"""), null))
    }

    @Test fun theListOverlayGivesWhatTheSingleOneGives() = runTest {
        val sam = objOf("""{"id":"sam","firstName":"Sam","payBasis":"day","dayRate":150}""")
        val una = objOf("""{"id":"una","employmentType":"self_employed"}""")
        val profile = objOf("""{"subjectId":"sam","fields":{"dayRate":180,"hourlyRate":null}}""")
        val pairs = listOf(sam to profile, una to null)
        val list = engine.overlayPayProfiles(pairs)
        assertEquals(pairs.map { (p, f) -> engine.overlayPayProfile(p, f) }, list)
        assertEquals(objOf("""{"id":"sam","firstName":"Sam","payBasis":"day","dayRate":180,"hourlyRate":null}"""), answered(list)[0])
        assertEquals(una, answered(list)[1])
        assertEquals(emptyList<JsonObject>(), engine.overlayPayProfiles(emptyList()))
        // 260 pairs cross a trip and still come back in order.
        val many = (0 until 260).map { objOf("""{"id":"p$it"}""") to objOf("""{"subjectId":"p$it","fields":{"dayRate":$it}}""") }
        assertEquals((0 until 260).map { objOf("""{"id":"p$it","dayRate":$it}""") }, engine.overlayPayProfiles(many))
    }

    // MARK: - My notifications

    private fun audience(level: String, projects: Boolean, smallWorks: Boolean, materials: Boolean) = objOf(
        """{"role":${role(level)},"catalogue":{"projects":$projects,"smallWorks":$smallWorks},"canManageMaterials":$materials}""",
    )

    @Test fun eachPersonSeesTheirOwnToggles() = runTest {
        assertEquals(
            listOf(
                "materialOrderCutOff", "annualLeaveRequested", "annualLeaveDecision", "bookingClashes", "materialOrderPlaced", "bookedOntoJob",
                "tasksAssignedOrCompleted", "toolboxTalkIssued", "timesheetSignOff", "qualificationExpiry", "lineManagerPeerUpdates",
                "timesheetSubmissionReminder", "variations", "companyActivity", "overtime", "bookingCancelled",
            ),
            engine.visibleNotificationPreferenceKeys(audience("admin", projects = true, smallWorks = true, materials = true)),
        )
        assertEquals(
            listOf(
                "materialOrderCutOff", "annualLeaveDecision", "bookedOntoJob", "tasksAssignedOrCompleted", "toolboxTalkIssued",
                "qualificationExpiry", "timesheetSubmissionReminder", "overtime",
            ),
            engine.visibleNotificationPreferenceKeys(audience("operative", projects = true, smallWorks = false, materials = false)),
        )
        // A manager who cannot manage materials loses "Material order placed" (and has no company activity).
        // 1.138.0: admins and managers have "Booking cancelled"; operatives never do (RULEBOOK §13).
        assertEquals(
            listOf(
                "materialOrderCutOff", "annualLeaveRequested", "annualLeaveDecision", "bookingClashes", "bookedOntoJob", "tasksAssignedOrCompleted",
                "toolboxTalkIssued", "timesheetSignOff", "qualificationExpiry", "lineManagerPeerUpdates", "timesheetSubmissionReminder",
                "variations", "overtime", "bookingCancelled",
            ),
            engine.visibleNotificationPreferenceKeys(audience("manager", projects = true, smallWorks = true, materials = false)),
        )
    }

    @Test fun eachToggleHasTheRulebooksWords() = runTest {
        assertEquals(
            objOf("""{"label":"You've been booked","description":"When you are booked onto a job."}"""),
            engine.notificationPreferenceCopy("bookedOntoJob", audience("operative", projects = true, smallWorks = false, materials = false)),
        )
        assertEquals(
            objOf("""{"label":"New project created","description":"When a project is added."}"""),
            engine.notificationPreferenceCopy("projectCreated", audience("admin", projects = true, smallWorks = true, materials = true)),
        )
        assertEquals(
            objOf("""{"label":"Material order cut-off","description":"Daily reminder at the time set in organisation settings."}"""),
            engine.notificationPreferenceCopy("materialOrderCutOff", audience("admin", projects = true, smallWorks = true, materials = true)),
        )
    }

    @Test fun storedTogglesAreReadOverTheDefaults() = runTest {
        val allOn = listOf(
            "materialOrderCutOff", "annualLeaveRequested", "annualLeaveDecision", "projectCreated", "smallWorksCreated", "bookingClashes",
            "materialOrderPlaced", "bookedOntoJob", "operativeCreated", "managerCreated", "clientCreated", "warningDismissed",
            "tasksAssignedOrCompleted", "toolboxTalkIssued", "timesheetSignOff", "qualificationExpiry", "lineManagerPeerUpdates",
            "timesheetSubmissionReminder", "variations", "companyActivity", "overtime", "bookingCancelled",
        ).associateWith { JsonPrimitive(true) }
        // An unknown key is dropped; "yes" reads as on.
        assertEquals(
            JsonObject(allOn + ("bookedOntoJob" to JsonPrimitive(false))),
            engine.parseUserNotificationPreferences(objOf("""{"bookedOntoJob":false,"projectCreated":"yes","someUnknown":true}""")),
        )
        // Never saved: every toggle on.
        assertEquals(JsonObject(allOn), engine.parseUserNotificationPreferences(null))
    }

    // MARK: - Notifications inbox

    @Test fun notificationsAreReadAndRowsWithoutATypeLeftOut() = runTest {
        val full = objOf(
            """{"type":"booked_onto_job","title":"Booked","message":"You are booked on High St","detail":"Mon 14 Dec","userId":"sam",
                "actorUserId":"boss","relatedId":"job-1","dayKey":"2026-12-14","catalogue":"projects","isRead":true,
                "readAt":{"seconds":1796760000,"nanoseconds":0},"createdAt":{"seconds":1796673600,"nanoseconds":500000000},
                "organizationId":"org-2","deepLinkUserId":"sam"}""",
        )
        assertEquals(
            objsOf(
                """[{"id":"n1","organizationId":"org-2","type":"booked_onto_job","known":true,"title":"Booked","message":"You are booked on High St",
                     "detail":"Mon 14 Dec","userId":"sam","actorUserId":"boss","relatedId":"job-1","isRead":true,"readAtMs":1796760000000,
                     "createdAtMs":1796673600500,"requiresPermission":null,"deepLinkUserId":"sam","deepLinkWeekStartMs":null,"dayKey":"2026-12-14",
                     "catalogue":"projects","destination":null},
                    {"id":"n2","organizationId":"org-1","type":"booking_clash","known":true,"title":"","message":"","detail":null,"userId":null,
                     "actorUserId":null,"relatedId":"2026-12-09","isRead":false,"readAtMs":null,"createdAtMs":null,"requiresPermission":null,
                     "deepLinkUserId":null,"deepLinkWeekStartMs":null,"dayKey":"2026-12-09","catalogue":null,"destination":null}]""",
            ),
            // n2: only a type, its day from the related id and the open organisation; n3 and n4 have no type and are left out.
            engine.parseNotifications(
                listOf(
                    StoredDocument("n1", full),
                    StoredDocument("n2", objOf("""{"type":"booking_clash","relatedId":"2026-12-09"}""")),
                    StoredDocument("n3", objOf("""{"title":"x"}""")),
                    StoredDocument("n4", objOf("{}")),
                ),
                zone,
                "org-1",
            ),
        )
    }

    @Test fun theInboxListsThePersonsRowsThatAreDue() = runTest {
        val now = 1797076800000L // 12 Dec 2026 12:00 UTC
        val ids = listOf("sam", "SAM-OLD")
        fun row(userId: String, createdAtMs: Long?, type: String?) = JsonObject(mapOf(
            "id" to JsonPrimitive("n"),
            "userId" to JsonPrimitive(userId),
            "createdAtMs" to (createdAtMs?.let { JsonPrimitive(it) } ?: JsonNull),
            "type" to (type?.let(::JsonPrimitive) ?: JsonNull),
        ))
        assertEquals(true, engine.inboxNotificationVisibleToUser(row("sam", now - 1000, "booked_onto_job"), ids, now))
        // Ids match without case.
        assertEquals(true, engine.inboxNotificationVisibleToUser(row("sam-old", now - 1000, "booked_onto_job"), ids, now))
        assertEquals(false, engine.inboxNotificationVisibleToUser(row("kim", now - 1000, "booked_onto_job"), ids, now))
        assertEquals(true, engine.inboxNotificationVisibleToUser(row("sam", null, null), ids, now))
        // A minute ahead: a scheduled reminder waits, any other row is within the clock skew.
        assertEquals(false, engine.inboxNotificationVisibleToUser(row("sam", now + 60_000, "deadline_reminder"), ids, now))
        assertEquals(true, engine.inboxNotificationVisibleToUser(row("sam", now + 60_000, "booked_onto_job"), ids, now))
        assertEquals(false, engine.inboxNotificationVisibleToUser(row("sam", now + 3_600_000, "booked_onto_job"), ids, now))
    }

    /**
     * Known issue #120 (fixed): the inbox is kept and ordered in the script in one trip, as iOS
     * `CanonicalBusinessEngine.visibleSortedInboxNotifications` (`rows.filter(inboxNotificationVisibleToUser)
     * .sort(compareInboxNotificationsByCreatedAt)`): newest first, no time last, equal times in the order stored, Kim's
     * row and tomorrow's reminder left out. `inboxOrderKey` is gone. Expected from node, 1.122.2.
     */
    @Test fun theInboxIsKeptAndSortedNewestFirstInTheScript() = runTest {
        val now = 1797076800000L // 12 Dec 2026 12:00 UTC
        val ids = listOf("sam", "SAM-OLD")
        fun row(id: String, userId: String, createdAtMs: Long?, type: String = "booked_onto_job") = JsonObject(mapOf(
            "id" to JsonPrimitive(id),
            "userId" to JsonPrimitive(userId),
            "createdAtMs" to (createdAtMs?.let { JsonPrimitive(it) } ?: JsonNull),
            "type" to JsonPrimitive(type),
        ))
        val rows = listOf(
            row("a", "sam", now - 86_400_000),
            row("b", "kim", now - 1000),
            row("c", "sam", null),
            row("d", "sam-old", now - 1000),
            row("e", "sam", now + 60_000, "deadline_reminder"),
            row("f", "sam", now - 86_400_000),
        )
        val sorted = answered(engine.visibleSortedInboxNotifications(rows, ids, now))
        assertEquals(listOf("d", "a", "f", "c"), sorted.map { (it["id"] as JsonPrimitive).content })
        // The rows come back as given.
        assertEquals(rows[3], sorted.first())
        assertEquals(emptyList<JsonObject>(), engine.visibleSortedInboxNotifications(emptyList(), ids, now))
    }

    /** [RuleCall.sortWith] on the real engine: a list that is not a list, or a comparator the pack lacks, is no answer. */
    @Test fun aSortTheScriptCannotDoIsNoAnswer() = runTest {
        val list = JsonArray(listOf(JsonObject(mapOf("createdAt" to JsonPrimitive(1)))))
        val answers = engine.batch(listOf(
            RuleCall("compareInboxNotificationsByCreatedAt", JsonArray(listOf(JsonPrimitive(1))), sortWith = true),
            RuleCall("noSuchComparator", JsonArray(listOf(list)), sortWith = true),
            RuleCall("compareInboxNotificationsByCreatedAt", JsonArray(listOf(list)), sortWith = true),
        ))
        assertTrue(answers[0] is RuleAnswer.NoAnswer)
        assertTrue(answers[1] is RuleAnswer.NoAnswer)
        assertEquals(RuleAnswer.Value(list), answers[2])
    }

    /**
     * [RuleCall.sortWith] when the real comparator throws mid-sort: no answer, never a half-sorted list. A `createdAt`
     * whose `seconds` is `{"valueOf":1,"toString":1}` makes `compareInboxNotificationsByCreatedAt`'s `Number(seconds)`
     * throw ("Cannot convert object to primitive value"). The comparator only runs with two rows or more, so one such row
     * alone comes back as it is.
     */
    @Test fun aComparatorThatThrowsInsideTheSortIsNoAnswer() = runTest {
        val poison = objOf("""{"createdAt":{"seconds":{"valueOf":1,"toString":1}},"at":0}""")
        val fine = objOf("""{"createdAt":{"seconds":5},"at":1}""")
        val answers = engine.batch(listOf(
            RuleCall("compareInboxNotificationsByCreatedAt", JsonArray(listOf(JsonArray(listOf(poison, fine)))), sortWith = true),
            RuleCall("compareInboxNotificationsByCreatedAt", JsonArray(listOf(JsonArray(listOf(fine, poison)))), sortWith = true),
            RuleCall("compareInboxNotificationsByCreatedAt", JsonArray(listOf(JsonArray(listOf(poison)))), sortWith = true),
        ))
        val first = answers[0] as RuleAnswer.NoAnswer
        assertTrue(first.reason, first.reason.contains("compareInboxNotificationsByCreatedAt threw"))
        assertTrue(answers[1] is RuleAnswer.NoAnswer)
        assertEquals(RuleAnswer.Value(JsonArray(listOf(poison))), answers[2])
    }

    @Test fun aNotificationOpensTheRulebooksDestination() = runTest {
        assertEquals(
            objOf("""{"kind":"mySchedule","dayKey":"2026-12-14"}"""),
            engine.notificationDestination(
                objOf("""{"type":"booked_onto_job","relatedId":"job-1","dayKey":"2026-12-14","catalogue":"projects","userId":"sam"}"""),
                "operative",
            ),
        )
        assertEquals(
            objOf("""{"kind":"smallWorksScheduling","relatedId":"job-1","dayKey":"2026-12-09"}"""),
            engine.notificationDestination(
                objOf("""{"type":"booking_clash","relatedId":"job-1","dayKey":"2026-12-09","catalogue":"smallWorks","userId":"boss"}"""),
                "manager",
            ),
        )
        // The day comes from the related id when no day is stored.
        assertEquals(
            objOf("""{"kind":"dailyOverviewDay","dayKey":"2026-12-09"}"""),
            engine.notificationDestination(objOf("""{"type":"booking_clash","relatedId":"2026-12-09","userId":"ad"}"""), "admin"),
        )
        assertEquals(
            objOf("""{"kind":"annualLeavePending","relatedId":"h1"}"""),
            engine.notificationDestination(objOf("""{"type":"holiday_request_submitted","relatedId":"h1","userId":"boss"}"""), "manager"),
        )
        assertEquals(objOf("""{"kind":"notifications"}"""), engine.notificationDestination(objOf("""{"type":"something_new","userId":"sam"}"""), "operative"))
    }

    /** A "Line manager update" about a timesheet opens the sheet of the person it names, not of the line manager it was sent to. */
    @Test fun aLineManagersNoticeOpensTheSheetItNames() = runTest {
        assertEquals(
            objOf("""{"kind":"timesheetTeamSigned","userId":"sam"}"""),
            engine.notificationDestination(objOf("""{"type":"line_manager_peer_update","userId":"mia","deepLinkUserId":"sam"}"""), "manager"),
        )
    }

    /**
     * 1.182.0 (P830, known issue #1320): who a notice was sent to is never the person it is about. One that names a holiday
     * opens Annual leave, one that names nobody the list, whatever the row's `userId`: the contract's answers.
     */
    @Test fun whoANoticeWasSentToIsNotWhoItIsAbout() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.text("function") == "notificationDestination" && it.text("name").orEmpty().startsWith("P830") }
        assertTrue("${samples.size}", samples.size >= 6)
        for (sample in samples) {
            val input = sample.getValue("args").jsonArray.single().jsonObject
            val row = JsonObject(input - "role" + ("userId" to JsonPrimitive("mia")))
            assertEquals(sample.text("name"), sample["expected"], engine.notificationDestination(row, input.text("role")!!))
        }
        assertEquals(
            objOf("""{"kind":"timesheetTeamAwaiting"}"""),
            engine.notificationDestination(objOf("""{"type":"timesheet_pending_manager_signoff","userId":"mia"}"""), "manager"),
        )
        // An overtime request that names nobody: the inbox, not the reader's own overtime.
        assertEquals(
            objOf("""{"kind":"notifications"}"""),
            engine.notificationDestination(objOf("""{"type":"overtime_request_submitted","userId":"mia"}"""), "manager"),
        )
    }
}
