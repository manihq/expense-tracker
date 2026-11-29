package io.github.manihq.expenseagent.agent

import kotlinx.coroutines.flow.Flow

/** A message in the provider-neutral format the agent sends to the model. */
sealed interface LlmMessage {
    data class System(val content: String) : LlmMessage
    data class User(val content: String) : LlmMessage
    data class Assistant(val content: String, val toolCalls: List<ToolCall> = emptyList()) : LlmMessage
    data class Tool(val toolCallId: String, val content: String) : LlmMessage
}

data class ToolCall(val id: String, val name: String, val argumentsJson: String)

/** A tool the model may call: name, description and JSON-schema parameters (as a decoded map). */
data class ToolSpec(val name: String, val description: String, val parameters: Map<String, Any?>)

/** Pieces of a streamed completion. Tool-call fragments are keyed by index, as in the OpenAI API. */
sealed interface LlmChunk {
    data class Text(val delta: String) : LlmChunk
    data class ToolCallDelta(val index: Int, val id: String?, val name: String?, val argumentsDelta: String?) : LlmChunk
    data class Finished(val reason: String?) : LlmChunk
}

interface LlmClient {
    /** True when a model and credentials are configured; otherwise the agent works offline. */
    val isConfigured: Boolean

    fun stream(messages: List<LlmMessage>, tools: List<ToolSpec>): Flow<LlmChunk>
}

/** Rebuilds complete tool calls from streamed fragments. */
class ToolCallAccumulator {
    private class Partial(var id: String? = null, var name: String? = null, val args: StringBuilder = StringBuilder())

    private val partials = sortedMapOf<Int, Partial>()

    fun add(delta: LlmChunk.ToolCallDelta) {
        val p = partials.getOrPut(delta.index) { Partial() }
        delta.id?.let { p.id = it }
        delta.name?.let { p.name = (p.name ?: "") + it }
        delta.argumentsDelta?.let { p.args.append(it) }
    }

    fun build(): List<ToolCall> = partials.map { (index, p) ->
        ToolCall(id = p.id ?: "call_$index", name = p.name.orEmpty(), argumentsJson = p.args.toString().ifBlank { "{}" })
    }
}
