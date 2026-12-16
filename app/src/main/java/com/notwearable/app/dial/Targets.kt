package com.notwearable.app.dial

/** A number or an email address a contact can be reached on: [label] as shown, [value] as used. */
data class DialTarget(val label: String, val value: String)

/** Which of a contact's numbers to offer. Two spellings of one number count once. */
object Targets {

    fun forCall(phones: List<String>): List<DialTarget> = phones.mapNotNull { raw ->
        val number = DialPad.clean(raw)
        if (DialPad.isDialable(number)) DialTarget(raw.trim(), number) else null
    }.distinctBy { it.value }

    /** Numbers a text can go to, then email addresses (iMessage). */
    fun forMessage(phones: List<String>, emails: List<String>): List<DialTarget> {
        val numbers = phones.mapNotNull { raw -> DialPad.forMessage(raw)?.let { DialTarget(raw.trim(), it) } }
        val addresses = emails.map { it.trim() }.filter { '@' in it && it.none(Char::isWhitespace) }
            .map { DialTarget(it, it) }
        return (numbers + addresses).distinctBy { it.value }
    }
}
