package com.wingman.app.debugtools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.wingman.app.ai.AiSettings
import com.wingman.app.ai.ModelFiles
import com.wingman.app.backup.BackupManager
import com.wingman.app.data.TaskRepository
import com.wingman.app.reminders.BriefSettings
import com.wingman.app.reminders.MorningBriefWorker
import com.wingman.app.voice.VoiceParser
import com.wingman.app.voice.VoiceRecorder
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.components.SingletonComponent
import java.time.LocalTime
import javax.inject.Inject

/**
 * Debug builds only. v2 checks from adb, no UI needed (the receiver is guarded by DUMP, which the shell has):
 * ```
 * adb shell am broadcast -n com.wingman.app/com.wingman.app.debugtools.DebugReceiver -a com.wingman.app.debug.BRIEF_NOW
 * adb shell am broadcast -n com.wingman.app/com.wingman.app.debugtools.DebugReceiver -a com.wingman.app.debug.BRIEF_SET --ez enabled true --es time 08:00
 * adb shell am broadcast -n com.wingman.app/com.wingman.app.debugtools.DebugReceiver -a com.wingman.app.debug.BRIEF_ALARM
 * adb shell am broadcast -n com.wingman.app/com.wingman.app.debugtools.DebugReceiver -a com.wingman.app.debug.BRIEF_STATUS
 * ```
 * BRIEF_NOW posts a brief whatever the settings say; BRIEF_ALARM runs the alarm's path (respects on/off and
 * "already sent today"); results go to logcat (tag WingmanDebug, and WingmanReminders for the worker).
 */
@AndroidEntryPoint
class DebugReceiver : BroadcastReceiver() {

    @Inject lateinit var briefSettings: BriefSettings

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "com.wingman.app.debug.BRIEF_NOW" -> MorningBriefWorker.runNow(context)
            "com.wingman.app.debug.BRIEF_ALARM" -> MorningBriefWorker.enqueue(context)
            "com.wingman.app.debug.BRIEF_SET" -> {
                intent.getStringExtra("time")?.let { text ->
                    runCatching { LocalTime.parse(text) }.onSuccess(briefSettings::setTime)
                        .onFailure { Log.w(TAG, "Bad time \"$text\" (use HH:mm)") }
                }
                if (intent.hasExtra("enabled")) briefSettings.setEnabled(intent.getBooleanExtra("enabled", false))
            }
            "com.wingman.app.debug.BRIEF_STATUS" -> Unit
            else -> return
        }
        Log.i(
            TAG,
            "${intent.action}: brief enabled=${briefSettings.enabled.value} time=${briefSettings.time.value} " +
                "lastPosted=${briefSettings.lastPostedOn()}",
        )
    }

    private companion object {
        const val TAG = "WingmanDebug"
    }
}

/** Debug builds only: lets instrumented tests (run with `am instrument`) reach the app's real singletons. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface DebugEntryPoint {
    fun backupManager(): BackupManager
    fun taskRepository(): TaskRepository
    fun voiceParser(): VoiceParser
    fun voiceRecorder(): VoiceRecorder
    fun aiSettings(): AiSettings
    fun modelFiles(): ModelFiles
}
