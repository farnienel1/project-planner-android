package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The fixed words and lists Android's screens read from the rulebook by name and no test named (known issue #472, A82),
 * asked of the real packed rulebook the way each screen asks: [textConstant], [constantStrings] or the wrapper that
 * gathers them. The expected words are web's (`lib/canonical`, rulebook 1.167.0), where the iPhone reads the same names.
 */
@RunWith(AndroidJUnit4::class)
class AppFixedWordsRulesTest {
    private val engine get() = TestEngine.engine

    /** Every pair at once, so a failure shows each word that differs. */
    private fun assertWords(vararg expected: Pair<String, String>) = runTest {
        val words = expected.toMap()
        assertEquals(words, words.mapValues { engine.textConstant(it.key) })
    }

    /** Overtime, Expenses & Price Work: the claim pages (`ClaimWords`) and the two add buttons. */
    @Test fun theClaimPagesWords() = assertWords(
        "CLAIM_EVIDENCE_HEADING" to "Evidence",
        "CLAIM_EVIDENCE_HELP_TEXT" to "Photos and PDFs up to 10MB.",
        "CLAIM_EVIDENCE_TAKE_PHOTO_LABEL" to "Take photo",
        "CLAIM_EVIDENCE_CHOOSE_PHOTO_LABEL" to "Choose photo",
        "CLAIM_EVIDENCE_ADD_SITE_AUDIT_LABEL" to "Add site audit",
        "CLAIM_EVIDENCE_ADD_FILE_LABEL" to "Add file",
        "CLAIM_EVIDENCE_NONE_TEXT" to "No evidence",
        "CLAIM_EVIDENCE_SITE_AUDIT_NOTE" to "A frozen copy (PDF) is attached; your line managers and admins see the copy, never your list.",
        "CLAIM_EVIDENCE_LEGACY_RECEIPT_NOTE" to "Receipt noted before files were stored — no file to open",
        "PAYE_CLAIM_EVIDENCE_LIMIT_MESSAGE" to "Up to 20 pieces of evidence.",
        "PAYE_CLAIM_EVIDENCE_NOT_DRAWN_NOTE" to "This file type cannot be shown in the PDF. Open it in the app.",
        "PAYE_CLAIM_EVIDENCE_UNREADABLE_NOTE" to "This file could not be read when the report was made. Open it in the app.",
        "PAYE_CLAIM_EDIT_LABEL" to "Edit",
        "PAYE_CLAIM_DELETE_LABEL" to "Delete",
        "PAYE_CLAIM_SAVE_CHANGES_LABEL" to "Save changes",
        "PAYE_CLAIM_DELETE_CONFIRM_MESSAGE" to "Delete this item? Its evidence is kept for recovery unless you added it in the last few minutes.",
        "PAYE_CLAIM_EDIT_REVIEW_NOTE" to "Saving changes sends it back to Needs review.",
        "PAYE_CLAIM_APPROVER_NOT_NOTIFIED_NOTE" to "They are not notified; the report names them.",
        "PAYE_CLAIM_REVIEWS_COLLECTION" to "payeClaimReviews",
        "PAYE_PAYDAY_NOT_SET_MESSAGE" to "Ask an admin to set the PAYE payday",
        "PRICE_WORK_ADD_LABEL" to "Add Price Work",
        "PRICE_WORK_JOB_NUMBER_LABEL" to "Job number",
        "PRICE_WORK_GENERATE_REPORT_LABEL" to "Generate price work report",
        "EXPENSE_ADD_LABEL" to "Add Expense",
    )

    /** The overtime hub, its lines and the report button. */
    @Test fun theOvertimePagesWords() = assertWords(
        "OVERTIME_HUB_LABEL" to "Overtime, Expenses & Price Work",
        "OVERTIME_MINE_LABEL" to "My Overtime, Expenses & Price Work",
        "OVERTIME_USERS_LABEL" to "Users' Overtime, Expenses & Price Work",
        "OVERTIME_GENERATE_REPORT_LABEL" to "Generate overtime report",
        "OVERTIME_REPORT_TOTAL_LABEL" to "Total overtime",
        "OVERTIME_NO_LINES_MESSAGE" to "There is no overtime in this range.",
        "OVERTIME_APPROVE_LABEL" to "Approve",
        "OVERTIME_BOOKING_UNREADABLE_MESSAGE" to "Can't read this booking — it is left out of this Return.",
        "OVERTIME_NOT_THEIR_BOOKING_MESSAGE" to "This booking is not theirs — it is left out.",
    )

    /** Timesheets: waiting for pay, a booking changed or gone while reviewing, late price work and expenses. */
    @Test fun theTimesheetPagesWords() = assertWords(
        "TIMESHEET_PAY_INPUTS_LOADING_MESSAGE" to "Loading pay settings and rate history…",
        "TIMESHEET_EXPORT_PAY_LOADING_MESSAGE" to "Loading pay details…",
        "SIGNED_TIMESHEET_CHANGED_MESSAGE" to
            "One or more bookings have changed since you signed your timesheet. Please review and sign again, or speak to your line manager if something isn't correct.",
        "TIMESHEET_LATE_EXTRAS_REVIEWER_MESSAGE" to
            "Price work or expenses were added after this timesheet was signed. Approve or decline each one — only what you approve is paid.",
        "TIMESHEET_REVIEW_BOOKING_MISSING_MESSAGE" to "This booking was deleted on another device.",
        "TIMESHEET_REVIEW_BOOKING_NOT_RECORDED_MESSAGE" to
            "Booking updated, but the timesheet could not record it, so it has gone back to the person to sign again.",
    )

    /** Edit user, Manage users and deleting a person. */
    @Test fun thePeoplePagesWords() = assertWords(
        "ADMIN_LOCKED_PERMISSION_MESSAGE" to "Administrators have this on. Change user type to remove admin access.",
        "LINE_MANAGER_LOCKED_MESSAGE" to "Only an admin can change the line manager once this person has been added.",
        "MEMBER_NAME_REFUSED_MESSAGE" to "Only an admin can change this person's name in this company.",
        "ORG_LINE_MANAGER_HOME_UNKNOWN_MESSAGE" to "Couldn't check this person's company — try saving the line manager again.",
        "SENSITIVE_HELD_BY_ADMIN_COPY" to "Held by admin",
        "USER_MISSING_LEVEL_MESSAGE" to "Has no user level: open in Manage Users and pick one",
        "FORMER_PERSON_RECORD_SKIPPED_MESSAGE" to
            "Deleted. Their past bookings could not keep their name, so they will show as \"Unknown person\". An admin can link them to a person in Settings → Data health.",
        "GHOST_CREATE_REFUSED_MESSAGE" to "Only admins and managers with the Operatives permission can add a ghost.",
    )

    /** Jobs, materials, a firm's documents and the job's scheduling grid. */
    @Test fun theJobPagesWords() = assertWords(
        "JOB_MANAGER_NO_CANDIDATES_MESSAGE" to "No managers or admins yet. Invite a manager from Manage users, then return here.",
        "JOB_TYPES_DOCUMENT_ID" to "jobTypes",
        "MATERIAL_CATALOGUE_IMPORT_NOT_LOADED_MESSAGE" to "Your catalogue could not be read, so nothing was changed. Check your connection and try again.",
        "SUBCONTRACTOR_DOCUMENT_EXPIRY_INVALID_MESSAGE" to "Enter the expiry date as a date, or leave it empty.",
        "UNRESOLVED_BOOKING_PERSON_CHIP" to "Not linked to a person",
    )

    /** What a booking saved offline says when it could not take another's place, and when it is refused at once (1.175.0, P60). */
    @Test fun theOfflineReplaceWords() = assertWords(
        "OFFLINE_REPLACE_CHANGED_MESSAGE" to "Changed on another device — not replaced",
        "OFFLINE_REPLACE_REFUSED_MESSAGE" to "Not replaced — you can no longer remove the existing booking, so both bookings are as they were",
        "OFFLINE_REPLACE_OF_UNSENT_REPLACE_MESSAGE" to
            "That booking is still waiting to sync from an earlier Replace. Connect to the internet, or undo the earlier Replace, then try again.",
        "OFFLINE_REPLACE_WHILE_SENDING_MESSAGE" to "That booking is being sent right now. Try Replace again in a moment.",
    )

    @Test fun theBookingSaveWords() = runTest {
        assertEquals("Operatives have been successfully booked.", engine.bookingConfirmedMessage())
        assertEquals("Nothing new to save. These people are already booked at these times.", engine.bookingNothingToSaveMessage())
        assertEquals("Nothing booked. Every clashing day was dropped.", engine.bookingAllDroppedMessage())
    }

    /** The slots a booking page offers, the fields a slot change writes together, and the states that show "Returned". */
    @Test fun theListsPagesReadByName() = runTest {
        assertEquals(listOf("AM", "PM", "FULL DAY", "Evening", "Overtime", "CUSTOM_HOURS"), engine.constantStrings("BOOKING_TIME_SLOTS"))
        assertEquals(listOf("timeSlot", "workStartTime", "workEndTime", "isBreakRemoved"), engine.constantStrings("BOOKING_SLOT_WRITE_GROUP"))
        assertEquals(listOf("returnedApproved", "returnedChanged", "returnedDeclined"), engine.constantStrings("OVERTIME_RETURNED_LINE_STATES"))
    }

    @Test fun addUsersGhostWords() = runTest {
        val words = answered(engine.ghostWords())
        assertEquals("Ghost account", words.toggleLabel)
        assertEquals("For someone who works for you but does not use the app.", words.toggleHelp)
        assertTrue(words.explanation, words.explanation.startsWith("A ghost account is for someone who works for you but does not use the app — they have no login and no email."))
        assertEquals("Set a day rate or hourly rate above 0 — a ghost is paid from it.", words.rateRequired)
        assertEquals("Choose a line manager — they book this person’s leave and see when they are not booked.", words.lineManagerRequired)
        assertEquals("Choose a line manager from the list (an active admin or manager).", words.lineManagerInvalid)
        assertEquals("Only admins and managers with the Operatives permission can add a ghost.", words.createRefused)
    }

    @Test fun addUsersSameNameWords() = runTest {
        val words = answered(engine.duplicateNameWords())
        assertEquals("Name already in use", words.title)
        assertEquals("A user with this name already exists. Are you sure you want to add this user?", words.message)
        assertEquals("Add anyway", words.confirm)
        assertEquals("Cancel", words.cancel)
    }
}
