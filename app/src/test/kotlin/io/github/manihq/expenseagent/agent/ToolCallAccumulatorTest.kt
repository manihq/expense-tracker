package io.github.manihq.expenseagent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolCallAccumulatorTest {

    @Test
    fun `nothing streamed means no tool calls`() {
        assertTrue(ToolCallAccumulator().build().isEmpty())
    }

    @Test
    fun `joins fragments of one call`() {
        val acc = ToolCallAccumulator()
        acc.add(LlmChunk.ToolCallDelta(index = 0, id = "call_a", name = "log_", argumentsDelta = "{\"amount\":"))
        acc.add(LlmChunk.ToolCallDelta(index = 0, id = null, name = "expense", argumentsDelta = "45}"))

        assertEquals(listOf(ToolCall("call_a", "log_expense", "{\"amount\":45}")), acc.build())
    }

    @Test
    fun `interleaved calls are rebuilt in index order`() {
        val acc = ToolCallAccumulator()
        acc.add(LlmChunk.ToolCallDelta(index = 1, id = "b", name = "set_budget", argumentsDelta = "{\"x\":"))
        acc.add(LlmChunk.ToolCallDelta(index = 0, id = "a", name = "log_expense", argumentsDelta = "{}"))
        acc.add(LlmChunk.ToolCallDelta(index = 1, id = null, name = null, argumentsDelta = "1}"))

        assertEquals(
            listOf(ToolCall("a", "log_expense", "{}"), ToolCall("b", "set_budget", "{\"x\":1}")),
            acc.build(),
        )
    }

    @Test
    fun `missing ids and arguments get safe defaults`() {
        val acc = ToolCallAccumulator()
        acc.add(LlmChunk.ToolCallDelta(index = 3, id = null, name = "undo_last_expense", argumentsDelta = null))
        acc.add(LlmChunk.ToolCallDelta(index = 4, id = null, name = null, argumentsDelta = "  "))

        assertEquals(
            listOf(ToolCall("call_3", "undo_last_expense", "{}"), ToolCall("call_4", "", "{}")),
            acc.build(),
        )
    }
}
