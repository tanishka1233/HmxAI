package com.hmx.assistant.voicecall

import com.hmx.assistant.R
import com.hmx.assistant.core.frontdesk.DESK_RESULT_MAX_CHARS
import com.hmx.assistant.core.frontdesk.DeskReport
import com.hmx.assistant.frontdesk.DeskNotifier
import com.hmx.assistant.i18n.tr
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Copywriting mapping of the call page: Each type of error and each end reason have an independent statement; RESUMED Timeout
 * Ended(Background) here is translated as "please return to the front desk". The reports at the front desk and the results of direct dispatch of orders by typing also become local terms here.
 */

fun voiceCallErrorText(error: VoiceCallError): String = tr(
    when (error) {
        VoiceCallError.Auth -> R.string.voicecall_error_auth
        VoiceCallError.ConnectTimeout -> R.string.voicecall_error_timeout
        VoiceCallError.Disconnected -> R.string.voicecall_error_disconnected
        VoiceCallError.RateLimited -> R.string.voicecall_error_rate_limited
        VoiceCallError.Provider -> R.string.voicecall_error_provider
        VoiceCallError.MicSilent -> R.string.voicecall_error_mic_silent
        VoiceCallError.AudioFocus -> R.string.voicecall_error_audio_focus
        VoiceCallError.Playback -> R.string.voicecall_error_playback
        VoiceCallError.Busy -> R.string.voicecall_error_busy
    },
)

/** [idleMinutes] is the number of minutes for silent hangup, only used when [EndReason.Idle]. */
fun voiceCallEndText(reason: EndReason, idleMinutes: Int = 0): String = when (reason) {
    EndReason.Hangup -> tr(R.string.voicecall_ended_hangup)
    EndReason.Notification -> tr(R.string.voicecall_ended_notification)
    EndReason.IncomingCall -> tr(R.string.voicecall_ended_incoming)
    EndReason.Idle -> tr(R.string.voicecall_ended_idle, idleMinutes)
    EndReason.Background -> tr(R.string.voicecall_ended_background)
}

/**
 * Prompt given to the model before silently hanging up (not interface text for the user): Conversations that can be followed up with a reply will be relayed by the model in the language of the call;
 * Can't take care of [R.string.voicecall_idle_line].
 */
const val VOICECALL_IDLE_CUE =
    "The call has been quiet for a while. In one short sentence, ask whether the user is still there " +
        "and say you will hang up soon if you hear nothing. Do not call any tool."


/** The sentence next to the status point at the top: In progress is the status word, and the final status is the end/error copy. */
fun voiceCallStatusText(state: VoiceCallState): String = when (state) {
    VoiceCallState.Connecting -> tr(R.string.voicecall_status_connecting)
    VoiceCallState.MicCheck -> tr(R.string.voicecall_status_mic_check)
    is VoiceCallState.Active -> tr(R.string.voicecall_status_active)
    is VoiceCallState.Ended -> voiceCallEndText(state.reason, state.idleMinutes)
    is VoiceCallState.Failed -> voiceCallErrorText(state.error)
}

/** The front desk reported what he said during the call: "So-and-so has been taken care of:..."; the text should be up to [DESK_RESULT_MAX_CHARS] words long. */
fun deskReportSpeech(report: DeskReport): String =
    tr(R.string.voicecall_desk_report, report.title, DeskNotifier.line(report.event).take(DESK_RESULT_MAX_CHARS))

/** The result of typing and dispatching the order directly comes back to the local area: the dispatched order is said to be "processing" (the subsequent progress will be reported by the front desk as usual), but the dispatched order is not completed and the order is not completed. */
fun typedDeskResult(result: JsonObject): String =
    when ((result["status"] as? JsonPrimitive)?.content) {
        "started", "queued", "already_dispatched" -> tr(R.string.voicecall_task_running)
        else -> tr(R.string.voicecall_task_failed)
    }
