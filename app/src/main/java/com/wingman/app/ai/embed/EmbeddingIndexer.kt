package com.wingman.app.ai.embed

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.os.BatteryManager
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.wingman.app.ai.AiUnavailableException
import com.wingman.app.ai.ModelFiles
import com.wingman.app.data.TaskChange
import com.wingman.app.data.TaskChangeListener
import com.wingman.app.data.db.EmbeddingDao
import com.wingman.app.data.db.EmbeddingEntity
import com.wingman.app.data.db.MemoryDao
import com.wingman.app.data.toDomain
import com.wingman.app.domain.embed.EmbeddingText
import com.wingman.app.domain.embed.Vectors
import com.wingman.app.domain.embed.batchFailedEntirely
import com.wingman.app.domain.embed.planIndex
import dagger.Binds
import dagger.Module
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the `embeddings` table in step with the tasks: every task (done ones too, for memory answers) is embedded as
 * [EmbeddingText.document]; a change to the title, notes or category re-embeds it (the text hash differs), anything
 * else doesn't. Deleted tasks lose their vector by cascade.
 *
 * Runs only while the app is in the foreground or the phone is charging: a task change asks for a debounced one-time
 * job ([EmbeddingIndexWorker], a few seconds later; a burst is one run, and a change during a run appends another,
 * [requestIndex]), the app coming to the foreground asks again, and a daily job that needs charging catches up the
 * rest. Nothing happens without the model file.
 */
@Singleton
class EmbeddingIndexer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val files: ModelFiles,
    private val manager: EmbeddingManager,
    private val memoryDao: MemoryDao,
    private val embeddingDao: EmbeddingDao,
    private val clock: Clock,
) : TaskChangeListener {

    private val lock = Mutex()

    /** Off the caller's thread (a task write may come from the main thread); nothing waits for it. */
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> Log.w(TAG, "Index request failed", e) },
    )

    override suspend fun onTaskChanged(change: TaskChange) {
        scope.launch { if (files.isPresent(ModelFiles.EMBEDDING)) requestIndex() }
    }

    /**
     * Called once from WingmanApp on the main thread: only registers the lifecycle observer; coming to the foreground
     * checks for the model and asks for an index run on IO.
     */
    fun observeForeground() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    scope.launch { if (files.isPresent(ModelFiles.EMBEDDING)) requestIndex() }
                }
            },
        )
    }

    /** The daily catch-up while charging (KEEP). Called from WingmanApp's background scope. */
    fun scheduleDaily() {
        val daily = PeriodicWorkRequestBuilder<EmbeddingIndexWorker>(24, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiresCharging(true).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.KEEP, daily)
    }

    /**
     * Asks for an index run a few seconds from now. Blocking (reads WorkManager's state): call it off the main
     * thread. If a run is already waiting to start, it will see this change too, so nothing is added; if one is
     * running, a run is appended after it (APPEND_OR_REPLACE), so a change made during a run isn't lost.
     */
    fun requestIndex() {
        val workManager = WorkManager.getInstance(context)
        val waiting = runCatching { workManager.getWorkInfosForUniqueWork(NOW).get() }.getOrNull().orEmpty()
            .any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
        if (waiting) return
        val request = OneTimeWorkRequestBuilder<EmbeddingIndexWorker>()
            .setInitialDelay(DEBOUNCE_SECONDS, TimeUnit.SECONDS)
            .build()
        workManager.enqueueUniqueWork(NOW, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    /** Foreground (the app is visible) or charging: the only times indexing runs. */
    fun mayRunNow(): Boolean {
        val foreground = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        val charging = context.getSystemService(BatteryManager::class.java)?.isCharging == true
        return foreground || charging
    }

    /**
     * Embeds every task whose text changed since it was last embedded, in batches, until nothing is left (a change
     * during a run is picked up by the next loop). Returns how many were embedded.
     */
    suspend fun indexNow(): Int = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!manager.isAvailable) return@withLock 0
            embeddingDao.deleteOtherModels(manager.modelTag)
            var total = 0
            repeat(MAX_ROUNDS) {
                val tasks = memoryDao.allTasks().map { it.toDomain() }
                val texts = tasks.associate { it.id to EmbeddingText.document(it) }
                val stored = embeddingDao.hashes(manager.modelTag).associate { it.taskId to it.textHash }
                val plan = planIndex(texts.mapValues { EmbeddingText.hash(it.value) }, stored)
                plan.delete.forEach { embeddingDao.delete(it) }
                if (plan.embed.isEmpty()) return@withLock total
                for (batch in plan.embed.chunked(BATCH)) {
                    val vectors = manager.embedEach(batch.map { texts.getValue(it) })
                    // Every text failing is the engine, not the texts: stop and let a later run try again.
                    if (batchFailedEntirely(vectors)) {
                        throw AiUnavailableException("the embedding model failed on every text")
                    }
                    batch.zip(vectors).forEach { (id, vector) ->
                        // A text the engine refused is stored as a skip (its hash, no vector): it isn't retried until
                        // its text changes, and search ignores it.
                        val row = EmbeddingEntity(
                            taskId = id,
                            model = manager.modelTag,
                            textHash = EmbeddingText.hash(texts.getValue(id)),
                            dim = vector?.size ?: 0,
                            vector = vector?.let(Vectors::toBytes) ?: ByteArray(0),
                            updatedAt = clock.millis(),
                        )
                        try {
                            embeddingDao.upsert(row)
                            if (vector != null) total++
                        } catch (e: SQLiteConstraintException) {
                            // The task was deleted meanwhile (foreign key): nothing to index.
                            Log.i(TAG, "Task $id went while it was being indexed")
                        }
                    }
                }
            }
            total
        }
    }

    companion object {
        private const val TAG = "Embedding"
        const val NOW = "embedding-index"
        const val DAILY = "embedding-index-daily"
        private const val DEBOUNCE_SECONDS = 4L
        private const val BATCH = 16
        private const val MAX_ROUNDS = 5

        internal fun log(message: String) = Log.i(TAG, message)
    }
}

/** One index run ([EmbeddingIndexer.indexNow]), skipped unless the app is in the foreground or the phone charges. */
@HiltWorker
class EmbeddingIndexWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val indexer: EmbeddingIndexer,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!indexer.mayRunNow()) {
            EmbeddingIndexer.log("Index run skipped: in the background and not charging")
            return Result.success()
        }
        return try {
            val count = indexer.indexNow()
            EmbeddingIndexer.log("Indexed $count tasks")
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiUnavailableException) {
            // The model can't run (not imported, failed, switched off): nothing to retry until that changes.
            EmbeddingIndexer.log("Index run stopped: ${e.message}")
            Result.success()
        } catch (e: Exception) {
            Log.e("Embedding", "Index run failed", e)
            Result.retry()
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class EmbeddingModule {
    /** Every task write may change what a task is indexed as. */
    @Binds
    @IntoSet
    abstract fun embeddingIndexer(indexer: EmbeddingIndexer): TaskChangeListener
}
