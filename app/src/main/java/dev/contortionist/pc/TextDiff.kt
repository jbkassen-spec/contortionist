package dev.contortionist.pc

/** What the PC must do so its text matches the phone's: delete some characters, then type some. */
data class TextEdit(val backspaces: Int, val typed: String)

fun textEdit(before: String, after: String): TextEdit {
    var same = before.commonPrefixWith(after).length
    // Never split an emoji's surrogate pair.
    if (same > 0 && before[same - 1].isHighSurrogate()) same--
    val removed = before.substring(same)
    return TextEdit(removed.codePointCount(0, removed.length), after.substring(same))
}
