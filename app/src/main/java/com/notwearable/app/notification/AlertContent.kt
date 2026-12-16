package com.notwearable.app.notification

/** What an alert says: the whole text or a short version, or nothing but "New notification". */
object AlertContent {
    /** Shown instead of the sender, title and text when details are hidden. */
    const val HIDDEN_TEXT = "New notification"

    /** The short version of a message is at most this many characters. */
    const val SHORT_LENGTH = 40

    /** [text] as the alert shows it: all of it when [full], else the first words. */
    fun text(text: String, full: Boolean): String = if (full) text else short(text)

    /** One line of at most [SHORT_LENGTH] characters, cut at a space when there's one near the end. */
    fun short(text: String): String {
        val line = text.trim().replace(Regex("\\s+"), " ")
        if (line.length <= SHORT_LENGTH) return line
        var cut = line.substring(0, SHORT_LENGTH - 1)
        val space = cut.lastIndexOf(' ')
        if (space >= SHORT_LENGTH / 2) cut = cut.substring(0, space)
        // Not in the middle of an emoji
        if (cut.isNotEmpty() && cut.last().isHighSurrogate()) cut = cut.dropLast(1)
        return cut.trimEnd() + "…"
    }

    /** Long text gets the expanding layout, but only when it's shown whole. */
    fun expands(text: String, full: Boolean): Boolean = full && text.length > 40

    /** Hidden until the user taps it: every one of [uids] has to have been tapped. */
    fun isHidden(hideDetails: Boolean, uids: Collection<UInt>, revealed: Set<UInt>): Boolean =
        hideDetails && !revealed.containsAll(uids)
}
