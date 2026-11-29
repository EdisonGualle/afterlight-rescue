package app.afterlight.rescue.data

// Pure text helpers, kept apart from Android classes so JVM unit tests can use them.

/** Cuts [value] to at most [maxBytes] of UTF-8 without splitting a character. Lone surrogates are dropped. */
fun truncateUtf8(value: String, maxBytes: Int): String {
    val out = StringBuilder()
    var used = 0
    var i = 0
    while (i < value.length) {
        val codePoint = value.codePointAt(i)
        val chars = Character.charCount(codePoint)
        if (chars == 1 && Character.isSurrogate(value[i])) { i++; continue }
        val bytes = String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8).size
        if (used + bytes > maxBytes) break
        out.appendCodePoint(codePoint)
        used += bytes
        i += chars
    }
    return out.toString()
}

/** E.164 check shared with the server (RegistrationContact.PHONE). */
fun isE164(phone: String): Boolean = app.afterlight.protocol.RegistrationContact.PHONE.matches(phone)
