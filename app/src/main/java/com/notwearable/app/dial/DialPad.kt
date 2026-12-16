package com.notwearable.app.dial

/**
 * What the keypad types and how a number is cleaned before it is called or texted. Numbers can
 * come with +, spaces, dashes, brackets, * and #, and in Arabic or Persian digits; the iPhone
 * is only ever given plain ASCII ones. Pure logic, no Android.
 */
object DialPad {

    /** Long enough for any number with a country code, and for a short code like *#06#. */
    const val MAX_LENGTH = 32

    /** The keys as rows of a phone's keypad. */
    val ROWS = listOf("123", "456", "789", "*0#")

    /** Only the digits of [raw], as ASCII 0-9 whatever script they were written in. */
    fun digitsOf(raw: String): String = buildString {
        for (c in raw) {
            val d = Character.digit(c, 10)
            if (d >= 0) append('0' + d)
        }
    }

    /**
     * The number to dial: ASCII digits, * and #, and a + at the very start. Spaces, dashes,
     * dots and brackets go. Anything after a pause or wait (, or ;) is dropped, because the
     * hands-free link can't send those on.
     */
    fun clean(raw: String): String {
        val out = StringBuilder()
        for (c in raw.trim()) {
            if (c == ',' || c == ';') break
            val d = Character.digit(c, 10)
            when {
                c == '+' -> if (out.isEmpty()) out.append('+')
                c == '*' || c == '#' -> out.append(c)
                d >= 0 -> out.append('0' + d)
            }
            if (out.length >= MAX_LENGTH) break
        }
        return out.toString()
    }

    /** Something worth calling: at least one digit (so "*#06#" counts, a lone "#" doesn't). */
    fun isDialable(clean: String): Boolean = clean.any { it in '0'..'9' }

    /** The number to text, or null: a text needs a real number, so no * or #, and 3 digits or more. */
    fun forMessage(raw: String): String? {
        val number = clean(raw)
        if ('*' in number || '#' in number) return null
        return number.takeIf { digitsOf(it).length >= 3 }
    }

    /** The number after one more key. A + only goes first, and nothing goes past [MAX_LENGTH]. */
    fun press(current: String, key: Char): String {
        if (current.length >= MAX_LENGTH) return current
        return when {
            key in '0'..'9' || key == '*' || key == '#' -> current + key
            key == '+' -> if (current.isEmpty()) "+" else current
            else -> current
        }
    }

    /** Holding 0 starts an international number; later on it is just a 0. */
    fun pressZeroLong(current: String): String = if (current.isEmpty()) press(current, '+') else press(current, '0')

    fun backspace(current: String): String = current.dropLast(1)

    /** The end of a long number, which is what matters while typing, with … for what's cut. */
    fun visible(number: String, max: Int = 14): String =
        if (number.length <= max) number else "…" + number.takeLast(max - 1)

    /**
     * Numbers the watch won't dial. Emergency calls through the hands-free link and the
     * iPhone aren't reliable (the watch's phone app may route them itself, and the call may
     * not leave the iPhone), so it's better to say so than to let someone wait for a call that
     * doesn't come. A short list of the best-known ones, not a promise to catch every one.
     */
    fun isEmergency(clean: String): Boolean = clean.removePrefix("+") in EMERGENCY

    private val EMERGENCY = setOf(
        "112", "911", "999", "000", "110", "119", "118", "122", "997", "998", "100", "101", "102", "108",
        "15", "17", "18", "144", "133"
    )
}
