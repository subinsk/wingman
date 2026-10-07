package com.wingman.app.ai

import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Collects the raw model replies (and engine errors) of one parse, for the action log and the Debug screen.
 * Put it in the coroutine context around `AiParser.parse`; [LiteRtEngine] adds to whichever capture the calling
 * coroutine carries, so parses running side by side (Chat and Debug's test sentences) don't mix.
 */
class RawOutputCapture : AbstractCoroutineContextElement(Key) {
    val outputs: MutableList<String> = CopyOnWriteArrayList()
    val errors: MutableList<String> = CopyOnWriteArrayList()

    companion object Key : CoroutineContext.Key<RawOutputCapture>
}
