package com.wingman.app.ai.pipeline

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.ParseContext
import com.wingman.app.ai.PipelineResult
import com.wingman.app.ai.TaskRef
import com.wingman.app.ai.pipeline.v4.NumberWords
import com.wingman.app.ai.pipeline.v4.Resolver
import com.wingman.app.ai.pipeline.v4.TitleCleanup
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** v4.1: W1 number words in the resolver, T1 title cleanup. */
class V41RulesTest {
    private val wed = LocalDateTime.of(2026, 10, 7, 14, 30) // Wed 7 Oct 2026, 14:30

    private fun resolve(text: String) = Resolver.resolve(NumberWords.digitize(text), wed)

    // ---- W1 number words

    @Test
    fun `ordinal words in date context become day numbers`() {
        assertEquals("pay rent on the 5th every month", NumberWords.digitize("Pay rent on the fifth every month"))
        assertEquals("MONTHLY:5", resolve("Pay rent on the fifth every month").recurrence)
        assertEquals(LocalDate.of(2026, 10, 12), resolve("rent due the twelfth").oneDate())
        assertEquals(LocalDate.of(2026, 10, 21), resolve("dentist on the twenty-first").oneDate())
        assertEquals(LocalDate.of(2026, 10, 31), resolve("party on the thirty first").oneDate())
        assertEquals(LocalDate.of(2026, 11, 3), resolve("visa on third november").oneDate())
        assertEquals("MONTHLY:1", resolve("salary on the first of every month").recurrence)
        assertEquals(LocalDate.of(2026, 11, 1), resolve("pehli tarikh ko rent").oneDate())
        assertEquals(LocalDate.of(2026, 11, 2), resolve("doosri tarikh ko bill").oneDate())
    }

    @Test
    fun `ordinal words elsewhere stay words`() {
        assertEquals("first thing tomorrow call the bank", NumberWords.digitize("first thing tomorrow call the bank"))
        assertEquals("give me a second", NumberWords.digitize("give me a second"))
        assertEquals(" the first thing", NumberWords.digitize(" the first thing"))
        assertEquals(LocalDate.of(2026, 10, 8), resolve("first thing tomorrow call the bank").oneDate())
    }

    @Test
    fun `cardinal words before baje, o'clock, am and pm, and after at`() {
        assertEquals(LocalTime.of(17, 0), resolve("call mom at five").time)
        assertEquals(LocalTime.of(17, 0), resolve("paanch baje meeting").time)
        assertEquals(LocalTime.of(19, 0), resolve("seven o'clock dinner").time)
        assertEquals(LocalTime.of(10, 0), resolve("ten am standup").time)
        assertEquals(LocalTime.of(21, 0), resolve("nine pm call").time)
        assertEquals(LocalTime.of(14, 0), resolve("do baje lunch").time)
        assertEquals(LocalTime.of(18, 30), resolve("half past six").time)
        assertEquals(LocalTime.of(17, 0), resolve("at 5 o'clock").time)
        // Not a time: "one" as a pronoun.
        assertEquals("pay the one bill", NumberWords.digitize("pay the one bill"))
    }

    @Test
    fun `the voice-test sentence end to end`() {
        val ctx = ParseContext(wed.atZone(ZoneId.of("Asia/Kolkata")), listOf(TaskRef(12, "Electricity bill", null, true)))
        val raw = """{"actions":[{"type":"create_task","title":"Pay rent on the fifth","kind":"BILL","category":"BILLS",""" +
            """"importance":2,"due":null,"time":null,"recurrence":null,"leadDays":null,"notes":null}]}"""
        val out = DefaultParsePipeline().interpret("Pay rent on the fifth every month", ctx, raw) as PipelineResult.Ok
        val a = out.actions.single() as AiAction.CreateTask
        assertEquals("MONTHLY:5", a.recurrence)
        assertEquals(LocalDate.of(2026, 11, 5), a.due)
        assertEquals("Pay rent", a.title)
    }

    // ---- T1 title cleanup

    private fun clean(title: String, message: String) = TitleCleanup.clean(title, resolve(message))

    @Test
    fun `date, time and repeat phrases come out of titles`() {
        assertEquals("Pay the water bill", clean("Pay the water bill on Friday", "pay the water bill on friday"))
        assertEquals("Pay the water bill", clean("Pay the water bill Friday", "pay the water bill friday"))
        assertEquals("Call mom", clean("Call mom tomorrow at 5 pm", "call mom tomorrow at 5 pm"))
        assertEquals("Doctor appointment", clean("Doctor appointment on 14th October at 4:30 pm", "doctor appointment on 14th october at 4:30 pm"))
        assertEquals("Pay rent", clean("Pay rent on the 5th of every month", "pay rent on the 5th of every month"))
        assertEquals("Pay rent", clean("Pay rent on the fifth", "pay rent on the fifth every month"))
        assertEquals("Take vitamin", clean("Take vitamin every day at 9 pm", "take vitamin every day at 9 pm"))
        assertEquals("Bijli bill", clean("Bijli bill har mahine 10 tarikh ko", "bijli bill har mahine 10 tarikh ko"))
        assertEquals("Water plants", clean("Water plants daily", "water plants daily"))
        assertEquals("Call plumber", clean("Call plumber kal", "plumber ko kal call karna"))
        assertEquals("Submit report", clean("Submit report by end of month", "submit report by end of month"))
        assertEquals("Mom's birthday", clean("Mom's birthday on 12 August", "mom's birthday every year on 12 august"))
        assertEquals("Bank jana", clean("Kal bank jana", "kal 5 baje bank jana hai"))
        assertEquals("Badminton with Raj", clean("Badminton with Raj every Tuesday and Saturday", "badminton with raj every tuesday and saturday"))
        assertEquals("Gas booking", clean("Gas booking in 3 days", "gas booking in 3 days"))
    }

    @Test
    fun `spelled-out ordinals come out of titles only in date position`() {
        assertEquals("Pay rent", clean("Pay rent on the twenty-first", "pay rent on the twenty-first"))
        assertEquals("Dentist visit", clean("Dentist visit the twelfth", "dentist visit the twelfth"))
        assertEquals("Visa interview", clean("Visa interview on third November", "visa interview on third november"))
        assertEquals("Pay rent", clean("Pay rent on the fifth of every month", "pay rent on the fifth of every month"))
        // Not in date position: kept.
        assertEquals("Sign up for first aid course", clean("Sign up for first aid course tomorrow", "sign up for first aid course tomorrow"))
        assertEquals("Wait a second", clean("Wait a second", "wait a second tomorrow"))
    }

    @Test
    fun `titles are never reduced below two meaningful words`() {
        assertEquals("Gym tomorrow", clean("Gym tomorrow", "gym tomorrow"))
        assertEquals("Gym every Monday and Thursday", clean("Gym every Monday and Thursday", "gym every monday and thursday"))
        assertEquals("Daily standup", clean("Daily standup", "daily standup at 10"))
    }

    @Test
    fun `titles without resolved date words are left alone`() {
        assertEquals("Friday prayers", clean("Friday prayers", "add friday prayers every friday"))
        assertEquals("Morning walk", clean("Morning walk", "morning walk"))
        assertEquals("Evening tea with mom", clean("Evening tea with mom", "evening tea with mom tomorrow"))
        assertEquals("Submit expense claims at work", clean("Submit expense claims at work", "submit expense claims at work by end of this week"))
        assertEquals("Late night call with US client", clean("Late night call with US client", "late night call with the US client today, remind me"))
        assertEquals("Pay water tank cleaning guy 600", clean("Pay water tank cleaning guy 600", "pay water tank cleaning guy 600 on sunday"))
        assertEquals("New Year dinner booking", clean("New Year dinner booking", "31 ko new year dinner booking"))
        assertEquals("Weekend trip planning", clean("Weekend trip planning", "weekend trip planning next friday"))
    }

    /** Every title the model wrote in the recorded runs, against its own message. */
    @Test
    fun `recorded titles change only where they carried date words`() {
        val expectedChanges = mapOf<String, String>()
        val seen = linkedMapOf<String, String>()
        val files = listOf(TestData.FINAL_RESULTS, TestData.BLIND_RESULTS, TestData.V4_TESTSET_RESULTS, TestData.V4_BLIND_RESULTS) +
            listOfNotNull(TestData.V4_BLIND2_RESULTS)
        val title = Regex(""""title"\s*:\s*"((?:[^"\\]|\\.)*)"""")
        for (f in files) for (rec in TestData.lines(f)) {
            val input = TestData.cases.getValue(rec.str("id")!!).str("input")!!
            for (a in rec.array("attempts")) for (m in title.findAll((a as JsonObject).str("raw")!!)) seen.putIfAbsent(m.groupValues[1], input)
        }
        val changed = seen.mapNotNull { (t, input) -> clean(t, input).takeIf { it != t }?.let { t to it } }.toMap()
        changed.forEach { (from, to) -> println("TITLE \"$from\" -> \"$to\"   <= ${seen[from]}") }
        println("recorded titles: ${seen.size}, changed ${changed.size}")
        assertTrue(seen.size > 100)
        assertEquals(expectedChanges, changed)
    }
}
