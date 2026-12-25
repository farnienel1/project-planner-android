package us.projectplanner.android.ui.warnings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.EditCalendar
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.CardWords
import us.projectplanner.android.data.ClashBooking
import us.projectplanner.android.data.ClashCard
import us.projectplanner.android.data.ClashOverlap
import us.projectplanner.android.data.NoticeCard
import us.projectplanner.android.data.NoticeRow
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.ClashTimeline
import us.projectplanner.android.rulebook.WarningActionLabels
import us.projectplanner.android.ui.components.Avatar
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.nameInitials
import us.projectplanner.android.ui.schedule.ScheduleFormat

/** The badge's word for a row's `severity` (RULEBOOK §5 "Priorities"); none for a row without one. */
@Composable
private fun badgeWords(severity: String?): String? = when (severity) {
    SEVERITY_HIGH -> stringResource(R.string.warnings_badge_high)
    SEVERITY_MEDIUM -> stringResource(R.string.warnings_badge_medium)
    SEVERITY_LOW -> stringResource(R.string.warnings_badge_low)
    else -> null
}

/**
 * iOS `BookingClashWarningCard`, every word the rulebook's (`operativeClashCards` / `managerClashCards`, 1.159.0 P544):
 * the title and priority on the coloured header, who is booked in how many places on which day, the approve note, the
 * person with the day, how long the bookings overlap, the day drawn (`clashOverlapAnalysis`), each booking with its time,
 * its own share of the clash and its trash (`bookingRemoveAction`), "Show full timeline", Approve, then "Open daily
 * overview" beside Dismiss.
 */
@Composable
internal fun ClashCardView(card: ClashCard, r: WarningsUi.Ready, actions: WarningsContentActions) {
    val tag = "warnings.clash.${card.cardId}"
    // The drawing only when it is of these bookings, one bar each.
    val timeline = r.cards.timelines[card.cardId]?.takeIf { it.lanes.size == card.bookings.size }
    var open by rememberSaveable(card.cardId) { mutableStateOf(false) }
    val labels = r.cards.labels
    // Without the button's words nothing can be approved here, and the card says so.
    val approve = if (labels == null) ActionGate.RulesUnavailable else r.approveGate
    WarningCardShell(tag) {
        WarningCardHeader(card.title, card.severity, badgeWords(card.severity), warningHeader(card.severity, null), tag)
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 13.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(cardWords(card.sentence), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.testTag("$tag.sentence"))
                card.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.note")) }
            }
            CardPersonRow(card.personName, badge = null, tag = "$tag.person", day = card.dayText, avatar = CLASH_AVATAR)
            card.overlap?.let { ClashOverlapLine(it, "$tag.overlap") }
            timeline?.let { ClashStrip(it, r.cards.hourLabels, "$tag.strip") }
            ClashBookings(card, r, timeline != null, open, tag, onToggle = { open = !open }, onDelete = { actions.onDeleteBooking(card.cardId, it) })
            if (open && timeline != null) FullTimeline(card, timeline, r.cards.hourLabels, "$tag.fullTimeline")
            if (labels != null && approve !is ActionGate.RulesUnavailable) {
                val busy = card.cardId in r.approving
                WarningFilledButton(
                    labels.approveClash, Icons.Rounded.Check, WarningApproveFill, "$tag.approve",
                    onClick = { actions.onApprove(card.cardId) }, enabled = approve == ActionGate.Enabled && !busy, busy = busy,
                )
            }
            GateReason(approve, "$tag.approve")
        }
        CardFooter(
            r, tag, dismissible = card.dismiss != null, reasonGiven = approve, onDismiss = { actions.onDismiss(card.cardId) },
            // Not for a clash with no day (iOS `occurrenceDate` nil opens nothing).
            links = listOfNotNull(openDayButton(tag, card.dayKey, labels, actions)),
        )
    }
}

/** iOS `bookingList`: the clash's bookings and "Show full timeline", in one outlined box. */
@Composable
private fun ClashBookings(card: ClashCard, r: WarningsUi.Ready, drawn: Boolean, open: Boolean, tag: String, onToggle: () -> Unit, onDelete: (String) -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().clip(shape).border(0.5.dp, PPInk.Line, shape)) {
        card.bookings.forEachIndexed { i, booking ->
            if (i > 0) RowDivider(start = 0.dp)
            val removable = (card.cardId to booking.id) in r.links.removable
            ClashBookingRow(booking, ClashPalette.at(i), "$tag.booking.${booking.id}", onDelete = if (removable) ({ onDelete(booking.id) }) else null)
        }
        val words = r.cards.labels?.let { if (open) it.hideTimeline else it.showTimeline }
        if (drawn && words != null) {
            RowDivider(start = 0.dp)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onToggle).testTag("$tag.timeline").padding(horizontal = 11.dp, vertical = 11.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(words, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = ClashPalette.Blue.ink)
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = ClashPalette.Blue.ink, modifier = Modifier.size(18.dp).rotate(if (open) 180f else 0f))
            }
        }
    }
}

private fun placeWords(booking: ClashBooking, number: Color) = buildAnnotatedString {
    booking.jobNumber?.takeIf { it.isNotBlank() }?.let { withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = number)) { append("$it ") } }
    append(booking.title)
}

/** iOS `bookingRow`: a building or a house in the bar's colour, the job's number and site name, else the place; its time and how much of it clashes; the trash. */
@Composable
private fun ClashBookingRow(booking: ClashBooking, palette: ClashPalette, tag: String, onDelete: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 11.dp, end = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).padding(vertical = 10.dp).semantics(mergeDescendants = true) {}.testTag(tag),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(30.dp).background(palette.soft, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                Icon(if (booking.jobNumber == null) Icons.Rounded.Home else Icons.Rounded.Apartment, contentDescription = null, tint = palette.ink, modifier = Modifier.size(17.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(placeWords(booking, palette.ink), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("$tag.place"))
                Text(
                    buildAnnotatedString {
                        append("${booking.time} · ")
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = PPInk.RedText)) { append(booking.clashing) }
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = PPInk.Ink2, modifier = Modifier.testTag("$tag.time"),
                )
            }
        }
        if (onDelete != null) {
            val label = stringResource(R.string.warnings_remove_booking, listOfNotNull(booking.jobNumber, booking.title).joinToString(" "))
            Box(
                Modifier.size(48.dp).clickable(role = Role.Button, onClickLabel = label, onClick = onDelete).semantics { contentDescription = label }.testTag("$tag.delete"),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(34.dp).background(ClashGround, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, tint = PPInk.RedText, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** iOS `fullTimeline`: each booking's place and time over its own, taller bar, then the hours. */
@Composable
private fun FullTimeline(card: ClashCard, timeline: ClashTimeline, hours: Map<Int, String>, tag: String) {
    val window = ClashWindow.of(timeline.lanes)
    Column(
        Modifier.fillMaxWidth().background(ClashGround, RoundedCornerShape(12.dp)).padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        card.bookings.forEachIndexed { i, booking ->
            if (i > 0) RowDivider(start = 0.dp)
            val palette = ClashPalette.at(i)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val place = placeWords(booking, palette.ink)
                Text(place, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.testTag("$tag.$i.place"))
                Text(booking.time, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
                ClashLaneBar(timeline.lanes[i], timeline, window, palette, height = 14.dp, corner = 5.dp)
            }
        }
        ClashAxis(window, hours)
    }
}

/** iOS `summaryRow`: "3h overlap · 13:00–16:00 · up to 3 at once", the first part bold, on red. */
@Composable
private fun ClashOverlapLine(overlap: ClashOverlap, tag: String) {
    val shape = RoundedCornerShape(9.dp)
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = PPInk.RedText)) { append(overlap.text) }
            listOfNotNull(overlap.window, overlap.peak).forEach { append(" · $it") }
        },
        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), color = PPInk.Ink,
        modifier = Modifier.fillMaxWidth().background(PPInk.RedTint, shape).border(0.5.dp, PPInk.RedText.copy(alpha = 0.3f), shape).padding(horizontal = 11.dp, vertical = 8.dp).testTag(tag),
    )
}

/**
 * The rulebook's card for a row other than a clash ([NoticeCard], `warningCard` / `unbookedWarningDays`), laid out as
 * the iPhone's `unbookedCard`, `annualLeaveCard`, `materialsCard`, `qualificationCard` and `legacyCard`: the title and
 * priority on the coloured header, the sentence, a day's unbooked people with their missing hours, the lines and the
 * quiet note, then "Book labour for this day" / "Book the PM", and the row of "Open daily overview", "Annual leave",
 * "Open operative" and Dismiss. The leave card's person is in its sentence, as on the iPhone.
 */
@Composable
internal fun NoticeCardView(card: NoticeCard, r: WarningsUi.Ready, actions: WarningsContentActions) {
    val tag = "warnings.card.${card.key}"
    WarningCardShell(tag) {
        Column(Modifier.semantics(mergeDescendants = true) {}.testTag("$tag.words")) {
            WarningCardHeader(card.title, card.severity, badgeWords(card.severity), warningHeader(card.severity, card.kind), tag)
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 15.dp, bottom = 13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(cardWords(card.sentence), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("$tag.sentence"))
                card.lines.forEachIndexed { i, line ->
                    Text(cardWords(line), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.testTag("$tag.line.$i"))
                }
                card.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.note")) }
            }
        }
        if (card.kind == NoticeRow.UNBOOKED) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)) {
                card.people.forEachIndexed { i, person ->
                    if (i > 0) RowDivider(start = 0.dp)
                    CardPersonRow(person.name, person.badge, "$tag.person.$i", modifier = Modifier.padding(vertical = 9.dp))
                }
            }
        }
        val labels = r.cards.labels
        val leave = r.links.leave[card.key]
        val operative = r.links.operatives[card.key]
        val opensDay = card.kind in OPENS_DAY && card.dayKey.isNotEmpty()
        CardFooter(
            r, tag, dismissible = card.dismiss != null, busy = card.key in r.dismissing, onDismiss = { actions.onDismiss(card.key) },
            book = card.bookLabel?.takeIf { r.links.canBook && card.dayKey.isNotEmpty() },
            onBook = { actions.open.bookLabour(card.dayKey, card.personIds) },
            links = listOfNotNull(
                if (opensDay) openDayButton(tag, card.dayKey, labels, actions) else null,
                if (labels != null && leave != null) FooterButton(labels.annualLeave, "$tag.annualLeave") { actions.open.annualLeave(leave) } else null,
                if (labels != null && operative != null) FooterButton(labels.openOperative, "$tag.openOperative") { actions.open.operative(operative) } else null,
            ),
            linksUnanswered = labels == null && (opensDay || leave != null || operative != null),
        )
    }
}

/** The rulebook's words with their bold runs. */
private fun cardWords(runs: List<CardWords>) = buildAnnotatedString {
    runs.forEach { run -> if (run.strong) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(run.text) } else append(run.text) }
}

/**
 * iOS `unbookedCard`'s person: initials, name and the missing hours on red ([badge]); a clash's person has the [day]
 * there instead (iOS `BookingClashWarningCard.personRow`). With the phone's text well above standard the name goes under
 * the other two, at the card's full width, so a surname is never split mid-word. Layout only.
 */
@Composable
private fun CardPersonRow(name: String, badge: String?, tag: String, modifier: Modifier = Modifier, day: String? = null, avatar: Color = avatarColour(name)) {
    val nameText: @Composable (Modifier) -> Unit = { m ->
        Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = m.testTag("$tag.name"))
    }
    val badgeText: @Composable () -> Unit = {
        badge?.let {
            Text(
                it, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.Bold, color = PPInk.RedText, maxLines = 1,
                modifier = Modifier.background(PPInk.RedTint, RoundedCornerShape(8.dp)).padding(horizontal = 9.dp, vertical = 3.dp).testTag("$tag.badge"),
            )
        }
        day?.let { Text(it, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = PPInk.Ink2, modifier = Modifier.testTag("$tag.day")) }
    }
    val row = modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag(tag)
    if (warningsLargeText()) {
        Column(row, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Avatar(name, size = 34.dp, background = avatar, shrink = true, initials = nameInitials(name))
                badgeText()
            }
            nameText(Modifier)
        }
    } else {
        Row(row, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Avatar(name, size = 34.dp, background = avatar, shrink = true, initials = nameInitials(name))
            nameText(Modifier.weight(1f))
            badgeText()
        }
    }
}

/** iOS `WarningsUI.avatarColor`: the same person always has the same colour. */
private fun avatarColour(name: String): Color = AVATARS[name.codePoints().sum().mod(AVATARS.size)]

private val AVATARS = listOf(Color(0xFF2C5BBF), Color(0xFF4B7A5C), Color(0xFF7A4B8C), Color(0xFFB35614), Color(0xFF2563EB), Color(0xFF9E2A2A))

/** iOS's blue for a clash's person, deep enough for the white initials. */
private val CLASH_AVATAR = Color(0xFF1F6FD0)

/** "Open daily overview" on the card's day; none for a card with no day, or without the button's words. */
private fun openDayButton(tag: String, dayKey: String, labels: WarningActionLabels?, actions: WarningsContentActions): FooterButton? {
    if (dayKey.isEmpty() || labels == null) return null
    return FooterButton(labels.openDailyOverview, "$tag.openDailyOverview") { actions.open.day(dayKey) }
}

/**
 * iOS's card footer: the blue [book] button, then [links] and Dismiss side by side. Dismiss only where the rulebook gives
 * one ([dismissible]) and its action is known; greyed with the rulebook's words offline, and "Couldn't load the rules —
 * try again" in its place when the rulebook had no answer for it. The reason is not said again when it is the
 * one just above ([reasonGiven], a clash's Approve). [linksUnanswered]: the card has [links] but the rulebook gave no
 * words for them, said once for the card. [busy]: "Dismissing…" (a qualification, which asks no question).
 */
@Composable
private fun CardFooter(
    r: WarningsUi.Ready,
    tag: String,
    dismissible: Boolean,
    links: List<FooterButton>,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    book: String? = null,
    onBook: () -> Unit = {},
    reasonGiven: ActionGate? = null,
    linksUnanswered: Boolean = false,
) {
    // Without the question's words there is nothing to ask with, as with no answer for the action itself.
    val gate = if (r.cards.copy == null) ActionGate.RulesUnavailable else r.dismissGate
    val copy = r.cards.copy?.takeIf { dismissible && gate !is ActionGate.RulesUnavailable }
    if (book == null && links.isEmpty() && !dismissible && !linksUnanswered) return
    val dismiss = copy?.let {
        FooterButton(if (busy) it.confirming else it.button, "$tag.dismiss", quiet = true, enabled = r.dismissGate == ActionGate.Enabled && !busy, onClick = onDismiss)
    }
    RowDivider(start = 0.dp)
    Column(Modifier.fillMaxWidth().background(WarningFooterFill).padding(start = 14.dp, end = 14.dp, top = 13.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        book?.let { WarningFilledButton(it, Icons.Rounded.EditCalendar, WarningBookFill, "$tag.book", onClick = onBook) }
        WarningFooterButtons(links + listOfNotNull(dismiss))
        val said = gate.takeIf { dismissible && it != reasonGiven }
        said?.let { GateReason(it, "$tag.dismiss") }
        if (linksUnanswered && said != ActionGate.RulesUnavailable) GateReason(ActionGate.RulesUnavailable, "$tag.links")
    }
}

/** The cards other than a clash's with "Open daily overview", as on the iPhone. */
private val OPENS_DAY = setOf(NoticeRow.UNBOOKED, NoticeRow.LEAVE)

/**
 * A row whose card the rulebook did not answer for: the row's own title (an unbooked row has none) and message, a
 * material row's job (`projectLabel`), the day when it has one, and "Couldn't load the rules — try again" where Dismiss
 * would be. TalkBack reads the card as one item, then its Try again.
 */
@Composable
internal fun NoticeRowView(row: NoticeRow) {
    val tag = "warnings.notice.${row.key}"
    WarningCardShell(tag) {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            WarningCardHeader(row.title, row.severity, badgeWords(row.severity), warningHeader(row.severity, row.kind), tag)
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(row.message, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("$tag.message"))
                row.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                    Text(detail, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("$tag.detail"))
                }
                if (row.dayKey.isNotEmpty()) {
                    Text(ScheduleFormat.fullDay(row.dayKey), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.day"))
                }
            }
        }
        // Outside the item read as one, so the button can be reached.
        if (row.rule != null) RulesUnavailableRow(tag, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.bodySmall, wordsTag = "$tag.noRules")
    }
}
