package us.projectplanner.android.ui.files

/** The longest name a file can have on the phone, in bytes: a longer one is not written at all. */
private const val NAME_BYTES = 255

/** Longer than this after the last dot, it is a part of the name and not a file's ending. */
private const val ENDING_LETTERS = 10

/**
 * [name] as the phone can keep it: one that is too long (a very long person's, job's or company's name in it) is cut before its
 * [ending] (".pdf"), never in the middle of a letter, and without a dot left before that ending. Any other name stays as it is.
 */
internal fun storableFileName(name: String, ending: String = endingOf(name)): String {
    if (name.toByteArray().size <= NAME_BYTES) return name
    var room = NAME_BYTES - ending.toByteArray().size
    val kept = StringBuilder()
    val body = name.removeSuffix(ending)
    var at = 0
    while (at < body.length) {
        val letter = String(Character.toChars(body.codePointAt(at)))
        room -= letter.toByteArray().size
        if (room < 0) break
        kept.append(letter)
        at += letter.length
    }
    return kept.trimEnd('.', ' ').toString() + ending
}

private fun endingOf(name: String): String = name.substringAfterLast('.', "").takeIf { it.length in 1..ENDING_LETTERS }?.let { ".$it" }.orEmpty()
