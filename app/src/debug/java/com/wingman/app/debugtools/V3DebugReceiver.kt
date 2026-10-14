package com.wingman.app.debugtools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import com.wingman.app.ai.embed.EmbeddingIndexWorker
import com.wingman.app.ai.embed.EmbeddingManager
import com.wingman.app.ai.embed.MemoryAnswerer
import com.wingman.app.ai.embed.SemanticSearch
import com.wingman.app.data.SuggestionRepository
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.LocationTrigger
import com.wingman.app.domain.Task
import com.wingman.app.location.GeofenceManager
import com.wingman.app.location.GeofenceSyncWorker
import com.wingman.app.location.LocationHelper
import com.wingman.app.suggest.NotificationAccess
import com.wingman.app.suggest.SuggestPermissions
import com.wingman.app.suggest.SuggestSettings
import com.wingman.app.suggest.SuggestionScanWorker
import com.wingman.app.domain.suggest.NotificationScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.time.Clock
import javax.inject.Inject

/**
 * Debug builds only: drives the v3 backend from adb (no UI yet). Results go to logcat, tag `V3Debug`:
 * ```
 * adb shell am broadcast -n com.wingman.app/com.wingman.app.debugtools.V3DebugReceiver -a com.wingman.app.debug.V3 --es cmd <cmd> [--es arg "<text>"]
 * ```
 * Commands: `status`, `suggestions`, `accept` / `dismiss` (arg = id), `scan` (SMS + calendar now), `geotask`
 * (arg = "lat,lng,radius,ARRIVE|LEAVE,label,title"), `geosync`, `here` (current location), `index`, `search` (arg =
 * query), `memory` (arg = question), `complete` / `delete` (arg = task id), `clearSuggestions`, `unloadEmbed`, `scope` (arg = DEFAULT_APPS | ALL_EXCEPT_MESSAGING).
 *
 * A broadcast has about 10 s: the slow commands (`scan`, `geosync`, `index`) only enqueue their worker and log
 * "queued"; their results appear under the workers' tags (`Suggestions`, `Geofences`, `Embedding`). Everything else is
 * cut off after [TIMEOUT_MS].
 */
@AndroidEntryPoint
class V3DebugReceiver : BroadcastReceiver() {

    @Inject lateinit var suggestions: SuggestionRepository
    @Inject lateinit var tasks: TaskRepository
    @Inject lateinit var geofences: GeofenceManager
    @Inject lateinit var location: LocationHelper
    @Inject lateinit var embeddings: EmbeddingManager
    @Inject lateinit var search: SemanticSearch
    @Inject lateinit var memory: MemoryAnswerer
    @Inject lateinit var clock: Clock
    @Inject lateinit var settings: SuggestSettings

    override fun onReceive(context: Context, intent: Intent) {
        val cmd = intent.getStringExtra("cmd") ?: return
        val arg = intent.getStringExtra("arg").orEmpty()
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                withTimeout(TIMEOUT_MS) { run(context, cmd, arg) }
            } catch (e: Throwable) {
                log("$cmd failed: $e")
                Log.w(TAG, "$cmd failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun run(context: Context, cmd: String, arg: String) {
        when (cmd) {
            "status" -> log(
                "notificationAccess=${NotificationAccess.isGranted(context)} sms=${SuggestPermissions.smsGranted(context)} " +
                    "calendar=${SuggestPermissions.calendarGranted(context)} location=${location.permissionState()} " +
                    "embedding=${embeddings.state.value} available=${embeddings.isAvailable} " +
                    "fences=${geofences.registered().keys}",
            )
            "suggestions" -> suggestions.recent().forEach {
                log("#${it.id} ${it.status} ${it.source} \"${it.title}\" ${it.kind}/${it.category} due=${it.dueAt?.let(java.time.Instant::ofEpochMilli)} allDay=${it.allDay} amount=${it.amount} key=${it.sourceKey} origin=${it.origin} task=${it.taskId} | ${it.snippet}")
            }
            "accept" -> log("accept ${arg} → task ${suggestions.accept(arg.toLong())}")
            "dismiss" -> log("dismiss ${arg} → ${suggestions.dismiss(arg.toLong())}")
            "scan" -> {
                SuggestionScanWorker.runNow(context)
                log("scan queued (SMS since the last scan + calendar; see tag Suggestions)")
            }
            "geotask" -> {
                val p = arg.split(",").map { it.trim() }
                val now = clock.millis()
                val id = tasks.add(
                    Task(
                        title = p[5], createdAt = now, updatedAt = now, lat = p[0].toDouble(), lng = p[1].toDouble(),
                        radiusMeters = p[2].toInt(), locationTrigger = LocationTrigger.valueOf(p[3]), locationLabel = p[4],
                    ),
                )
                log("geotask → task $id; fences=${geofences.registered().keys}")
            }
            "geosync" -> {
                GeofenceSyncWorker.enqueue(context, force = true)
                log("forced geofence sync queued (see tag Geofences); registered now=${geofences.registered()}")
            }
            "here" -> log("current location: ${location.currentLocation()}")
            "index" -> {
                // No debounce; the worker still needs the foreground or charging (an emulator usually charges).
                WorkManager.getInstance(context).enqueue(OneTimeWorkRequest.from(EmbeddingIndexWorker::class.java))
                log("index run queued (see tag Embedding; last load ${embeddings.lastLoadMs} ms, last embed ${embeddings.lastEmbedMs} ms)")
            }
            "search" -> search.search(arg, k = 8, minScore = -1f).forEach {
                log("hit task ${it.taskId} ${tasks.get(it.taskId)?.title} score=${"%.3f".format(it.score)}")
            }
            "memory" -> log("memory: ${memory.answerDetailed(arg)}")
            "complete" -> log("complete $arg → ${tasks.complete(arg.toLong()) != null}")
            "delete" -> tasks.delete(arg.toLong()).also { log("deleted task $arg") }
            "clearSuggestions" -> suggestions.clearAll().also { log("suggestions cleared") }
            "unloadEmbed" -> embeddings.unload().also { log("embedding engine released") }
            "scope" -> settings.setNotificationScope(NotificationScope.valueOf(arg)).also { log("notification scope $arg") }
            else -> log("unknown command $cmd")
        }
    }

    private fun log(message: String) = Log.i(TAG, message)

    private companion object {
        const val TAG = "V3Debug"
        /** Well under the ~10 s a broadcast may run (goAsync); the slow commands go to WorkManager instead. */
        const val TIMEOUT_MS = 8_000L
    }
}
