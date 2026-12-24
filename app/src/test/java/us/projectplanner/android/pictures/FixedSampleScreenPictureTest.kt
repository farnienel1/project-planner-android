package us.projectplanner.android.pictures

import android.app.Application
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import kotlinx.serialization.json.JsonObject
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import us.projectplanner.android.data.AddUserContext
import us.projectplanner.android.data.ClientInput
import us.projectplanner.android.data.CompanyDetailsView
import us.projectplanner.android.data.CompanyDraft
import us.projectplanner.android.data.CurrencyView
import us.projectplanner.android.data.CutOffDraft
import us.projectplanner.android.data.CutOffView
import us.projectplanner.android.data.LeaveDefaults
import us.projectplanner.android.data.LeaveDefaultsView
import us.projectplanner.android.data.OrgSettingsEditBase
import us.projectplanner.android.data.OrganisationSettings
import us.projectplanner.android.data.PayRunsView
import us.projectplanner.android.data.ScheduleOptionsDraft
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.VariationJob
import us.projectplanner.android.data.VariationTracker
import us.projectplanner.android.data.VariationTrackerBase
import us.projectplanner.android.data.VariationTrackerLabels
import us.projectplanner.android.data.VariationTrackerRow
import us.projectplanner.android.data.VariationsPage
import us.projectplanner.android.data.WarningsView
import us.projectplanner.android.data.WeekendCoverView
import us.projectplanner.android.data.WorkingHoursView
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.DuplicateNameWords
import us.projectplanner.android.rulebook.GhostWords
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.ui.auth.PasswordResetContent
import us.projectplanner.android.ui.auth.ResetUi
import us.projectplanner.android.ui.auth.SignInContent
import us.projectplanner.android.ui.auth.SignInUi
import us.projectplanner.android.ui.clients.AddJobTypeContent
import us.projectplanner.android.ui.clients.ClientEditorContent
import us.projectplanner.android.ui.clients.ClientEditorUi
import us.projectplanner.android.ui.clients.ClientUi
import us.projectplanner.android.ui.clients.ClientsContent
import us.projectplanner.android.ui.clients.JobTypesContent
import us.projectplanner.android.ui.clients.JobTypesEditUi
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.help.HelpContent
import us.projectplanner.android.ui.help.HelpTopic
import us.projectplanner.android.ui.help.HelpTopicContent
import us.projectplanner.android.ui.help.PrivacyTermsScreen
import us.projectplanner.android.ui.legal.LegalDocument
import us.projectplanner.android.ui.legal.LegalPack
import us.projectplanner.android.ui.legal.LegalSection
import us.projectplanner.android.ui.orgsettings.OrgEditActions
import us.projectplanner.android.ui.orgsettings.OrgEditState
import us.projectplanner.android.ui.orgsettings.OrgSection
import us.projectplanner.android.ui.orgsettings.OrgSettingsEditContent
import us.projectplanner.android.ui.people.AddUserContent
import us.projectplanner.android.ui.people.AddUserForm
import us.projectplanner.android.ui.people.AddUserUi
import us.projectplanner.android.ui.people.NoAddUserActions
import us.projectplanner.android.ui.settings.AppearanceContent
import us.projectplanner.android.ui.settings.ChangePasswordContent
import us.projectplanner.android.ui.settings.PasswordForm
import us.projectplanner.android.ui.settings.ThemeChoice
import us.projectplanner.android.ui.site.VariationTrackerCalls
import us.projectplanner.android.ui.site.VariationTrackerContent
import java.util.Locale
import java.util.TimeZone

/**
 * The iPhone's picture tests (iOS `FixedSampleScreenSnapshotTests`), here with Android's own pages and made-up samples:
 * each is compared with its stored picture in light mode, dark mode and the largest text (docs/PICTURE_TESTS.md).
 *
 * Three of the iPhone's 17 have no page on Android, and none is made up here: "Choose Mode" and "General", which the
 * iPhone itself no longer opens (its Appearance and Schedule options pages took over, and both are below), and "New
 * Manager", which Android leaves out on purpose (known issue #781).
 *
 * The rulebook's words in a sample are stand-ins, as in the screen tests; nothing here decides a rule.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PICTURE_PHONE, application = Application::class, shadows = [ShadowNoFirebase::class])
class FixedSampleScreenPictureTest {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val pictures by lazy { ScreenPictures(rule) }

    // MARK: The pages

    @Test fun signIn() = pictures.check(PictureScreen.SignIn, signIn)

    private val signIn = @Composable { SignInContent(SignInUi(), onEmail = {}, onPassword = {}, onSignIn = {}, onForgotPassword = {}) }

    @Test fun resetPassword() = pictures.check(PictureScreen.ResetPassword) {
        PasswordResetContent(ResetUi(), "planner@example.com", onEmailChange = {}, onSend = {}, onClose = {})
    }

    @Test fun changePassword() = pictures.check(PictureScreen.ChangePassword) {
        ChangePasswordContent("Sign-in & password", PasswordForm(), blocked = null, onBack = {})
    }

    @Test fun helpAndSupport() = pictures.check(PictureScreen.HelpAndSupport) { HelpContent(onBack = {}, onTopic = {}) }

    @Test fun helpTopicProjects() = pictures.check(PictureScreen.HelpTopicProjects) {
        // The sheet's own colour, as HelpTopicSheet draws it.
        Surface(color = PPInk.Page) { HelpTopicContent(HelpTopic.Projects, onDone = {}) }
    }

    /** A made-up legal pack: a change to the real one's words is not a change to the page. */
    @Test fun privacyAndTerms() = pictures.check(PictureScreen.PrivacyAndTerms) { PrivacyTermsScreen(legalPack, onBack = {}) }

    @Test fun appearanceSettings() = pictures.check(PictureScreen.AppearanceSettings) {
        AppearanceContent(selected = ThemeChoice.Light, onChoose = {}, onBack = {})
    }

    @Test fun myScheduleOptions() = pictures.check(PictureScreen.MyScheduleOptions) {
        OrgSettingsEditContent(OrgSection.Schedule, organisation, OrgEditState(mayEdit = true), OrgEditActions(), onBack = {})
    }

    @Test fun jobTypes() = pictures.check(PictureScreen.JobTypes, jobTypes("CAT A", "CAT B", "Maintenance"))

    private fun jobTypes(vararg names: String) = @Composable { JobTypesContent(PageState.Ready(names.toList()), onBack = {}) }

    @Test fun clients() = pictures.check(PictureScreen.Clients) { ClientsContent(PageState.Ready(clients), onBack = {}, onClient = {}) }

    @Test fun newClient() = pictures.check(PictureScreen.NewClient) { ClientEditorContent(ClientEditorUi("new", null, ClientInput())) }

    @Test fun addJobType() = pictures.check(PictureScreen.AddJobType) { AddJobTypeContent(JobTypesEditUi(adding = "")) }

    @Test fun addUser() = pictures.check(PictureScreen.AddUser) { AddUserContent(PageState.Ready(newUser), NoAddUserActions, onClose = {}) }

    @Test fun variationTracker() = pictures.check(PictureScreen.VariationTracker) {
        VariationTrackerContent(PageState.Ready(variations), ActionGate.Enabled, busy = false, message = null, onBack = {}, calls = VariationTrackerCalls())
    }

    // MARK: The check itself

    /** Each page has its three pictures, and no picture is left behind by a page that went. */
    @Test fun everyStoredPictureBelongsToAPage() {
        assumeFalse("recording", System.getProperty("pictures.record") == "true")
        val expected = PictureScreen.entries.flatMap { screen -> PictureLook.entries.map { "${screen.file}.${it.file}.png" } }
        assertEquals(expected.sorted(), ScreenPictures.STORED.list().orEmpty().sorted())
    }

    /** Runs on its own pictures, so it holds while recording too: the same page is the same picture, one word is not. */
    @Test fun oneChangedWordFails() {
        val own = own(PictureLook.Light, jobTypes("CAT A", "CAT B", "Maintenance"))
        assertNull(own.problem("page", own.draw(PictureLook.Light, jobTypes("CAT A", "CAT B", "Maintenance"))))
        val problem = own.problem("page", own.draw(PictureLook.Light, jobTypes("CAT A", "CAT C", "Maintenance")))
        assertTrue("$problem", problem.orEmpty().contains("pixels differ from the stored picture"))
        assertEquals(listOf("page.difference.png", "page.new.png", "page.stored.png"), folder.root.resolve("report").list().orEmpty().sorted())
    }

    /** A colour a shade away: the smallest change of colour a person would make on purpose. */
    @Test fun oneChangedColourFails() {
        val word = { colour: Long -> @Composable { Surface(color = Color.White) { Text("Skip", color = Color(colour)) } } }
        val own = own(PictureLook.Light, word(0xFF185FA5))
        assertNull(own.problem("page", own.draw(PictureLook.Light, word(0xFF185FA5))))
        assertNotNull(own.problem("page", own.draw(PictureLook.Light, word(0xFF1B62B0))))
    }

    @Test fun aMissingPictureFailsAndTheNewOneIsKept() {
        val own = ScreenPictures(rule, folder.root.resolve("stored"), folder.root.resolve("report"), record = false)
        val problem = own.problem("page", own.draw(PictureLook.Light, signIn))
        assertTrue("$problem", problem.orEmpty().contains("there is no stored picture"))
        assertEquals(listOf("page.new.png"), folder.root.resolve("report").list().orEmpty().toList())
    }

    /** A folder of its own, holding [page] as the stored picture "page". */
    private fun own(look: PictureLook, page: @Composable () -> Unit): ScreenPictures {
        val own = ScreenPictures(rule, folder.root.resolve("stored"), folder.root.resolve("report"), record = false)
        with(ScreenPictures) { own.draw(look, page).writePng(folder.root.resolve("stored/page.png")) }
        return own
    }

    // MARK: Samples (all made up)

    private val clients = listOf(
        ClientUi("c1", "Example Construction", "020 7946 0001", "office@construction.example", "1 Sample Street, Exampleton"),
        ClientUi("c2", "Sample Homes", "020 7946 0002", "projects@homes.example", "2 Sample Street, Exampleton"),
    )

    private val legalPack = LegalPack(
        source = "test", entityName = "Example Ltd", tradingName = "Project Planner", version = "1.0", effectiveDate = "1 January 2026",
        documents = listOf(
            LegalDocument(
                id = "terms", title = "Customer terms", intro = "These terms are between Example Ltd and the organisation named in the customer account.",
                acceptLabel = "Accept", acknowledgeOnly = false,
                sections = listOf(
                    LegalSection("1. Definitions", listOf("“Account” means the customer account used to open the app.", "“Term” means the time the subscription is active.")),
                    LegalSection("2. Using the app", listOf("You may:"), bullets = listOf("Add your own people", "Keep your own records")),
                    LegalSection("3. Toolbox Talks", listOf("The Toolbox Talks provided within this app are general guidance only. Check them against your own site before you use them.")),
                ),
            ),
            LegalDocument(
                id = "privacy", title = "Privacy notice", intro = "What is kept about you, and why.", acceptLabel = "Accept", acknowledgeOnly = true,
                sections = listOf(LegalSection("1. What is kept", listOf("Your name, your work email and your bookings."))),
            ),
        ),
    )

    private val organisation = OrganisationSettings(
        name = "Example Build", countryTitle = "United Kingdom", logoUrl = null,
        company = CompanyDetailsView("Example Build", "EXB", "United Kingdom", null, listOf("1 Sample Street", "Exampleton")),
        currency = CurrencyView("GBP", "British pound", "£", "£1,250.00"),
        hours = WorkingHoursView("08:00", "17:00", "8", "8 paid hours", "Day rate covers 8 hours", 60, false, 1.0, "Saturday: not a working day", "Sunday: not a working day", null),
        leave = LeaveDefaultsView(28.0, 1, 12, false, null, null),
        scheduleLocations = listOf("Office"),
        warnings = WarningsView("numberOfDays", 7, true, false, WeekendCoverView(false, null, null), WeekendCoverView(false, null, null), 0, null),
        cutOff = CutOffView(true, "14:00", false, false),
        payRuns = PayRunsView(null, "date_ranges", listOf("1st – 15th"), listOf(1 to 15), "Monday", "Sunday", "specific_dates", listOf("20th"), "Friday", "Off", "", null, ""),
        edit = OrgSettingsEditBase(
            organization = JsonObject(emptyMap()), companyDetails = JsonObject(emptyMap()), company = CompanyDraft(), currencyCode = "GBP",
            policy = JsonObject(emptyMap()), cutOffClock = JsonObject(emptyMap()), cutOff = CutOffDraft(), payRuns = null,
            scheduleOptions = ScheduleOptionsDraft(showOffice = true, showWorkingFromHome = false, showSiteSurvey = true, customItems = listOf("Plant"), customItemEnabled = mapOf("Plant" to true)),
        ),
    )

    /** Step 1 as an admin opens it: Manager chosen. */
    private val newUser = AddUserUi(
        form = AddUserForm(seeded = true),
        context = AddUserContext(
            roster = emptyList(), claimedEmails = emptyList(), viewerIsAdmin = true, canManageOperatives = true, canCreateGhost = false,
            ghostAccountsEnabled = false, privatePay = false, canEnterTaxIds = true, canSetOperativePay = true, canSetOtherPay = true,
            leaveDefaults = LeaveDefaults(25.0, 1, 12, false), sensitiveMax = 20,
        ),
        operativeOnly = false, ghostToggleShown = false, ghostMode = false,
        visible = setOf("accountType", "email", "mobileNumber", "permissions", "taxIds"),
        ghostWords = GhostWords("", "", "", "", "", "", ""),
        duplicateWords = DuplicateNameWords("", "", "", ""),
        sameNameLines = emptyList(), permissionRows = emptyList(), summary = emptyList(), candidates = emptyList(),
        lineManagerOptions = LineManagerOptions(required = true, allowsNoLineManager = false, noLineManagerLabel = "", noLineManagerHelp = ""),
        lineManagerLabel = "", mayChangeLineManager = true, lineManagerRequired = true, lineManagerMessage = null,
        maySetPay = true, rateRequired = false, rateRequiredMessage = "", allowanceTitle = "", allowanceDescription = "", allowanceNote = "",
        canProceed = true, onlineOnlyMessage = "", disabledTitle = null, online = true, invitesOn = true,
    )

    private val variations = VariationsPage(
        job = SiteJob("p1", "projects", "P100", "Sample Street"), allowed = true, trackerEnabled = true, variations = emptyList(), openCount = 1, hours = 12.0, cost = null,
        tracker = VariationTracker(
            jobLoaded = true, canReorder = true, orderLocked = false, lockedByName = "", lockedOn = "",
            rows = listOf(
                VariationTrackerRow("vo-1", "VO-001", pinned = false, status = "open", heading = "Extra containment", pinnedText = null),
                VariationTrackerRow("vo-2", "VO-002", pinned = true, status = "submitted", heading = "Reception joinery", pinnedText = "VO-002 is submitted and locked."),
            ),
            count = 2, hours = 12.0, materials = 0, evidence = 0,
            lockedMessage = "", unlockLabel = "Unlock order",
            numberNote = "New variations and drags never reuse a number, and the others do not close a gap.",
            base = VariationTrackerBase(VariationJob("p1", "projects", "P100 · Sample Street"), emptyList(), JsonObject(emptyMap()), managesJob = true),
            labels = VariationTrackerLabels("Reopen", "Change number", "Use it again"),
        ),
    )

    // MARK: Fixed words and clock

    @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    companion object {
        private lateinit var zone: TimeZone
        private lateinit var locale: Locale

        /** The other unit tests share this process: they get their own zone and language back. */
        @BeforeClass @JvmStatic fun keepTheComputers() {
            zone = TimeZone.getDefault()
            locale = Locale.getDefault()
        }

        @AfterClass @JvmStatic fun giveBackTheComputers() {
            TimeZone.setDefault(zone)
            Locale.setDefault(locale)
        }
    }
}
