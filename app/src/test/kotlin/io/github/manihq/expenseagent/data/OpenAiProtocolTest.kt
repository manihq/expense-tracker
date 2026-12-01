package io.github.manihq.expenseagent.data

import io.github.manihq.expenseagent.agent.LlmChunk
import io.github.manihq.expenseagent.agent.LlmMessage
import io.github.manihq.expenseagent.agent.ToolSpec
import io.github.manihq.expenseagent.core.Json
import io.github.manihq.expenseagent.data.llm.OpenAiProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenAiProtocolTest {

    @Test
    fun `error messages prefer friendly text for auth and rate limits`() {
        assertEquals("The API key was rejected. Check it in Settings.", OpenAiProtocol.errorMessage(401, """{"error":{"message":"bad key"}}"""))
        assertEquals("Rate limited by the model provider. Try again in a moment.", OpenAiProtocol.errorMessage(429, ""))
    }

    @Test
    fun `other errors use the provider message, or the status code`() {
        assertEquals("model not found", OpenAiProtocol.errorMessage(404, """{"error":{"message":"model not found"}}"""))
        assertEquals("Model request failed (HTTP 500).", OpenAiProtocol.errorMessage(500, "<html>oops</html>"))
        assertEquals("Model request failed (HTTP 503).", OpenAiProtocol.errorMessage(503, "{}"))
    }

    @Test
    fun `the DONE sentinel and non-data lines are recognised`() {
        assertEquals(OpenAiProtocol.Done, OpenAiProtocol.decodeLine("data: [DONE]"))
        assertNull(OpenAiProtocol.decodeLine("event: message"))
        assertNull(OpenAiProtocol.decodeLine("data:   "))
    }

    @Test
    fun `decodes text, empty deltas and finish reasons`() {
        assertEquals(
            listOf(LlmChunk.Text("Hi"), LlmChunk.Finished("stop")),
            OpenAiProtocol.decodeLine("""data: {"choices":[{"delta":{"content":"Hi"},"finish_reason":"stop"}]}"""),
        )
        assertEquals(emptyList<LlmChunk>(), OpenAiProtocol.decodeLine("""data: {"choices":[{"delta":{"content":""}}]}"""))
    }

    @Test
    fun `request body asks for a low-temperature stream with the tools`() {
        val body = OpenAiProtocol.requestBody(
            model = "gpt-4o-mini",
            messages = listOf(LlmMessage.System("be brief"), LlmMessage.User("hi"), LlmMessage.Assistant("")),
            tools = listOf(ToolSpec("undo_last_expense", "Undo", mapOf("type" to "object"))),
        )

        @Suppress("UNCHECKED_CAST")
        val json = Json.parse(body) as Map<String, Any?>
        assertEquals("gpt-4o-mini", json["model"])
        assertEquals(true, json["stream"])
        assertEquals(0.2, json["temperature"])
        @Suppress("UNCHECKED_CAST")
        val messages = json["messages"] as List<Map<String, Any?>>
        assertEquals(listOf("system", "user", "assistant"), messages.map { it["role"] })
        // An empty assistant message is sent as null content, which every provider accepts.
        assertNull(messages.last()["content"])
        @Suppress("UNCHECKED_CAST")
        val tool = (json["tools"] as List<Map<String, Any?>>).single()
        assertEquals("function", tool["type"])
        assertEquals(mapOf("name" to "undo_last_expense", "description" to "Undo", "parameters" to mapOf("type" to "object")), tool["function"])
    }
}
