package us.projectplanner.android.data

/**
 * What each page says of a save that failed, before the reason (RULEBOOK §36): the sentence this app, the iPhone or the website
 * already has there. `failureMessage` ([failureWords]) puts the reason after it and takes "Try again." off, so neither is said
 * twice.
 */
object NotSaved {
    /** Price work, expenses and a person's own entries and note (the app's `pay_claims_failed`; web "It could not be saved."). */
    const val CLAIM = "This could not be saved. Try again."
    /** Deleting one of them (web `PayeClaimsScreen`; the app's `pay_claims_delete_failed`). */
    const val CLAIM_DELETE = "Could not delete it. Try again."

    /** Insurance & accreditations (iOS, web; the app's `compliance_not_saved`) and a firm's documents (`subdocs_not_saved`). */
    const val COMPLIANCE = "This document could not be saved. Try again."
    /** Web `InsuranceAccreditationsPanel`. */
    const val COMPLIANCE_REMOVE = "The document could not be removed. Try again."

    /** Add user, and giving somebody added by name the app (iOS `UserStore+Ghosts`). */
    const val ADD_PERSON = "Couldn't add this person. Try again."
    const val APP_ACCESS = "Couldn't give app access. Try again."

    /** Job types: said where no title says it (the titles are the app's `job_types_not_added`, `job_types_not_deleted`). */
    const val JOB_TYPE_ADD = "Could not add job type. Try again."
    const val JOB_TYPE_DELETE = "Could not delete job type. Try again."

    /** "Save mobile to this contact" (iOS `MaterialsWhatsAppSheet`). */
    const val CONTACT_MOBILE = "Could not save the mobile number. Try again."

    /** "Unlock order" on a job's variation tracker (the app's `variation_tracker_not_unlocked`). */
    const val TRACKER_UNLOCK = "The order was not unlocked. Try again."

    /** A person's own site audit (the app's `personal_audit_failed`). */
    const val AUDIT = "This audit could not be saved. Try again."

    /** "Correct this timesheet" (the app's `own_correct_failed`). */
    const val CORRECTION = "The update could not be made. Try again."

    /** Signing one's own timesheet (iOS `InvoicingView`). */
    const val OWN_TIMESHEET = "Couldn't save your timesheet. Try again."

    /** A reviewer's ticks, amounts and sign-off (web `TimesheetPeriodPage`, as the next five). */
    const val TIMESHEET = "Could not save the timesheet. Try again."
    const val TIMESHEET_BOOKING = "Could not change the booking. Try again."
    const val REVISION_CREATE = "Failed to create the revision. Try again."
    const val REVISION_SEND = "The revision could not be sent. Try again."
    const val REVISION_CANCEL = "The revision could not be cancelled. Try again."
    const val TIMESHEET_UNDO = "The changes could not be cancelled. Try again."

    /** Leave, from the person's calendar or one's own (iOS `OperativeAnnualLeaveViews`; removing it, iOS `Rulebook+OwnLeave`). */
    const val LEAVE_BOOK = "Annual leave could not be booked. Try again."
    const val LEAVE_CHANGE = "Your change was not saved. Try again."
    const val LEAVE_REMOVE = "That annual leave could not be removed. Try again."

    /** Organisation settings (iOS `FirebaseBackend`, web's settings panels; [CURRENCY] is web's for a settings page). */
    const val COMPANY = "Could not save the company details. Try again."
    const val CURRENCY = "Could not save settings. Try again."
    const val HOURS = "Could not save working hours. Try again."
    const val HOURS_SCHEDULE = "Could not schedule the change. Try again."
    const val HOURS_CANCEL = "Could not cancel the scheduled change. Try again."
    const val CUT_OFF = "Could not save the material cut-off. Try again."
    const val PAY_RUNS = "Could not save payment run settings. Try again."
    const val WARNINGS = "Could not save warning settings. Try again."
    const val LEAVE_DEFAULTS = "Could not save annual leave defaults. Try again."
}
