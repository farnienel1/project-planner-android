package us.projectplanner.android.ui.files

import android.content.ActivityNotFoundException
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import us.projectplanner.android.R

/** The phone's own photo or file picker, made by [rememberPhonePicker]. */
class PhonePicker<I> internal constructor(private val launcher: ActivityResultLauncher<I>, private val context: Context) {
    /** Opens the picker. A phone with none (its Files app switched off, as some company phones have it) says so. */
    fun launch(input: I) {
        try {
            launcher.launch(input)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.attach_no_picker, Toast.LENGTH_LONG).show()
        }
    }
}

/**
 * [rememberLauncherForActivityResult] for the pickers (`OpenDocument`, `PickVisualMedia` and the ones for several):
 * use this for them, because Android throws, and the app would stop, when no app on the phone can open one.
 */
@Composable
fun <I, O> rememberPhonePicker(contract: ActivityResultContract<I, O>, onResult: (O) -> Unit): PhonePicker<I> {
    val launcher = rememberLauncherForActivityResult(contract, onResult)
    val context = LocalContext.current
    return remember(launcher, context) { PhonePicker(launcher, context) }
}
