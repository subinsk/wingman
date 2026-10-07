package com.wingman.app.ai

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where the Gemma model lives on the phone. The model is never bundled in the APK;
 * M4 adds the "Import model" flow that copies it here.
 */
@Singleton
class ModelFiles @Inject constructor(
    @ApplicationContext context: Context,
) {
    val modelFile: File = File(File(context.filesDir, "models"), MODEL_FILE_NAME)

    fun isImported(): Boolean = modelFile.isFile && modelFile.length() > 0

    companion object {
        const val MODEL_FILE_NAME = "gemma-4-E2B-it.litertlm"
    }
}
