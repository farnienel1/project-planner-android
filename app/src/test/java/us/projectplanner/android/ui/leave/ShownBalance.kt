package us.projectplanner.android.ui.leave

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.LeaveBalance
import us.projectplanner.android.rulebook.LeaveAdjustmentsCard

/** [answer] as the data layer hands it on, each of its days in words as `leaveAllowanceDaysText` answers for the whole and half days these tests use. */
internal fun shownBalance(answer: JsonObject, label: String? = null, adjustments: LeaveAdjustmentsCard? = null) = LeaveBalance.Shown(
    balance = answer,
    notes = JsonObject(emptyMap()),
    adjustmentLabel = label,
    adjustments = adjustments,
    dayWords = answer.mapValues { (it.value as JsonPrimitive).content },
)
