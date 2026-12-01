package io.github.manihq.expenseagent.data.llm

import io.github.manihq.expenseagent.agent.LlmChunk
import io.github.manihq.expenseagent.agent.LlmClient
import io.github.manihq.expenseagent.agent.LlmMessage
import io.github.manihq.expenseagent.agent.ToolSpec
import io.github.manihq.expenseagent.data.settings.AppSettings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Streams chat completions over server-sent events from any OpenAI-compatible endpoint. */
class OpenAiCompatibleClient(
    private val http: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val settings: () -> AppSettings,
) : LlmClient {

    override val isConfigured: Boolean get() = settings().modelConfigured

    override fun stream(messages: List<LlmMessage>, tools: List<ToolSpec>): Flow<LlmChunk> = flow {
        val config = settings()
        val request = Request.Builder()
            .url("${config.baseUrl.trimEnd('/')}/chat/completions")
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Accept", "text/event-stream")
            .post(OpenAiProtocol.requestBody(config.model, messages, tools).toRequestBody(JSON))
            .build()

        val call = http.newCall(request)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw LlmException(OpenAiProtocol.errorMessage(response.code, response.body?.string().orEmpty()))
                }
                val source = response.body?.source() ?: throw LlmException("Empty response from the model")
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line() ?: break
                    val chunks = OpenAiProtocol.decodeLine(line) ?: continue
                    if (chunks === OpenAiProtocol.Done) break
                    chunks.forEach { emit(it) }
                }
            }
        } finally {
            call.cancel() // stops the socket read if the collector was cancelled mid-stream
        }
    }.flowOn(ioDispatcher) // blocking socket reads; SSE parsing is cheap enough to stay here

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
