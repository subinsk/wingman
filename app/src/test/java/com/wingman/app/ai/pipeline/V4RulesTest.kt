package com.wingman.app.ai.pipeline

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.TaskChanges
import com.wingman.app.ai.TaskRef
import com.wingman.app.ai.pipeline.v4.QueryCue
import com.wingman.app.ai.pipeline.v4.Requests
import com.wingman.app.ai.pipeline.v4.Resolver
import com.wingman.app.ai.pipeline.v4.TaskMatcher
import com.wingman.app.ai.pipeline.v4.TaskReferenceResolution
import com.wingman.app.ai.pipeline.v4.TextNorm
import com.wingman.app.domain.Category
import com.wingman.app.domain.TaskKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Readable examples of the v4 rules (R1–R9, G1–G10, N1–N4). Exhaustive parity is in [GoldenV4Test]. */
class V4RulesTest {
    private val wed = LocalDateTime.of(2026, 10, 7, 14, 30) // Wed 7 Oct 2026, 14:30
    private val tasks = listOf(
        TaskRef(12, "Pay rent", null, true),
        TaskRef(15, "Electricity bill", null, true),
        TaskRef(21, "Curd expires", null, true),
        TaskRef(23, "Mobile recharge", null, true),
        TaskRef(34, "Water bill", null, true),
    )

    private fun guard(text: String, vararg actions: AiAction) = PostChecks.V4.apply(actions.toList(), CheckContext(text, tasks, wed))

    private fun create(
        title: String = "X",
        kind: TaskKind = TaskKind.TASK,
        category: Category = Category.OTHER,
        due: LocalDate? = null,
        time: LocalTime? = null,
        recurrence: String? = null,
        leadDays: Int? = null,
    ) = AiAction.CreateTask(title, kind, category, 2, due, time, recurrence, leadDays, null)

    // ---- R1–R7 resolver

    @Test
    fun `R1 chat spellings are mapped first`() {
        assertEquals(" pay rent and buy milk tomorrow ", TextNorm.norm("Pay rent n buy milk tmrw"))
        assertEquals(" tom and jerry tonight ", TextNorm.norm("tom&jerry tonite"))
    }

    @Test
    fun `R2 dates, weekends and vague months`() {
        assertEquals(LocalDate.of(2026, 10, 10), Resolver.resolve("next weekend movie", wed).oneDate())
        assertEquals(LocalDate.of(2026, 11, 10), Resolver.resolve("agle mahine 10 ko", wed).oneDate())
        assertEquals(LocalDate.of(2026, 11, 30), Resolver.resolve("end of next month", wed).oneDate())
        assertEquals(LocalDate.of(2026, 10, 21), Resolver.resolve("in 2 weeks", wed).oneDate())
        assertEquals(LocalDate.of(2026, 11, 15), Resolver.resolve("visa 15/11", wed).oneDate())
        val vague = Resolver.resolve("dentist agle mahine", wed)
        assertTrue(vague.dates.isEmpty())
        assertEquals("agle mahine", vague.vague)
    }

    @Test
    fun `R3 repeat phrases and start phrases`() {
        assertEquals("WEEKLY:MON,TUE,WED,THU,FRI", Resolver.resolve("every weekday standup", wed).recurrence)
        assertEquals("DAILY", Resolver.resolve("every morning walk", wed).recurrence)
        assertEquals("YEARLY:03-12", Resolver.resolve("12 march every year anniversary", wed).recurrence)
        assertEquals(LocalDate.of(2027, 1, 1), Resolver.resolve("agle saal se har mahine 5 tarikh", wed).start)
    }

    @Test
    fun `R4 R5 times and the AM-PM rule`() {
        fun time(s: String) = Resolver.resolve(s, wed).time
        assertEquals(LocalTime.of(8, 30), time("830 am"))
        assertEquals(LocalTime.of(20, 45), time("quarter to 9 tonight"))
        assertEquals(LocalTime.of(19, 30), time("saadhe 7"))
        assertEquals(LocalTime.of(17, 0), time("5 baje")) // 1-7 is PM
        assertEquals(LocalTime.of(9, 0), time("at 9")) // 8-11 AM
        assertEquals(LocalTime.of(12, 0), time("12 baje")) // 12 noon
        assertEquals(LocalTime.of(22, 0), time("raat 10 baje"))
        assertEquals(LocalTime.of(23, 59), time("midnight"))
    }

    @Test
    fun `R6 lead days only with a number before`() {
        assertEquals(7, Resolver.resolve("a week pehle yaad dilana", wed).leadDays)
        assertEquals(2, Resolver.resolve("remind me 2 days before", wed).leadDays)
        assertNull(Resolver.resolve("pay in advance", wed).leadDays)
    }

    @Test
    fun `R7 a repeat's first due skips today once its time has passed`() {
        assertEquals(LocalDate.of(2026, 10, 8), Resolver.firstDue("DAILY", wed.toLocalDate(), LocalTime.of(9, 0), wed))
        assertEquals(LocalDate.of(2026, 10, 7), Resolver.firstDue("DAILY", wed.toLocalDate(), LocalTime.of(21, 0), wed))
    }

    @Test
    fun `deviations - no crash where the Python raises`() {
        // Python: TypeError (it reads the number from the wrong group). Kotlin reads it as intended.
        assertEquals(LocalDate.of(2026, 10, 10), Resolver.resolve("after 3 days", wed).oneDate())
        // Python: ValueError on day 0.
        assertTrue(Resolver.resolve("0 jan", wed).dates.isEmpty())
    }

    // ---- R8 R9 matching and requests

    @Test
    fun `R8 content words, synonyms, typos and abbreviations`() {
        assertEquals(listOf("electricity"), TaskMatcher.tokens("bijli ka bill bhar diya"))
        assertEquals(listOf(15L), TaskMatcher.candidates("light bill paid", tasks).map { it.id })
        assertEquals(listOf(12L), TaskMatcher.candidates("rnt paid", tasks).map { it.id })
        assertEquals(listOf(21L), TaskMatcher.candidates("dahi khatam", tasks).map { it.id })
        assertEquals(emptyList<Long>(), TaskMatcher.candidates("bill paid", tasks).map { it.id })
        assertTrue(TaskMatcher.match("elec", "electricity"))
    }

    @Test
    fun `R9 requests split at separators but day lists stay together`() {
        assertEquals(listOf(" pay rent", "buy milk "), Requests.segments("pay rent and buy milk"))
        assertEquals(1, Requests.segments("yoga every tuesday, thursday and saturday").size)
    }

    // ---- guards

    @Test
    fun `G1 code picks the task, or asks`() {
        assertEquals(listOf(AiAction.CompleteTask(15)), guard("light bill paid", AiAction.CompleteTask(34)).actions)
        assertEquals(listOf(AiAction.Clarify(TaskReferenceResolution.NOT_FOUND)), guard("paid the broadband bill", AiAction.CompleteTask(34)).actions)
    }

    @Test
    fun `G2 a query needs a question cue`() {
        assertEquals(listOf(AiAction.Clarify(QueryCue.QUESTION)), guard("hello there", AiAction.Query(com.wingman.app.ai.QueryFilter.ALL)).actions)
        val q = AiAction.Query(com.wingman.app.ai.QueryFilter.DUE_THIS_WEEK)
        assertEquals(listOf(q), guard("what is due this week", q).actions)
    }

    @Test
    fun `G3 G4 G5 create cues`() {
        val a = guard("buy shoes on friday", create(category = Category.WORK, recurrence = "WEEKLY:FRI")).actions.single() as AiAction.CreateTask
        assertNull(a.recurrence)
        assertEquals(Category.PERSONAL, a.category)
        assertEquals(LocalDate.of(2026, 10, 9), a.due)
        val bill = guard("pay gas bill on 20th", create(kind = TaskKind.BILL)).actions.single() as AiAction.CreateTask
        assertEquals(Category.BILLS, bill.category)
        assertEquals(LocalDate.of(2026, 10, 20), bill.due)
    }

    @Test
    fun `G6 code values win and leadDays comes only from the message`() {
        val a = guard("gym every tuesday and saturday at 6", create(recurrence = "WEEKLY:TUE", leadDays = 3)).actions.single() as AiAction.CreateTask
        assertEquals("WEEKLY:TUE,SAT", a.recurrence)
        assertEquals(LocalDate.of(2026, 10, 10), a.due)
        assertEquals(LocalTime.of(18, 0), a.time)
        assertNull(a.leadDays)
    }

    @Test
    fun `G8 postpone wording turns an update into a snooze`() {
        val out = guard("rent ko kal tak tal do", AiAction.UpdateTask(12, TaskChanges(due = LocalDate.of(2026, 10, 8)))).actions
        assertEquals(listOf(AiAction.SnoozeTask(12, LocalDateTime.of(2026, 10, 8, 9, 0))), out)
    }

    @Test
    fun `G9 a missed request rejects the reply`() {
        val res = guard("electricity and water bill paid", AiAction.CompleteTask(15))
        assertEquals(1, res.errors.size)
        assertTrue(res.errors[0].startsWith("The message has 2 separate requests"))
    }

    @Test
    fun `G10 an update needs a date in its own part`() {
        val out = guard(
            "water bill bhar diya, rent kal tak tal do",
            AiAction.UpdateTask(34, TaskChanges(due = LocalDate.of(2026, 10, 8))),
            AiAction.UpdateTask(12, TaskChanges(due = LocalDate.of(2026, 10, 8))),
        ).actions
        assertEquals(AiAction.CompleteTask(34), out[0])
        assertTrue(out[1] is AiAction.SnoozeTask)
    }

    // ---- N1–N4

    private fun actionsOf(raw: String) = ((Normalizer.normalize(raw, v4 = true) as Normalizer.Result.Ok).obj["actions"] as JsonArray).map { it.jsonObject }

    @Test
    fun `N1 to N4 normalize rules`() {
        assertEquals("clarify", actionsOf("""{"actions":[]}""").single().str("type"))
        val milk = actionsOf("""{"type":"create_task","title":"Milk","kind":"TASK","category":"GROCERY","due":"2026-10-08T00:00"}""").single()
        assertEquals("2026-10-08", milk.str("due"))
        assertEquals(JsonPrimitive(2), milk["importance"])
        assertTrue("notes" in milk && "leadDays" in milk)
        assertEquals("clarify", actionsOf("""{"type":"complete_task","taskId":null}""").single().str("type"))
        // v2 keeps the old behaviour: an empty list stays empty (validation rejects it).
        assertEquals(0, ((Normalizer.normalize("[]") as Normalizer.Result.Ok).obj["actions"] as JsonArray).size)
    }
}
