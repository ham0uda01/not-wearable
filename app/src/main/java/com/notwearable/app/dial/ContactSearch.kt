package com.notwearable.app.dial

import java.text.Normalizer

/** Text as it is compared when searching: no accents, no case, Arabic spellings made alike. */
object SearchText {

    fun fold(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFKD)
        val out = StringBuilder(decomposed.length)
        for (c in decomposed) {
            val type = Character.getType(c)
            when {
                // Accents, Arabic vowel marks and the like
                type == Character.NON_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt() ||
                    type == Character.COMBINING_SPACING_MARK.toInt() -> Unit
                c == 'ـ' -> Unit // Arabic tatweel, the stretch between letters
                c == 'أ' || c == 'إ' || c == 'آ' || c == 'ٱ' -> out.append('ا')
                c == 'ى' || c == 'ی' -> out.append('ي')
                c == 'ة' -> out.append('ه')
                c == 'ک' -> out.append('ك')
                c == 'ø' || c == 'Ø' -> out.append('o')
                c == 'đ' || c == 'Đ' -> out.append('d')
                c == 'ł' || c == 'Ł' -> out.append('l')
                c == 'ı' -> out.append('i')
                Character.digit(c, 10) >= 0 -> out.append('0' + Character.digit(c, 10))
                else -> out.append(c.lowercaseChar())
            }
        }
        return out.toString()
    }
}

/**
 * Finds contacts by any part of the name (accents and case ignored) or by number. Built once
 * per copy of the contacts, so each key typed only runs through ready-made strings: a few
 * thousand contacts take well under a millisecond a search. Results keep the contacts' own
 * order within each rank: names starting with the search first, then words starting with it,
 * then the rest.
 */
class SearchIndex<T>(
    private val items: List<T>,
    name: (T) -> String,
    numbers: (T) -> List<String>
) {
    private val names: Array<String> = Array(items.size) { SearchText.fold(name(items[it])) }
    private val numberDigits: Array<List<String>> =
        Array(items.size) { i -> numbers(items[i]).map { DialPad.digitsOf(it) }.filter { it.isNotEmpty() } }

    fun search(query: String, limit: Int = 50): List<T> {
        val q = query.trim()
        if (q.isEmpty()) return items.take(limit)
        return if (looksLikeNumber(q)) byNumber(q, limit) else byName(q, limit)
    }

    private fun byName(query: String, limit: Int): List<T> {
        val tokens = SearchText.fold(query).split(SPACES).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val whole = tokens.joinToString(" ")
        val ranks = List(3) { ArrayList<T>() }
        for (i in items.indices) {
            val name = names[i]
            if (tokens.any { it !in name }) continue
            val rank = when {
                name.startsWith(whole) -> 0
                else -> {
                    val words = name.split(SPACES)
                    if (tokens.all { t -> words.any { it.startsWith(t) } }) 1 else 2
                }
            }
            ranks[rank].add(items[i])
        }
        return ranks.flatten().take(limit)
    }

    private fun byNumber(query: String, limit: Int): List<T> {
        val typed = DialPad.digitsOf(query)
        if (typed.isEmpty()) return emptyList()
        // 050… is how +971 50… is dialled at home
        val local = typed.trimStart('0').takeIf { it.length >= 2 } ?: typed
        val first = ArrayList<T>()
        val rest = ArrayList<T>()
        for (i in items.indices) {
            val digits = numberDigits[i]
            if (digits.none { local in it }) continue
            if (digits.any { it.startsWith(typed) || it.startsWith(local) || it.endsWith(local) }) first.add(items[i])
            else rest.add(items[i])
        }
        return (first + rest).take(limit)
    }

    companion object {
        private val SPACES = Regex("\\s+")

        /** A number, not a name: only digits and the usual number punctuation. */
        fun looksLikeNumber(query: String): Boolean =
            query.any { Character.digit(it, 10) >= 0 } &&
                query.all { Character.digit(it, 10) >= 0 || it in " +-().*#" }
    }
}
