package com.hmx.assistant.voice.ui

import android.Manifest
import android.content.Context
import androidx.core.app.ActivityCompat
import com.hmx.assistant.browser.ui.findActivity

/**
 * The mark indicating that the recording permission has been denied, and the judgment that "the system will no longer pop up the box". Each entry is recorded in its own prefs file ([InputBar] press and hold to talk, [Call] to talk),
 * The keys are all `mic_denied`; the file name and key already exist on the user’s phone and cannot be changed.
 */
internal class MicDenial private constructor(private val prefs: String) {
    fun denied(context: Context): Boolean =
        context.getSharedPreferences(prefs, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun record(context: Context, denied: Boolean) =
        context.getSharedPreferences(prefs, Context.MODE_PRIVATE).edit().putBoolean(KEY, denied).apply()

    /** It was rejected, and the system no longer pops up the box and there should be no explanation: it can only be opened on the permission page of App. */
    fun blocked(context: Context): Boolean {
        val activity = context.findActivity()
        return denied(context) && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
    }

    companion object {
        private const val KEY = "mic_denied"
        val InputBar = MicDenial("voice_input")
        val Call = MicDenial("voice_call")
    }
}
