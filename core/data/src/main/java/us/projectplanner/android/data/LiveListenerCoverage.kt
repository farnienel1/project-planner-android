package us.projectplanner.android.data

/**
 * RULEBOOK §1 "Live screens": where this app holds the listener for every `LIVE_COLLECTIONS` row with `listen: true`
 * (`screenMustListen`), so a save made elsewhere shows with no refresh. The twin of iOS `IOSLiveListenerCoverage`
 * (`Core/OrgLiveListeners.swift`). `LiveListenerCoverageTest` compares it with the packed script: a collection web
 * adds to the list fails that test until it is named here, with the class that listens to it, or in [notShown]
 * with why there is none. App plumbing, not a rule: nothing reads it to decide
 * anything.
 */
object LiveListenerCoverage {
    /** Collection id → the class that listens. */
    val listeners: Map<String, String> = mapOf(
        "organization" to "ScheduleSources.organizationDocument, OrganisationSettingsData, PeopleData (listenOrganization)",
        "users" to "OrganizationData.users (listenUsers, and visiting members by id); the signed-in person's own document: AccountData.storedUser",
        "bookings" to "OrganizationData.bookings (from bookingLoadStart)",
        "managerSiteBookings" to "OrganizationData.managerBookings (from bookingLoadStart)",
        "subcontractorBookings" to "OrganizationData.subcontractorBookings",
        "projects" to "OrganizationData.jobs",
        "smallWorks" to "OrganizationData.jobs",
        "holidayBookings" to "OrganizationData.leave",
        "timesheets" to "PayData (the open sheet's settings document, and the person's sheets by userId)",
        "operatives" to "OrganizationData.operatives",
        "managers" to "OrganizationData.managers",
        "clients" to "OrganizationData.clients",
        "subcontractors" to "OrganizationData.subcontractors",
        "operativeDayRateHistory" to "PayData, EditUserData (one person), while their page is open",
        "warningResolutions" to "ScheduleSources",
        "acceptedBookingClashes" to "ScheduleSources",
        "dismissedWarnings" to "ScheduleSources",
        "materials" to "JobMaterialsData, while its page is open",
        "materialSendRecords" to "JobMaterialHistoryData, while its page is open",
        "materialCatalogue" to "MaterialCatalogueData, while its page is open",
        "wholesalers" to "WholesalersData, MaterialSendListData, while their page is open",
        "siteAudits" to "SiteAuditData, while its page is open",
        "tasks" to "TasksData",
        "healthSafety" to "HealthSafetyData (every healthSafetyDocumentIds document), while its page is open",
        "variations" to "VariationsData, while its page is open",
        "variationTrackers" to "VariationsData, while its page is open",
        "deadlines" to "DeadlinesData (deadlines_{KEY} and deadlineAssignments), while its page is open; OrganizationData.jobs (deadlineAssignments), for an operative",
        "notifications" to "AccountData.inbox (userId == the signed-in person)",
        "jobTypes" to "WorkCatalogueData",
        "qualifications" to "QualificationLibraryData, while its page is open",
        "overtimeRequests" to "OvertimeWork, PayData (userId ==), while their page is open",
        "overtimeReviews" to "OvertimeWork, PayData (userId ==), while their page is open",
        "priceWorkItems" to "PayData (userId ==), while its page is open",
        "expenseItems" to "PayData (userId ==), while its page is open",
        "personalSiteAudits" to "PersonalSiteAuditData (ownerUserId ==), while its page is open",
        "annualLeaveAdjustments" to "LeaveBalanceSource (one userId == query each), while a leave page is open",
        "memberNames" to "OrganizationData.users (laid over the roster)",
        "memberLineManagers" to "OrganizationData.users (laid over visiting members)",
        "memberDetails" to "MemberDetailsSource (laid over visiting members and the signed-in person in a second company)",
        "orgCompliance" to "ComplianceData, while its page or the Home reminder is shown",
    )

    /** `listen: true` collections no page here shows, so no listener is needed until one does. Collection id → why. */
    val notShown: Map<String, String> = mapOf(
        "skills" to "the skills catalogue is retired, as on iOS",
    )
}
