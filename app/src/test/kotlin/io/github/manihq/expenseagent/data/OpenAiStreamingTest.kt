package io.github.manihq.expenseagent.data

import io.github.manihq.expenseagent.agent.LlmChunk
import io.github.manihq.expenseagent.agent.LlmMessage
import io.github.manihq.expenseagent.agent.ToolCall
import io.github.manihq.expenseagent.agent.ToolCallAccumulator
import io.github.manihq.expenseagent.agent.ToolSpec
import io.github.manihq.expenseagent.core.Json
import io.github.manihq.expenseagent.data.llm.LlmException
import io.github.manihq.expenseagent.data.llm.OpenAiCompatibleClient
import io.github.manihq.expenseagent.data.llm.OpenAiProtocol
import io.github.manihq.expenseagent.data.settings.AppSettings
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OpenAiStreamingTest {

    private val server = MockWebServer()

    @Before fun start() = server.start()

    @After fun stop() = server.shutdown()

    private fun client(key: String = "sk-test") =
        OpenAiCompatibleClient(OkHttpClient()) { AppSettings(apiKey = key, baseUrl = server.url("/v1").toString(), model = "test-model") }

    private fun sse(vararg events: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n")

    @Test
    fun `streams text and tool call fragments from server-sent events`() = runTest {
        server.enqueue(
            sse(
                """{"choices":[{"index":0,"delta":{"role":"assistant","content":"Let me "}}]}""",
                """{"choices":[{"index":0,"delta":{"content":"log that."}}]}""",
                """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call_7","type":"function","function":{"name":"log_expense","arguments":"{\"amount\":"}}]}}]}""",
                """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":"45}"}}]}}]}""",
                """{"choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}""",
            ),
        )

        val chunks = client().stream(listOf(LlmMessage.User("Log 45")), emptyList()).toList()

        assertEquals("Let me log that.", chunks.filterIsInstance<LlmChunk.Text>().joinToString("") { it.delta })
        val accumulator = ToolCallAccumulator()
        chunks.filterIsInstance<LlmChunk.ToolCallDelta>().forEach(accumulator::add)
        assertEquals(listOf(ToolCall("call_7", "log_expense", """{"amount":45}""")), accumulator.build())

        val request = server.takeRequest()
        assertEquals("/v1/chat/completions", request.path)
        assertEquals("Bearer sk-test", request.getHeader("Authorization"))
        @Suppress("UNCHECKED_CAST")
        val body = Json.parse(request.body.readUtf8()) as Map<String, Any?>
        assertEquals(true, body["stream"])
        assertEquals("test-model", body["model"])
    }

    @Test
    fun `http errors become readable messages`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"bad key"}}"""))
        val error = runCatching { client().stream(listOf(LlmMessage.User("hi")), emptyList()).toList() }.exceptionOrNull()
        assertTrue(error is LlmException)
        assertEquals("The API key was rejected. Check it in Settings.", error!!.message)
    }

    @Test
    fun `is not configured without a key`() {
        assertEquals(false, client(key = "").isConfigured)
    }

    @Test
    fun `request encodes tool calls and tool results`() {
        val body = OpenAiProtocol.requestBody(
            "m",
            listOf(
                LlmMessage.Assistant("", listOf(ToolCall("c1", "log_expense", """{"amount":1}"""))),
                LlmMessage.Tool("c1", """{"status":"logged"}"""),
            ),
            listOf(ToolSpec("log_expense", "Log", mapOf("type" to "object"))),
        )
        @Suppress("UNCHECKED_CAST")
        val json = Json.parse(body) as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val messages = json["messages"] as List<Map<String, Any?>>
        assertNull(messages[0]["content"])
        assertEquals("c1", messages[1]["tool_call_id"])
        assertTrue(body.contains("\"type\":\"function\""))
    }

    @Test
    fun `ignores keep-alives and surfaces in-stream errors`() {
        assertNull(OpenAiProtocol.decodeLine(": ping"))
        assertNull(OpenAiProtocol.decodeLine(""))
        val error = runCatching { OpenAiProtocol.decodeLine("""data: {"error":{"message":"overloaded"}}""") }.exceptionOrNull()
        assertEquals("overloaded", error?.message)
    }
}
