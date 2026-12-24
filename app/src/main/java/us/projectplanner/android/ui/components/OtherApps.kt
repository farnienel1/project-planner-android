package us.projectplanner.android.ui.components

import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes

/**
 * Runs [open], which hands a link or an address to another app. When no app on the phone takes it (its browser or mail
 * app switched off, as some company phones have it), says [nothingOpens]: a tap is never silent (launch check 7.7).
 */
internal fun openOrSay(context: Context, @StringRes nothingOpens: Int, say: (Context, Int) -> Unit = ::toast, open: () -> Unit) {
    if (runCatching(open).isFailure) say(context, nothingOpens)
}

private fun toast(context: Context, @StringRes message: Int) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()
