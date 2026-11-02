package com.wingman.app.ai.chat

import com.wingman.app.ai.TaskRef
import com.wingman.app.ui.chat.ChatFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ChatRouterTest {

    private val router = ChatRouter()

    /** Wed 7 Oct 2026, 14:30 (the chat fixtures' clock). */
    private val now = LocalDateTime.of(2026, 10, 7, 14, 30)

    /** Pay rent, Electricity bill, LIC premium, Curd expires, Water bill, Passport renewal, Buy pressure cooker. */
    private val tasks = ChatFixtures.OPEN.map { TaskRef(it.id, it.title, it.dueAt, it.allDay) }

    private val taskMessages = listOf(
        // dates, times, repeats
        "remind me to call mom at 6",
        "pay rent on the 5th every month",
        "dentist appointment next tuesday",
        "meeting at 3 pm",
        "gym every day at 6 am",
        "mom's birthday on 12 march",
        "submit the assignment by friday",
        "pick up the kids at 4:30",
        "car service in 2 weeks",
        "kal subah 8 baje doctor ko call karna",
        "har mahine 10 tarikh ko SIP",
        "parso gas cylinder",
        "dawai lena raat 9 baje",
        "insurance on 30 november",
        "call the bank tomorrow",
        // task verbs
        "electricity bill paid",
        "bijli ka bill bhar diya",
        "snooze it",
        "postpone the meeting with Ravi",
        "delete the curd one",
        "cancel the gym reminder",
        "yaad dila dena please",
        "add buy groceries",
        "milk khatam ho gaya",
        "mark it done",
        "book gas cylinder",
        "book a cab to the airport",
        "my netflix expires soon",
        "renew the car insurance",
        "move it to next week",
        "don't let me forget the keys",
        // task queries
        "what's due this week?",
        "anything pending?",
        "what's overdue?",
        "when did I last pay electricity?",
        "what's on today?",
        "kya pending hai",
        "show my tasks",
        // title overlap with an open task
        "water bill",
        "LIC premium",
        "electricity",
        "pressure cooker",
        "passport renewal",
        // errands
        "buy milk",
        "call the plumber",
        "doctor ke paas jana hai",
    )

    private val chatMessages = listOf(
        // greetings, chit-chat
        "hi",
        "hello wingman",
        "good morning!",
        "good night",
        "thanks!",
        "how are you?",
        "kaise ho?",
        "who are you?",
        "what can you do?",
        "I'm feeling bored",
        "motivate me",
        "life mein kya karu yaar",
        // explanations, general knowledge
        "Explain SIP vs FD",
        "what is compound interest?",
        "why is the sky blue?",
        "how does a credit score work?",
        "what is a mutual fund?",
        "SIP kya hota hai?",
        "FD aur RD mein kya fark hai?",
        "what does EMI mean?",
        "explain recursion simply",
        "what is GST?",
        "who wrote the Gita?",
        "what is the capital of Australia?",
        "why do cats purr?",
        "is it healthy to drink coffee?",
        "give me 3 tips to sleep better",
        // how-to questions that only share a verb with tasks
        "how do I cancel my Netflix subscription?",
        "how to delete my instagram account",
        "explain how an electricity bill is calculated",
        "what is a reminder app?",
        // writing and drafting
        "write a haiku about rain",
        "write a short thank you note for my teacher",
        "can you help me write a cover letter?",
        "translate thank you to Tamil",
        "summarize the plot of Sholay",
        "suggest a good book on investing",
        "tell me a joke",
        "ek joke sunao",
        "chai banane ka tarika batao",
        // maths
        "what is 15% of 2400?",
        "15 * 24",
        "add 25 and 17",
        "2+2",
        "what's the square root of 144",
        "convert 5 km to miles",
    )

    @Test
    fun `task messages go to the task pipeline`() {
        val wrong = taskMessages.filter { router.route(it, tasks, now).route != MessageRoute.TASK }
        assertTrue("Routed to CHAT: $wrong", wrong.isEmpty())
        assertTrue(taskMessages.size >= 40)
    }

    @Test
    fun `general messages go to chat`() {
        val wrong = chatMessages.filter { router.route(it, tasks, now).route != MessageRoute.CHAT }
        assertTrue("Routed to TASK: ${wrong.map { it to router.route(it, tasks, now).reason }}", wrong.isEmpty())
        assertTrue(chatMessages.size >= 40)
    }

    @Test
    fun `a pending clarify makes any reply a task follow-up`() {
        val decision = router.route("the rent one", tasks, now, pendingClarify = true)
        assertEquals(RouteDecision(MessageRoute.TASK, "clarify follow-up"), decision)
        assertEquals(MessageRoute.TASK, router.route("hello", tasks, now, pendingClarify = true).route)
    }

    @Test
    fun `title overlap needs the open tasks`() {
        assertEquals(MessageRoute.TASK, router.route("pressure cooker", tasks, now).route)
        assertEquals(MessageRoute.CHAT, router.route("pressure cooker", emptyList(), now).route)
    }

    @Test
    fun `a task signal wins over a question shape`() {
        // A how/what question with a date or a matching task stays a task (cards guard it).
        assertEquals("schedule", router.route("how do I pay rent tomorrow?", tasks, now).reason)
        assertEquals("task query", router.route("what is due?", tasks, now).reason)
        assertEquals("how/what question", router.route("how do I pay with UPI?", tasks, now).reason)
    }

    @Test
    fun `book as a noun is not a task verb`() {
        assertEquals(MessageRoute.CHAT, router.route("which book should I read next?", emptyList(), now).route)
        assertEquals(MessageRoute.CHAT, router.route("recommend books about habits", emptyList(), now).route)
        assertEquals(MessageRoute.TASK, router.route("book tickets for the movie", emptyList(), now).route)
        assertEquals(MessageRoute.TASK, router.route("please book the table", emptyList(), now).route)
    }

    @Test
    fun `greetings are not times but a real part of day is`() {
        assertEquals(MessageRoute.CHAT, router.route("good evening wingman", emptyList(), now).route)
        assertEquals(MessageRoute.TASK, router.route("water the plants in the evening", emptyList(), now).route)
    }

    @Test
    fun `arithmetic with a task verb is maths, a date is not`() {
        assertEquals("maths", router.route("add 12 and 30", tasks, now).reason)
        assertEquals("maths", router.route("what is 12 plus 30?", tasks, now).reason)
        assertEquals(MessageRoute.TASK, router.route("add 12 eggs to the list", tasks, now).route)
    }

    @Test
    fun `long sentences starting with an errand verb are left to the other rules`() {
        assertEquals(MessageRoute.CHAT, router.route("call me crazy but I think pineapple on pizza is great honestly", emptyList(), now).route)
        assertEquals(MessageRoute.CHAT, router.route("buy or rent a house, which is better?", emptyList(), now).route)
    }
}
