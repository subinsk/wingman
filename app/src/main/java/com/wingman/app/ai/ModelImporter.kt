package com.wingman.app.ai

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import android.util.Log
import com.wingman.app.ai.embed.EmbeddingManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

sealed interface ImportState {
    /** Nothing running. [note] is the outcome of the last action ("Import cancelled."), if any. */
    data class Idle(val note: String? = null) : ImportState

    /** [total] is null when the file picker didn't say how big the file is. */
    data class Copying(val copied: Long, val total: Long?) : ImportState

    /**
     * Copied, but not a release I know. [guess] is the model it's probably meant to be (from the file name), and
     * where it goes on "Use anyway"; when [guess] has no reference size and hash yet, it simply couldn't be checked.
     * The copy waits as the `.part` file for "Use anyway" or "Discard".
     */
    data class Mismatch(val size: Long, val sha256: String, val guess: ModelSpec) : ImportState

    /** Moving a file into place, removing one, or switching models: [what] says which ("Installing Gemma 4 E2B…"). */
    data class Working(val what: String) : ImportState

    data class Done(val model: ModelSpec, val check: ModelCheck) : ImportState

    data class Failed(val message: String) : ImportState
}

/**
 * Settings → "Import a model": copies the `.litertlm` file the user picked (ACTION_OPEN_DOCUMENT) into
 * `filesDir/models`, through a `.part` file and an atomic rename, hashing it on the way. The size and SHA-256 say
 * which known model it is (E2B or E4B, [ModelFiles.KNOWN]); it's saved under that release's file name and becomes
 * the active model. A singleton with its own scope, so the copy (2.6 to 3.7 GB, a minute or two) carries on across
 * rotation and leaving Settings; it's cancellable. Free space is checked first. A file that matches no release is
 * a warning, not a block ("Use anyway").
 */
@Singleton
class ModelImporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val files: ModelFiles,
    private val settings: AiSettings,
    private val manager: ModelManager,
    /** v3: the embedding model file is released by its own engine, not the chat model's. */
    private val embeddings: Provider<EmbeddingManager>,
) {
    /** Any failure that slips through ends as a plain message in Settings, never as a crash. */
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e ->
            Log.w(TAG, "Model file work failed", e)
            _state.value = ImportState.Failed("That didn't work (${e.message ?: e.javaClass.simpleName}). Try again.")
        },
    )

    /** The one file operation running (copy, install, discard, remove, switch). Touched on the main thread. */
    private var job: Job? = null

    private val _state = MutableStateFlow<ImportState>(ImportState.Idle())
    val state: StateFlow<ImportState> = _state.asStateFlow()

    /**
     * A copy the process didn't live to finish (or an unanswered mismatch) is up to 3.7 GB of nothing. Deleted off the
     * main thread; a new copy waits for it.
     */
    private val cleanup: Job = scope.launch { files.partFile.delete() }

    fun start(uri: Uri) {
        if (_state.value is ImportState.Mismatch) return
        exclusive(ImportState.Copying(0, null)) {
            try {
                cleanup.join()
                copy(uri)
            } catch (e: CancellationException) {
                withContext(NonCancellable) { files.partFile.delete() }
                _state.value = ImportState.Idle("Import cancelled.")
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Import failed", e)
                files.partFile.delete()
                _state.value = ImportState.Failed(
                    "Couldn't copy that file (${e.message ?: e.javaClass.simpleName}). Try picking it again.",
                )
            }
        }
    }

    /** Cancels a copy (moving a finished file into place isn't interrupted). */
    fun cancel() {
        if (_state.value is ImportState.Copying) job?.cancel()
    }

    /** The unrecognised copy goes in anyway, as [ImportState.Mismatch.guess]. A second tap does nothing. */
    fun useAnyway() {
        val mismatch = _state.value as? ImportState.Mismatch ?: return
        exclusive(ImportState.Working("Installing ${mismatch.guess.label}…")) {
            install(mismatch.guess, ModelCheck.MISMATCH_USED_ANYWAY)
        }
    }

    fun discard() {
        if (_state.value !is ImportState.Mismatch) return
        exclusive(ImportState.Working("Discarding that file…")) {
            files.partFile.delete()
            _state.value = ImportState.Idle("Discarded that file.")
        }
    }

    /** Unloads and deletes [spec]'s file and its engine cache. Another model present becomes the active one. */
    fun remove(spec: ModelSpec) {
        exclusive(ImportState.Working("Removing ${spec.label}…")) {
            unloaded(spec) {
                files.fileFor(spec).delete()
                files.cacheFor(spec).deleteRecursively()
            }
            settings.setModelCheck(spec, ModelCheck.UNKNOWN)
            _state.value = ImportState.Idle("${spec.label} removed.")
        }
    }

    /** Settings: use [spec] (already on the phone) from now on. The engine reloads on the next message. */
    fun activate(spec: ModelSpec) {
        if (!files.isPresent(spec) || spec == ModelFiles.EMBEDDING) return
        exclusive(ImportState.Working("Switching to ${spec.label}…")) {
            manager.withUnloaded { files.setActive(spec) }
            _state.value = ImportState.Idle("Using ${spec.label} now.")
        }
    }

    /**
     * Starts [block] unless another file operation is running (a double tap, Discard during an install). [busy] is
     * shown from the tap on, so the buttons go away at once; a failure becomes a message, never a crash.
     */
    private fun exclusive(busy: ImportState, block: suspend () -> Unit) {
        if (job?.isActive == true) return
        _state.value = busy
        job = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Model file work failed", e)
                _state.value = ImportState.Failed("That didn't work (${e.message ?: e.javaClass.simpleName}). Try again.")
            }
        }
    }

    fun clearNote() {
        val current = _state.value
        if (job?.isActive != true &&
            (current is ImportState.Idle || current is ImportState.Done || current is ImportState.Failed)
        ) {
            _state.value = ImportState.Idle()
        }
    }

    private suspend fun copy(uri: Uri) {
        val resolver = context.contentResolver
        var size: Long? = null
        var name: String? = null
        resolver.query(uri, arrayOf(OpenableColumns.SIZE, OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                size = if (c.isNull(0)) null else c.getLong(0).takeIf { it > 0 }
                name = if (c.isNull(1)) null else c.getString(1)
            }
        }
        files.modelsDir.mkdirs()
        files.partFile.delete()
        val largest = ModelFiles.KNOWN.mapNotNull { it.size }.maxOrNull() ?: ModelFiles.EXPECTED_SIZE
        val need = (size ?: largest) + SPACE_MARGIN
        val free = StatFs(files.modelsDir.absolutePath).availableBytes
        if (free < need) {
            _state.value = ImportState.Failed(
                "Not enough space: I need ${gb(need)} free and there's ${gb(free)}. Free some up and try again.",
            )
            return
        }
        _state.value = ImportState.Copying(0, size)

        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        var reported = 0L
        val input = resolver.openInputStream(uri) ?: throw IOException("the file picker gave nothing to read")
        input.use { source ->
            files.partFile.outputStream().use { sink ->
                val buffer = ByteArray(BUFFER_BYTES)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = source.read(buffer)
                    if (read < 0) break
                    sink.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                    copied += read
                    if (copied - reported >= REPORT_EVERY_BYTES) {
                        reported = copied
                        _state.value = ImportState.Copying(copied, size)
                    }
                }
                sink.fd.sync()
            }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
        val known = ModelFiles.identify(copied, sha)
        if (known != null) {
            _state.value = ImportState.Working("Installing ${known.label}…")
            install(known, ModelCheck.MATCH)
        } else {
            Log.w(TAG, "Model not recognised: $name, $copied bytes, sha256 $sha")
            _state.value = ImportState.Mismatch(copied, sha, guessModel(name))
        }
    }

    private suspend fun install(spec: ModelSpec, check: ModelCheck) {
        // The engine may map the file being replaced: release it, and keep it released (no message can reload the
        // old file) until the new file and its fresh cache are in place.
        unloaded(spec) {
            Files.move(
                files.partFile.toPath(),
                files.fileFor(spec).toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            // Compiled programs and weight caches belong to the old file.
            files.cacheFor(spec).deleteRecursively()
            settings.setModelCheck(spec, check)
            if (spec != ModelFiles.EMBEDDING) files.setActive(spec)
        }
        _state.value = ImportState.Done(spec, check)
        if (spec == ModelFiles.EMBEDDING) embeddings.get().onModelInstalled()
    }

    /** [block] with the engine that may map [spec]'s file released and held released. */
    private suspend fun <T> unloaded(spec: ModelSpec, block: suspend () -> T): T =
        if (spec == ModelFiles.EMBEDDING) embeddings.get().withUnloaded(block) else manager.withUnloaded(block)

    private companion object {
        const val TAG = "ModelImporter"
        const val BUFFER_BYTES = 1 shl 20
        const val REPORT_EVERY_BYTES = 16L shl 20
        const val SPACE_MARGIN = 200L shl 20
    }
}

/** Which known model an unrecognised file is probably meant to be, from its name ("…E4B…"); E2B otherwise. */
fun guessModel(fileName: String?): ModelSpec {
    val name = fileName.orEmpty().lowercase(Locale.ROOT)
    if (name.contains("embedding")) return ModelFiles.EMBEDDING
    return ModelFiles.KNOWN.firstOrNull { name.contains(it.id) } ?: ModelFiles.E2B
}

/** "2.4 GB" (GiB, as the Files app shows). */
fun gb(bytes: Long): String = "%.1f GB".format(Locale.ENGLISH, bytes / (1024.0 * 1024 * 1024))

