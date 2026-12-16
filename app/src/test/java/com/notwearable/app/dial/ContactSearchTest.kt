package com.notwearable.app.dial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactSearchTest {

    private data class Person(val name: String, val phones: List<String> = emptyList())

    private fun index(vararg people: Person) = SearchIndex(people.toList(), { it.name }, { it.phones })

    private fun SearchIndex<Person>.names(query: String) = search(query).map { it.name }

    @Test
    fun ignoresCaseAndAccents() {
        val index = index(Person("Zoë Ångström"), Person("Jose Alvarez"), Person("Søren Łukasz"))
        assertEquals(listOf("Zoë Ångström"), index.names("zoe angs"))
        assertEquals(listOf("Jose Alvarez"), index.names("JOSÉ"))
        assertEquals(listOf("Søren Łukasz"), index.names("soren luk"))
    }

    @Test
    fun findsAnyPartAndRanksStartsFirst() {
        val index = index(Person("Amalia Stone"), Person("Kamal"), Person("Mal Reynolds"), Person("Sam Malone"))
        assertEquals(listOf("Mal Reynolds", "Sam Malone", "Amalia Stone", "Kamal"), index.names("mal"))
        assertEquals(listOf("Sam Malone"), index.names("mal sam"))
    }

    @Test
    fun findsArabicNames() {
        val index = index(Person("أَحْمَد عَلي"), Person("فاطمة"), Person("Omar"))
        assertEquals(listOf("أَحْمَد عَلي"), index.names("احمد"))
        assertEquals(listOf("فاطمة"), index.names("فاطمه"))
    }

    @Test
    fun findsByNumberAcrossFormats() {
        val index = index(Person("A", listOf("+971 50 123 4567")), Person("B", listOf("04 222 3333")))
        assertEquals(listOf("A"), index.names("050 123"))
        assertEquals(listOf("A"), index.names("+97150"))
        assertEquals(listOf("A"), index.names("4567"))
        assertEquals(listOf("B"), index.names("٢٢٢"))
        assertEquals(emptyList<String>(), index.names("999999"))
    }

    @Test
    fun tellsNumbersFromNames() {
        assertTrue(SearchIndex.looksLikeNumber("+971 (50)"))
        assertFalse(SearchIndex.looksLikeNumber("7-Eleven"))
        assertFalse(SearchIndex.looksLikeNumber("+"))
    }

    @Test
    fun limitsResults() {
        val people = List(3000) { Person("Contact $it") }
        val index = SearchIndex(people, { it.name }, { it.phones })
        assertEquals(50, index.search("contact").size)
        assertEquals("Contact 2999", index.search("2999 contact").single().name)
    }
}
