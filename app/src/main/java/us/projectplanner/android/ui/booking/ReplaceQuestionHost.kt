package us.projectplanner.android.ui.booking

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import us.projectplanner.android.data.ReplaceQuestions
import us.projectplanner.android.rulebook.ReplaceSignedQuestion
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.AlertDialog
import javax.inject.Inject

@HiltViewModel
class ReplaceQuestionViewModel @Inject constructor(internal val questions: ReplaceQuestions) : ViewModel()

/** The question before a Replace of a booking on a signed timesheet, over the app (not while the app lock covers it). */
@Composable
fun ReplaceQuestionHost(viewModel: ReplaceQuestionViewModel = hiltViewModel()) {
    val asked by viewModel.questions.open.collectAsStateWithLifecycle()
    val shown = asked ?: return
    if (LocalAppLockCovering.current) return
    ReplaceQuestion(shown.question) { viewModel.questions.answer(shown, it) }
}

/** The rulebook's words and its two buttons. Back, or a tap beside it, is Cancel. */
@Composable
internal fun ReplaceQuestion(question: ReplaceSignedQuestion, onAnswer: (Boolean) -> Unit) = AlertDialog(
    onDismissRequest = { onAnswer(false) },
    text = { Text(question.message, modifier = Modifier.testTag("booking.replaceQuestion.message")) },
    confirmButton = {
        TextButton(onClick = { onAnswer(true) }, modifier = Modifier.testTag("booking.replaceQuestion.ok")) { Text(question.confirmLabel) }
    },
    dismissButton = {
        TextButton(onClick = { onAnswer(false) }, modifier = Modifier.testTag("booking.replaceQuestion.cancel")) { Text(question.cancelLabel) }
    },
    modifier = Modifier.testTag("booking.replaceQuestion"),
)
