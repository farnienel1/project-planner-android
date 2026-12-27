package android.text

/** Android's own, for tests without a phone: Firebase's exceptions ask it whether their words are empty. */
object TextUtils {
    @JvmStatic fun isEmpty(text: CharSequence?): Boolean = text.isNullOrEmpty()
}
