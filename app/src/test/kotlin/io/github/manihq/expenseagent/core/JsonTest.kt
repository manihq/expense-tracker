package io.github.manihq.expenseagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonTest {

    @Suppress("UNCHECKED_CAST")
    private fun obj(text: String) = Json.parse(text) as Map<String, Any?>

    @Test
    fun `parses every value type`() {
        val value = obj("""{"s":"hi","i":42,"neg":-3,"d":1.5,"e":1e3,"t":true,"f":false,"n":null,"a":[1,"x"],"o":{"k":"v"}}""")

        assertEquals("hi", value["s"])
        assertEquals(42L, value["i"])
        assertEquals(-3L, value["neg"])
        assertEquals(1.5, value["d"])
        assertEquals(1000.0, value["e"])
        assertEquals(true, value["t"])
        assertEquals(false, value["f"])
        assertTrue(value.containsKey("n"))
        assertNull(value["n"])
        assertEquals(listOf(1L, "x"), value["a"])
        assertEquals(mapOf("k" to "v"), value["o"])
    }

    @Test
    fun `keeps key order and tolerates whitespace`() {
        val value = obj(" {\n \"b\" : 1 ,\t\"a\" : [ ] , \"c\" : { } } ")
        assertEquals(listOf("b", "a", "c"), value.keys.toList())
        assertEquals(emptyList<Any?>(), value["a"])
        assertEquals(emptyMap<String, Any?>(), value["c"])
    }

    @Test
    fun `decodes string escapes`() {
        assertEquals("a\"b\\c/d\n\t\r\bA", Json.parse(""""a\"b\\c\/d\n\t\r\b\u0041""""))
    }

    @Test
    fun `numbers too large for Long become doubles`() {
        assertEquals(1.0E20, Json.parse("100000000000000000000"))
    }

    @Test
    fun `malformed input throws ParseException`() {
        listOf("", "{", "[1,]", "{\"a\" 1}", "{a:1}", "\"unterminated", "{\"a\":1} trailing", "tru", "\"bad \\q escape\"", "@")
            .forEach { input -> assertThrows("input: $input", Json.ParseException::class.java) { Json.parse(input) } }
    }

    @Test
    fun `writes compact JSON`() {
        val written = Json.write(linkedMapOf("a" to 1, "b" to listOf(true, null), "c" to "x\"y\n", "d" to 2.5), indent = false)
        assertEquals("""{"a":1,"b":[true,null],"c":"x\"y\n","d":2.5}""", written)
    }

    @Test
    fun `writes indented JSON with short number lists inline`() {
        assertEquals("{\n  \"a\": [1, 2]\n}", Json.write(mapOf("a" to listOf(1, 2))))
        assertEquals("{}", Json.write(emptyMap<String, Any?>()))
        assertEquals("[]", Json.write(emptyList<Any?>()))
    }

    @Test
    fun `writes edge-case values safely`() {
        assertEquals("null", Json.write(Double.NaN, indent = false))
        assertEquals("1.5", Json.write(1.5f, indent = false))
        assertEquals("7", Json.write(7, indent = false))
        assertEquals("\"\\u0001\"", Json.write("\u0001", indent = false))
        assertEquals("\"WEEK\"", Json.write(StringBuilder("WEEK"), indent = false)) // unknown types become strings
    }

    @Test
    fun `round trips nested structures`() {
        val original = linkedMapOf<String, Any?>(
            "name" to "Lunch \"with\" client",
            "amount" to 4500L,
            "tags" to listOf("food", "work", "client", "lunch", "five"),
            "nested" to linkedMapOf("ok" to true, "none" to null),
        )
        assertEquals(original, Json.parse(Json.write(original)))
        assertEquals(original, Json.parse(Json.write(original, indent = false)))
    }

    @Test
    fun `typed accessors read values with sensible defaults`() {
        val value = obj("""{"s":"x","n":5,"d":2.5,"b":true,"o":{"k":1},"l":[1]}""")

        assertEquals("x", value.str("s"))
        assertThrows(Json.ParseException::class.java) { value.str("missing") }
        assertEquals("x", value.strOrNull("s"))
        assertNull(value.strOrNull("n"))
        assertEquals(5L, value.long("n"))
        assertEquals(0L, value.long("missing"))
        assertEquals(5L, value.longOrNull("n"))
        assertNull(value.longOrNull("missing"))
        assertTrue(value.bool("b"))
        assertFalse(value.bool("missing"))
        assertEquals(mapOf("k" to 1L), value.obj("o"))
        assertEquals(emptyMap<String, Any?>(), value.obj("missing"))
        assertEquals(listOf(1L), value.list("l"))
        assertEquals(emptyList<Any?>(), value.list("missing"))
        assertEquals(2.5, value.doubleOrNull("d")!!, 0.0)
        assertNull(value.doubleOrNull("missing"))
    }
}
