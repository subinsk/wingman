package com.wingman.app.ai.pipeline

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NormalizerTest {
    private fun ok(raw: String): JsonObject = (Normalizer.normalize(raw) as Normalizer.Result.Ok).obj

    private fun firstAction(raw: String) = (ok(raw)["actions"] as JsonArray)[0].jsonObject

    private val query = """{"type":"query","filter":"all"}"""

    @Test
    fun `strips code fences and prose around the JSON`() {
        assertEquals(1, (ok("```json\n{\"actions\":[$query]}\n```")["actions"] as JsonArray).size)
        assertEquals(1, (ok("Sure! {\"actions\":[$query]} hope that helps {\"x\":1}")["actions"] as JsonArray).size)
    }

    @Test
    fun `wraps a bare action or a bare list`() {
        assertEquals(setOf("actions"), ok(query).keys)
        assertEquals(setOf("actions"), ok("[$query, $query]").keys)
        // A dict with neither "actions" nor "type" stays as it is (validation rejects it).
        assertEquals(setOf("result"), ok("""{"result":"none"}""").keys)
    }

    @Test
    fun `coerces numeric-string ids and drops null changes`() {
        val a = firstAction("""{"type":"update_task","taskId":"12","changes":{"due":"2026-11-03","time":null,"notes":null}}""")
        assertEquals(12L, a["taskId"].longValueOrNull())
        assertEquals(setOf("due"), (a["changes"] as JsonObject).keys)
        assertTrue(firstAction("""{"type":"complete_task","taskId":"12a"}""")["taskId"].stringOrNull() == "12a")
    }

    @Test
    fun `canonical recurrence spelling only`() {
        assertEquals("WEEKLY:TUE,SAT", Normalizer.canonicalRecurrence("WEEKLY:SAT,TUE"))
        assertEquals("WEEKLY:MON,TUE,SAT", Normalizer.canonicalRecurrence("WEEKLY: sat, Tue,SAT,mon "))
        assertEquals("MONTHLY:5", Normalizer.canonicalRecurrence("MONTHLY:05"))
        assertEquals("MONTHLY:00", Normalizer.canonicalRecurrence("MONTHLY:00"))
        assertEquals("weekly:sat", Normalizer.canonicalRecurrence(" weekly:sat "))
        assertEquals("WEEKLY:SAT,XYZ", Normalizer.canonicalRecurrence("WEEKLY:SAT,XYZ"))
        val a = firstAction("""{"type":"update_task","taskId":12,"changes":{"recurrence":"MONTHLY:03"}}""")
        assertEquals(JsonPrimitive("MONTHLY:3"), (a["changes"] as JsonObject)["recurrence"])
    }

    @Test
    fun `repairs closers in the wrong order or missing at the end`() {
        assertEquals("""{"actions":[{"changes":{"due":"x"}}]}""", Normalizer.repairBrackets("""{"actions":[{"changes":{"due":"x"}}}"""))
        assertEquals("""{"a":[1]}""", Normalizer.repairBrackets("""{"a":[1"""))
        assertEquals("""{"a":"}]"}""", Normalizer.repairBrackets("""{"a":"}]"}"""))
        val a = firstAction("""{"actions":[{"type":"update_task","taskId":12,"changes":{"due":"2026-11-03"}}}""")
        assertEquals("update_task", a["type"].stringOrNull())
    }

    @Test
    fun `reports unusable output with the Python's messages`() {
        assertEquals(Normalizer.Result.Error("no JSON found"), Normalizer.normalize("I can't help with that."))
        assertEquals(Normalizer.Result.Error("no JSON found"), Normalizer.normalize(""))
        assertEquals(
            Normalizer.Result.Error("invalid JSON: Expecting ',' delimiter at 30"),
            Normalizer.normalize("""{"actions":[{"type":"clarify" "question":"x"}]}"""),
        )
        assertEquals(
            Normalizer.Result.Error("invalid JSON: Illegal trailing comma before end of object at 44"),
            Normalizer.normalize("""{"actions":[{"type":"clarify","question":"x",}]}"""),
        )
    }

    @Test
    fun `reads numbers like Python, int vs float`() {
        assertTrue(firstAction("""{"type":"complete_task","taskId":15}""")["taskId"].isIntegerLiteral())
        val f = firstAction("""{"type":"complete_task","taskId":15.0}""")["taskId"]
        assertTrue(!f.isIntegerLiteral() && f.isSchemaInteger())
        assertEquals("15.0", pyRepr(f))
        assertEquals("1e+16", pyFloatRepr(1e16))
        assertEquals("1.5e-05", pyFloatRepr(1.5e-5))
        assertEquals("123.25", pyFloatRepr(123.25))
    }
}
