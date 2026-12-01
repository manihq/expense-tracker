package io.github.manihq.expenseagent.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryTest {

    @Test
    fun `missing values fall back to OTHER`() {
        assertEquals(Category.OTHER, Category.from(null))
        assertEquals(Category.OTHER, Category.from(""))
        assertEquals(Category.OTHER, Category.from("   "))
    }

    @Test
    fun `matches enum names case-insensitively`() {
        assertEquals(Category.FOOD, Category.from("food"))
        assertEquals(Category.TRANSPORT, Category.from("  TRANSPORT "))
        assertEquals(Category.ENTERTAINMENT, Category.from("Entertainment"))
    }

    @Test
    fun `matches full labels and single label words`() {
        assertEquals(Category.FOOD, Category.from("Food & dining"))
        assertEquals(Category.FOOD, Category.from("dining"))
        assertEquals(Category.BILLS, Category.from("Bills"))
        assertEquals(Category.BILLS, Category.from("utilities"))
    }

    @Test
    fun `unknown values fall back to OTHER`() {
        assertEquals(Category.OTHER, Category.from("crypto"))
        assertEquals(Category.OTHER, Category.from("&"))
    }

    @Test
    fun `every category except OTHER has keywords for the offline parser`() {
        Category.entries.filter { it != Category.OTHER }.forEach { assertTrue("${it.name} has no keywords", it.keywords.isNotEmpty()) }
        assertTrue(Category.OTHER.keywords.isEmpty())
    }

    @Test
    fun `labels are unique`() {
        assertEquals(Category.entries.size, Category.entries.map { it.label }.toSet().size)
    }
}
