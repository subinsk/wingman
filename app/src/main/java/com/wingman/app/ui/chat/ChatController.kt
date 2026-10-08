package com.wingman.app.ui.chat

import android.util.Log
import com.wingman.app.ai.AiAction
import com.wingman.app.ai.AiParser
import com.wingman.app.ai.BACKGROUNDED_MESSAGE
import com.wingman.app.ai.MAX_INPUT_CHARS
import com.wingman.app.ai.ParseOutcome
import com.wingman.app.ai.QueryFilter
import com.wingman.app.ai.RawOutputCapture
import com.wingman.app.data.ActionLog
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskSource
import com.wingman.app.domain.TaskStatus
import com.wingman.app.domain.toNewTask
import com.wingman.app.domain.validateDraft
import com.wingman.app.ui.tasks.CompletedEvent
import com.wingman.app.ui.tasks.TaskForm
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext

/** Where a card's outcome goes in the action log: row [logId], position [slot] among that parse's actions. */
data class LogRef(val logId: Long, val slot: Int)

/** What a card proposes. [sourceText] is what the user typed (saved with an AI-created task). */
sealed interface Proposal {
    val action: AiAction
    val sourceText: String
    val log: LogRef?

    data class Create(
        override val action: AiAction.CreateTask,
        val card: CreateCard,
        override val sourceText: String,
        override val log: LogRef?,
    ) : Proposal

    /** Complete, snooze, update or delete [task], as it was when the message was parsed. */
    data class Change(
        override val action: AiAction,
        val task: Task,
        val card: ChangeCard,
        override val sourceText: String,
        override val log: LogRef?,
    ) : Proposal
}

sealed interface CardStatus {
    data object Pending : CardStatus
    data object Working : CardStatus

    /** Its Edit form is open: the card's buttons wait (so Save can't also run), back to Pending if it's not saved. */
    data object Editing : CardStatus
    data class Done(val note: String) : CardStatus
    data object Cancelled : CardStatus

    /** [retry]: the save failed for a passing reason (an exception), so the buttons stay and Confirm tries again. */
    data class Failed(val note: String, val retry: Boolean = false) : CardStatus
}

sealed interface ChatItem {
    val id: Long

    /** The user's message. [fromVoice]: it was said, not typed (the bubble says so). */
    data class User(override val id: Long, val text: String, val fromVoice: Boolean = false) : ChatItem

    /**
     * A Wingman bubble. [formTitle]: an "Open the form" pill that opens the manual form with that title. [retry]: a
     * "Try again" pill that sends the same message again (after a timeout).
     */
    data class Wingman(
        override val id: Long,
        val text: String,
        val formTitle: String? = null,
        val retry: RetryRequest? = null,
    ) : ChatItem

    data class Answer(override val id: Long, val answer: QueryAnswer) : ChatItem

    data class Card(override val id: Long, val proposal: Proposal, val status: CardStatus = CardStatus.Pending) : ChatItem
}

/** What a "Try again" resends: the message, with the clarify question it answered (if any). */
data class RetryRequest(val message: String, val question: String?, val questionFor: String?)

data class ChatState(
    val items: List<ChatItem> = emptyList(),
    /** A message is with the model: show the typing dots and hold the send button. */
    val thinking: Boolean = false,
    /** The last clarify question, attached to the next message. */
    val pendingQuestion: String? = null,
    /** The message that raised [pendingQuestion]. */
    val questionFor: String? = null,
)

sealed interface ChatEvent {
    /** The card's Edit: the M1 form with every field filled in. */
    data class OpenForm(val form: TaskForm, val sourceText: String, val cardId: Long) : ChatEvent

    /** The fallback: the manual form with the raw sentence as the title. */
    data class OpenRawForm(val text: String) : ChatEvent

    /** A completion was saved: show the snackbar with Undo. */
    data class Completed(val event: CompletedEvent, val cardId: Long, val log: LogRef?) : ChatEvent
}

/**
 * The chat state machine (spec architecture steps 1–8), plain Kotlin so it's tested without Android:
 * message → context → [AiParser] → cards / answers / questions → the user confirms → save through [ChatTasks]
 * (whose repository schedules reminders and refreshes the widget). Nothing is written without a tap on its card.
 * Every parse is logged in `action_log`, and
 * each card's outcome is filled in afterwards. Validation already happened in the pipeline; at save time the
 * target task is re-read and must still exist, still be open and be unchanged since the message was parsed.
 */
/**
 * "When did I last pay electricity?": answered from the completion history (v3's MemoryAnswerer), no model needed.
 * An interface so the controller stays testable without Room.
 */
interface MemoryHook {
    fun isHistoryQuestion(message: String): Boolean

    /** The answer, or null when there's nothing to go on. */
    suspend fun answer(message: String): String?
}

class ChatController(
    private val scope: CoroutineScope,
    private val parser: AiParser,
    private val tasks: ChatTasks,
    private val actionLog: ActionLog,
    private val clock: Clock,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** android.util.Log in the app; unit tests pass a no-op (Log isn't available on the JVM). */
    private val warn: (String, Throwable) -> Unit = { message, e -> Log.w(TAG, message, e) },
    /** Where parsing runs: off the main thread in the app; tests stay on their own thread. */
    private val work: CoroutineContext = Dispatchers.Default,
    /** History questions skip the model (v3). Null: everything goes to the parser. */
    private val memory: MemoryHook? = null,
) {
    private val _state = MutableStateFlow(ChatState())
    val state: StateFlow<ChatState> = _state.asStateFlow()

    private val _events = Channel<ChatEvent>(Channel.BUFFERED)
    val events: Flow<ChatEvent> = _events.receiveAsFlow()

    private var nextId = 1L

    /** Per log row, the outcome of each of its actions, joined into `finalAction`. */
    private val outcomes = mutableMapOf<Long, MutableList<String>>()

    /** [fromVoice]: the transcript of a voice note; it goes through exactly the same parsing and cards. */
    fun send(text: String, fromVoice: Boolean = false) {
        val message = text.trim()
        if (message.isEmpty() || _state.value.thinking) return
        if (message.length > MAX_INPUT_CHARS) {
            // The input bar already cuts at the limit; this catches anything else (a paste through another path).
            append(ChatItem.User(newId(), message.take(MAX_INPUT_CHARS) + "…"), ChatItem.Wingman(newId(), TOO_LONG_TEXT))
            return
        }
        // "When did I last…": answered from history, without the model (so it works before one is imported). A
        // pending clarify question doesn't apply to it.
        if (memory != null && memory.isHistoryQuestion(message)) {
            _state.update { it.copy(items = it.items.withoutRetries() + ChatItem.User(newId(), message, fromVoice), thinking = true) }
            scope.launch {
                try {
                    val answer = try {
                        withContext(work) { memory.answer(message) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        warn("Memory answer failed", e)
                        null
                    }
                    append(ChatItem.Wingman(newId(), answer ?: MEMORY_FALLBACK_TEXT))
                    record(message, RawOutputCapture(), emptyList(), parsedOk = answer != null, entries = listOf("answered:memory"))
                } finally {
                    _state.update { it.copy(thinking = false) }
                }
            }
            return
        }
        val question = _state.value.pendingQuestion
        val questionFor = _state.value.questionFor
        // A new message makes any older "Try again" stale (it would resend with an old clarify question).
        _state.update {
            it.copy(
                items = it.items.withoutRetries() + ChatItem.User(newId(), message, fromVoice),
                thinking = true,
                pendingQuestion = null,
                questionFor = null,
            )
        }
        scope.launch {
            try {
                handle(message, question, questionFor)
            } finally {
                _state.update { it.copy(thinking = false) }
            }
        }
    }

    /**
     * "Try again" on a timed-out message: the same message (and the question it answered) goes to the model
     * again, without a second user bubble. The pill goes away once tapped.
     */
    fun retry(itemId: Long) {
        if (_state.value.thinking) return
        val items = _state.value.items
        val item = items.firstOrNull { it.id == itemId } as? ChatItem.Wingman ?: return
        val request = item.retry ?: return
        // Only the latest failure can be retried: anything said after it makes it stale.
        if (items.indexOf(item) < items.indexOfLast { it is ChatItem.User }) return
        _state.update { state -> state.copy(items = state.items.withoutRetries(), thinking = true) }
        scope.launch {
            try {
                handle(request.message, request.question, request.questionFor)
            } finally {
                _state.update { it.copy(thinking = false) }
            }
        }
    }

    /** A question chip ("What's due this week?"): answered in code straight away, no model and no log row. */
    fun ask(text: String, filter: QueryFilter) {
        scope.launch {
            val answer = QueryAnswers.answer(filter, tasks.openTasks(), clock.instant(), zone())
            append(ChatItem.User(newId(), text), ChatItem.Answer(newId(), answer))
        }
    }

    private suspend fun handle(message: String, question: String?, questionFor: String?) {
        val input = clarifiedInput(message, question, questionFor)
        val zone = zone()
        val now = clock.instant()
        val open = tasks.openTasks()
        val context = buildParseContext(open, now.atZone(zone))
        val capture = RawOutputCapture()
        val outcome = try {
            withContext(capture + work) { parser.parse(input, context) }
        } catch (e: CancellationException) {
            // The chat closed mid-parse: still log the attempt (whatever the model said so far).
            withContext(NonCancellable) { record(input, capture, emptyList(), parsedOk = false, entries = listOf("abandoned")) }
            throw e
        } catch (e: Exception) {
            warn("Parser failed", e)
            capture.errors += e.message ?: e.javaClass.simpleName
            ParseOutcome.Fallback(input, e.message ?: "parser error")
        }
        when (outcome) {
            is ParseOutcome.Fallback -> fallback(message, input, capture, RetryRequest(message, question, questionFor))
            is ParseOutcome.Actions -> if (outcome.actions.isEmpty()) {
                fallback(message, input, capture, retry = null)
            } else {
                showActions(message, input, outcome, capture, open)
            }
        }
    }

    private suspend fun fallback(message: String, input: String, capture: RawOutputCapture, retry: RetryRequest?) {
        if (capture.errors.any { it == BACKGROUNDED_MESSAGE }) {
            // Stopped because the app went to the background: don't pop a form up behind the user's back.
            record(input, capture, emptyList(), parsedOk = false, entries = listOf("stopped:background"))
            append(ChatItem.Wingman(newId(), BACKGROUND_STOP_TEXT, formTitle = message))
            return
        }
        record(input, capture, emptyList(), parsedOk = false, entries = listOf("fallback"))
        if (retry != null && failureKind(capture.outputs.isEmpty(), capture.errors) == ChatFailure.TIMEOUT) {
            // Slow, not wrong: offer the same message again (and the form), without popping the form up.
            append(ChatItem.Wingman(newId(), TIMEOUT_TEXT, formTitle = message, retry = retry))
            return
        }
        // When the model never answered (it didn't load, timed out), say so plainly; the form still comes up.
        val text = if (capture.outputs.isEmpty() && capture.errors.isNotEmpty()) {
            "Something went wrong on my side: ${capture.errors.first().trimEnd('.').replaceFirstChar { it.lowercase() }}. " +
                "Here's the form with what you said."
        } else {
            FALLBACK_TEXT
        }
        append(ChatItem.Wingman(newId(), text, formTitle = message))
        _events.send(ChatEvent.OpenRawForm(message))
    }

    private suspend fun showActions(
        message: String,
        input: String,
        outcome: ParseOutcome.Actions,
        capture: RawOutputCapture,
        open: List<Task>,
    ) {
        val actions = outcome.actions
        val byId = open.associateBy { it.id }
        val now = clock.instant()
        val zone = zone()

        // Every proposal waits for a tap on its card (user decision: always confirm, even a clearly named
        // completion); a confirmed completion still gets the Undo snackbar.
        val entries = actions.map { action ->
            when (action) {
                is AiAction.Query -> "answered:query"
                is AiAction.Clarify -> "clarify"
                is AiAction.CreateTask -> logEntry("pending", action)
                else -> if (byId.containsKey(action.targetId())) logEntry("pending", action) else logEntry("missing", action)
            }
        }
        val logId = record(input, capture, outcome.notes, parsedOk = true, entries = entries)
        // What's saved as the task's sentence: after a clarify, the earlier message and the reply together.
        val source = input.substringBefore(" (you asked:")

        val items = mutableListOf<ChatItem>()
        var question: String? = null
        val proposesSomething = actions.any { it !is AiAction.Query && it !is AiAction.Clarify }
        if (proposesSomething) {
            val intro = if (actions.any { it is AiAction.CreateTask }) CREATE_INTRO else CHANGE_INTRO
            items += ChatItem.Wingman(newId(), intro)
        }
        actions.forEachIndexed { slot, action ->
            val log = logId?.let { LogRef(it, slot) }
            when (action) {
                is AiAction.CreateTask ->
                    items += ChatItem.Card(newId(), Proposal.Create(action, CardText.create(action, now, zone), source, log))
                is AiAction.Query ->
                    items += ChatItem.Answer(newId(), QueryAnswers.answer(action.filter, open, now, zone))
                is AiAction.Clarify -> {
                    items += ChatItem.Wingman(newId(), action.question)
                    question = action.question
                }
                else -> {
                    val task = byId[action.targetId()]
                    items += if (task == null) {
                        ChatItem.Wingman(newId(), "I couldn't find that task any more, so I left it.")
                    } else {
                        ChatItem.Card(newId(), Proposal.Change(action, task, changeCard(action, task, now, zone), source, log))
                    }
                }
            }
        }
        // The question's context is the whole input, so a second clarify in a row keeps the thread.
        _state.update {
            it.copy(
                items = it.items + items,
                pendingQuestion = question ?: it.pendingQuestion,
                questionFor = if (question != null) input.substringBefore(" (you asked:") else it.questionFor,
            )
        }
    }

    private fun changeCard(action: AiAction, task: Task, now: java.time.Instant, zone: ZoneId): ChangeCard = when (action) {
        is AiAction.CompleteTask -> CardText.complete(task, now, zone)
        is AiAction.SnoozeTask -> CardText.snooze(task, action.until, now, zone)
        is AiAction.UpdateTask -> CardText.update(task, action.changes, now, zone)
        is AiAction.DeleteTask -> CardText.delete(task)
        else -> error("not a change: $action")
    }

    /** The card's main button: Save task / Mark done / Snooze / Move it / Delete (or Try again after a hiccup). */
    fun confirm(cardId: Long) {
        val card = card(cardId) ?: return
        if (!card.canAct()) return
        setStatus(cardId, CardStatus.Working)
        scope.launch {
            val status = try {
                apply(cardId, card.proposal)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                warn("Save failed", e)
                setOutcome(card.proposal.log, logEntry("failed", card.proposal.action) + " (${e.javaClass.simpleName})")
                CardStatus.Failed("That didn't save (${e.message ?: e.javaClass.simpleName}). Try again.", retry = true)
            }
            setStatus(cardId, status)
        }
    }

    fun cancel(cardId: Long) {
        val card = card(cardId) ?: return
        if (card.status != CardStatus.Pending && card.status !is CardStatus.Failed) return
        setStatus(cardId, CardStatus.Cancelled)
        scope.launch { setOutcome(card.proposal.log, logEntry("cancelled", card.proposal.action)) }
    }

    /**
     * The create card's Edit (or a tap on one of its rows): the M1 form with everything filled in. The card is
     * [CardStatus.Editing] until the form is saved ([onFormSaved]) or Chat is back without a save ([onResume]).
     */
    fun edit(cardId: Long) {
        val card = card(cardId) ?: return
        val proposal = card.proposal as? Proposal.Create ?: return
        if (card.status != CardStatus.Pending && card.status !is CardStatus.Failed) return
        setStatus(cardId, CardStatus.Editing)
        val today = clock.instant().atZone(zone()).toLocalDate()
        scope.launch {
            setOutcome(proposal.log, logEntry("editing", proposal.action))
            _events.send(ChatEvent.OpenForm(proposal.action.toForm(today), proposal.sourceText, cardId))
        }
    }

    /** Chat is showing again. A form opened by Edit that came back unsaved leaves its card as it was. */
    fun onResume() {
        val editing = _state.value.items.filterIsInstance<ChatItem.Card>().filter { it.status == CardStatus.Editing }
        if (editing.isEmpty()) return
        editing.forEach { setStatus(it.id, CardStatus.Pending) }
        scope.launch { editing.forEach { setOutcome(it.proposal.log, logEntry("pending", it.proposal.action)) } }
    }

    /** The form opened by [edit] was saved. */
    fun onFormSaved(cardId: Long) {
        val card = card(cardId) ?: return
        if (card.status != CardStatus.Editing && card.status != CardStatus.Pending) return
        setStatus(cardId, CardStatus.Done("Saved from the form."))
        scope.launch { setOutcome(card.proposal.log, logEntry("saved-in-form", card.proposal.action)) }
    }

    /** Undo from the snackbar. */
    /**
     * The snackbar's Undo for a confirmed completion. Suspends in the caller's scope (the app's snackbar queue), so
     * it finishes even if Chat closes meanwhile. False if the task changed since and was left alone.
     */
    suspend fun undo(completed: ChatEvent.Completed): Boolean {
        val restored = tasks.undo(completed.event.undo)
        val id = completed.event.undo.before.id
        setOutcome(completed.log, if (restored) "undone:complete_task#$id" else "undo-refused:complete_task#$id")
        if (restored) setStatus(completed.cardId, CardStatus.Done("Undone. It's back on your list."))
        return restored
    }

    private suspend fun apply(cardId: Long, proposal: Proposal): CardStatus {
        val now = clock.instant()
        val zone = zone()
        when (proposal) {
            is Proposal.Create -> {
                val draft = proposal.action.toDraft(now.atZone(zone).toLocalDate())
                val validation = validateDraft(draft, now, zone)
                if (!validation.isValid) {
                    setOutcome(proposal.log, logEntry("failed", proposal.action) + " (invalid)")
                    return CardStatus.Failed("Something's missing there. Tap Edit to sort it out.")
                }
                val task = draft.toNewTask(validation, now).copy(source = TaskSource.AI, sourceText = proposal.sourceText)
                val id = tasks.add(task)
                setOutcome(proposal.log, logEntry("saved", proposal.action, id))
                return CardStatus.Done("Saved.")
            }
            is Proposal.Change -> {
                val seen = proposal.task
                val fresh = tasks.get(seen.id)
                val problem = when {
                    fresh == null -> "${quoted(seen.title)} is gone now, so there's nothing to change."
                    fresh.updatedAt != seen.updatedAt || !fresh.isOpen() ->
                        "${quoted(seen.title)} changed since you asked, so I left it. Ask me again if you still want this."
                    else -> null
                }
                if (problem != null || fresh == null) {
                    setOutcome(proposal.log, logEntry("stale", proposal.action))
                    return CardStatus.Failed(problem ?: "")
                }
                val action = proposal.action
                val note = when (action) {
                    is AiAction.CompleteTask -> {
                        val event = tasks.complete(fresh.id, fresh.updatedAt)
                            ?: return stale(proposal, seen)
                        _events.send(ChatEvent.Completed(event, cardId, proposal.log))
                        event.message
                    }
                    is AiAction.SnoozeTask -> {
                        val until = action.until.atZone(zone).toInstant()
                        tasks.snooze(fresh.id, until)
                            ?: return failed(proposal, "time passed", "I couldn't snooze it: that time has already passed.")
                        "Snoozed until ${CardText.whenPhrase(action.until.toLocalDate(), action.until.toLocalTime(), now, zone)}."
                    }
                    is AiAction.UpdateTask -> {
                        val updated = fresh.withAiChanges(action.changes, now, zone)
                            ?: return failed(proposal, "doesn't fit", "That change doesn't fit the task. Open it from the list to edit it.")
                        if (!tasks.update(updated)) return stale(proposal, seen)
                        "Updated."
                    }
                    is AiAction.DeleteTask -> {
                        tasks.delete(fresh.id)
                        "Deleted."
                    }
                    else -> return failed(proposal, "unsupported", "I can't do that one.")
                }
                setOutcome(proposal.log, logEntry("saved", action))
                return CardStatus.Done(note)
            }
        }
    }

    private suspend fun failed(proposal: Proposal, reason: String, note: String): CardStatus {
        setOutcome(proposal.log, logEntry("failed", proposal.action) + " ($reason)")
        return CardStatus.Failed(note)
    }

    private suspend fun stale(proposal: Proposal, seen: Task): CardStatus {
        setOutcome(proposal.log, logEntry("stale", proposal.action))
        return CardStatus.Failed("${quoted(seen.title)} changed since you asked, so I left it.")
    }

    private fun Task.isOpen() = status == TaskStatus.ACTIVE || status == TaskStatus.SNOOZED

    /** Pending, a retryable failure, or (for a new task) any failure: Edit can still fix it. */
    private fun ChatItem.Card.canAct(): Boolean = when (val s = status) {
        CardStatus.Pending -> true
        is CardStatus.Failed -> s.retry || proposal is Proposal.Create
        else -> false
    }

    private fun card(cardId: Long): ChatItem.Card? =
        _state.value.items.firstOrNull { it.id == cardId } as? ChatItem.Card

    private fun setStatus(cardId: Long, status: CardStatus) {
        _state.update { state ->
            state.copy(items = state.items.map { if (it.id == cardId && it is ChatItem.Card) it.copy(status = status) else it })
        }
    }

    private fun append(vararg items: ChatItem) {
        _state.update { it.copy(items = it.items + items) }
    }

    private fun newId(): Long = nextId++

    /** Writes the log row; a logging failure never breaks the chat. */
    private suspend fun record(
        input: String,
        capture: RawOutputCapture,
        notes: List<String>,
        parsedOk: Boolean,
        entries: List<String>,
    ): Long? = try {
        actionLog.record(
            inputText = input,
            outputs = capture.outputs.toList(),
            errors = capture.errors.toList(),
            notes = notes,
            parsedOk = parsedOk,
            finalAction = entries.joinToString("; "),
        ).also { outcomes[it] = entries.toMutableList() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        warn("Couldn't write the action log", e)
        null
    }

    private suspend fun setOutcome(log: LogRef?, entry: String) {
        if (log == null) return
        val list = outcomes[log.logId] ?: return
        if (log.slot !in list.indices) return
        list[log.slot] = entry
        try {
            actionLog.setFinalAction(log.logId, list.joinToString("; "))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            warn("Couldn't update the action log", e)
        }
    }

    private companion object {
        const val TAG = "Chat"
    }
}

/** Every "Try again" pill switched off. */
private fun List<ChatItem>.withoutRetries(): List<ChatItem> =
    map { if (it is ChatItem.Wingman && it.retry != null) it.copy(retry = null) else it }
