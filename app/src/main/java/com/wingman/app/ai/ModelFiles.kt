package com.wingman.app.ai

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A model file Wingman knows how to run. [size] and [sha256] identify the official release (null while it isn't
 * known yet: then an import can't be checked and says so).
 */
data class ModelSpec(
    val id: String,
    val label: String,
    val fileName: String,
    val size: Long?,
    val sha256: String?,
)

/**
 * Where the Gemma models live on the phone (`filesDir/models/<release file name>`). Models are never bundled in
 * the APK; Settings → "Import a model" ([ModelImporter]) copies one here, or it's pushed by hand in development
 * (see NOTES.md). Either known model can be present; the **active** one (picked in Settings, else the first one
 * present) is the one the engine loads. [modelFile] and [isImported] keep their M0 meaning: the active model.
 */
@Singleton
class ModelFiles @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences("ai-models", Context.MODE_PRIVATE)

    val modelsDir: File = File(context.filesDir, "models")

    /** An import in progress (or left over by a killed one); renamed onto the model's file once complete. */
    val partFile: File = File(modelsDir, "import.litertlm.part")

    /** LiteRT-LM's caches (an explicit dir: the default is the model's folder), one folder per model. */
    private val cacheRoot: File = File(context.cacheDir, "litertlm")

    fun fileFor(spec: ModelSpec): File = File(modelsDir, spec.fileName)

    fun cacheFor(spec: ModelSpec): File = File(cacheRoot, spec.id)

    fun isPresent(spec: ModelSpec): Boolean = fileFor(spec).let { it.isFile && it.length() > 0 }

    /** The known models that are on the phone. */
    fun installed(): List<ModelSpec> = KNOWN.filter(::isPresent)

    /** The model in use: the one picked in Settings if it's here, else the first one present. Null if none. */
    val activeSpec: ModelSpec?
        get() {
            val present = installed()
            val chosen = prefs.getString(KEY_ACTIVE, null)?.let { id -> KNOWN.firstOrNull { it.id == id } }
            return chosen?.takeIf { it in present } ?: present.firstOrNull()
        }

    fun setActive(spec: ModelSpec) = prefs.edit { putString(KEY_ACTIVE, spec.id) }

    /** The active model's file (E2B's path when none is present, as before). */
    val modelFile: File get() = fileFor(activeSpec ?: E2B)

    /** The active model's cache folder. */
    val engineCacheDir: File get() = cacheFor(activeSpec ?: E2B)

    /** A model is present and active. */
    fun isImported(): Boolean = activeSpec != null

    companion object {
        private const val KEY_ACTIVE = "active_model"

        /** `litert-community/gemma-4-E2B-it-litert-lm`, the release the prompt was tuned on. */
        val E2B = ModelSpec(
            id = "e2b",
            label = "Gemma 4 E2B",
            fileName = "gemma-4-E2B-it.litertlm",
            size = 2_588_147_712L,
            sha256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
        )

        /** `litert-community/gemma-4-E4B-it-litert-lm`, being evaluated against E2B. */
        val E4B = ModelSpec(
            id = "e4b",
            label = "Gemma 4 E4B",
            fileName = "gemma-4-E4B-it.litertlm",
            size = 3_659_530_240L,
            sha256 = "0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0",
        )

        val KNOWN: List<ModelSpec> = listOf(E2B, E4B)

        /**
         * v3: `litert-community/embeddinggemma-2-text-270m-litert-lm`, the text embedding model for semantic search and
         * memory answers. Not a chat model: it's never in [KNOWN] or the active one; `ai/embed/EmbeddingManager` runs it.
         */
        val EMBEDDING = ModelSpec(
            id = "embed",
            label = "EmbeddingGemma 2",
            fileName = "embeddinggemma-2-text-270m.litertlm",
            size = 164_626_432L,
            sha256 = "2d079ee2f6f066b1f368e8d7c819f55214eaef1d0513b312321901f30ab286fb",
        )

        /** Everything the importer recognises: the chat models and the embedding model. */
        val IMPORTABLE: List<ModelSpec> = KNOWN + EMBEDDING

        /** The known release with exactly this size and hash, if any. */
        fun identify(size: Long, sha256: String): ModelSpec? =
            IMPORTABLE.firstOrNull { it.size == size && it.sha256 == sha256 }

        // M0–M4 names, kept for compatibility: they describe E2B.
        val MODEL_FILE_NAME: String = E2B.fileName
        val EXPECTED_SIZE: Long = E2B.size!!
        val EXPECTED_SHA256: String = E2B.sha256!!
    }
}
