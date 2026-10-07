package com.wingman.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ActionLogEncodingTest {

    @Test
    fun `raw outputs are kept verbatim, even broken JSON`() {
        val raw = listOf("{\"actions\":[{\"type\":\"complete_task\",\"taskId\":12}}}", "```json\n{\"actions\":[]}\n```")
        val json = Json.parseToJsonElement(encodeModelOutputs(raw)).jsonObject
        assertEquals(raw, json.getValue("outputs").jsonArray.map { it.jsonPrimitive.content })
        assertFalse("errors" in json)
        assertFalse("notes" in json)
    }

    @Test
    fun `errors and guard notes are added when there are any`() {
        val json = Json.parseToJsonElement(
            encodeModelOutputs(emptyList(), errors = listOf("timeout"), notes = listOf("complete_task#15 → clarify")),
        ).jsonObject
        assertEquals(0, json.getValue("outputs").jsonArray.size)
        assertEquals("timeout", json.getValue("errors").jsonArray.single().jsonPrimitive.content)
        assertEquals("complete_task#15 → clarify", json.getValue("notes").jsonArray.single().jsonPrimitive.content)
    }
}
