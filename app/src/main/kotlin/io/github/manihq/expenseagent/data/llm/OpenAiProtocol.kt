package io.github.manihq.expenseagent.data.llm

import io.github.manihq.expenseagent.agent.LlmChunk
import io.github.manihq.expenseagent.agent.LlmMessage
import io.github.manihq.expenseagent.agent.ToolSpec
import io.github.manihq.expenseagent.core.Json
import io.github.manihq.expenseagent.core.list
import io.github.manihq.expenseagent.core.obj
import io.github.manihq.expenseagent.core.strOrNull

/**
 * The OpenAI Chat Completions wire format (also served by Groq, OpenRouter, Together,
 * Ollama, LM Studio and others), kept free of networking so it can be unit tested.
 */
object OpenAiProtocol {

    fun requestBody(model: String, messages: List<LlmMessage>, tools: List<ToolSpec>): String = Json.write(
        linkedMapOf(
            "model" to model,
            "stream" to true,
            "temperature" to 0.2,
            "messages" to messages.map(::encode),
            "tools" to tools.map { mapOf("type" to "function", "function" to mapOf("name" to it.name, "description" to it.description, "parameters" to it.parameters)) },
        ),
        indent = false,
    )

    private fun encode(message: LlmMessage): Map<String, Any?> = when (message) {
        is LlmMessage.System -> mapOf("role" to "system", "content" to message.content)
        is LlmMessage.User -> mapOf("role" to "user", "content" to message.content)
        is LlmMessage.Assistant -> buildMap {
            put("role", "assistant")
            put("content", message.content.ifEmpty { null })
            if (message.toolCalls.isNotEmpty()) {
                put("tool_calls", message.toolCalls.map { mapOf("id" to it.id, "type" to "function", "function" to mapOf("name" to it.name, "arguments" to it.argumentsJson)) })
            }
        }
        is LlmMessage.Tool -> mapOf("role" to "tool", "tool_call_id" to message.toolCallId, "content" to message.content)
    }

    /**
     * Decodes one server-sent-events line. Returns null for lines that carry nothing
     * (comments, blank keep-alives) and [Done] for the `[DONE]` sentinel.
     */
    fun decodeLine(line: String): List<LlmChunk>? {
        if (!line.startsWith("data:")) return null
        val payload = line.removePrefix("data:").trim()
        if (payload.isEmpty()) return null
        if (payload == "[DONE]") return Done
        @Suppress("UNCHECKED_CAST")
        val root = Json.parse(payload) as? Map<String, Any?> ?: return null
        root.obj("error").strOrNull("message")?.let { throw LlmException(it) }
        val chunks = mutableListOf<LlmChunk>()
        for (item in root.list("choices")) {
            @Suppress("UNCHECKED_CAST")
            val choice = item as? Map<String, Any?> ?: continue
            val delta = choice.obj("delta")
            delta.strOrNull("content")?.takeIf { it.isNotEmpty() }?.let { chunks += LlmChunk.Text(it) }
            for (callItem in delta.list("tool_calls")) {
                @Suppress("UNCHECKED_CAST")
                val call = callItem as? Map<String, Any?> ?: continue
                val function = call.obj("function")
                chunks += LlmChunk.ToolCallDelta(
                    index = (call["index"] as? Number)?.toInt() ?: 0,
                    id = call.strOrNull("id"),
                    name = function.strOrNull("name"),
                    argumentsDelta = function.strOrNull("arguments"),
                )
            }
            choice.strOrNull("finish_reason")?.let { chunks += LlmChunk.Finished(it) }
        }
        return chunks
    }

    /** Marker list returned for `data: [DONE]`. */
    val Done: List<LlmChunk> = listOf(LlmChunk.Finished("done"))

    /** Pulls a readable message out of an error response body. */
    fun errorMessage(code: Int, body: String): String {
        val message = runCatching {
            @Suppress("UNCHECKED_CAST")
            (Json.parse(body) as? Map<String, Any?>)?.obj("error")?.strOrNull("message")
        }.getOrNull()
        return when (code) {
            401 -> "The API key was rejected. Check it in Settings."
            429 -> "Rate limited by the model provider. Try again in a moment."
            else -> message ?: "Model request failed (HTTP $code)."
        }
    }
}

class LlmException(message: String) : Exception(message)
