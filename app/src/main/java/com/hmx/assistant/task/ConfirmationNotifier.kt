package com.hmx.assistant.task

import com.hmx.assistant.core.cap.root.ROOT_CONFIRM_APP
import com.hmx.assistant.i18n.tr
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.hmx.assistant.R
import com.hmx.assistant.task.alertQuietly
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.safety.gate.ConfirmationRequest
import com.hmx.assistant.core.safety.gate.IrrevAction

/**
 * Confirm the text on cards and notifications. Fields are written by the model: they can only be used as plain text (no tags are parsed);
 * Newlines and line separators are pressed into spaces, and control characters, zero-width characters and text direction control characters are removed;
 * If the "·" and colon in the field are replaced with other symbols, the fake "·Amount:" type of field cannot be spelled out.
 */
object ConfirmationCopy {
    /** The number of words displayed in that line when collapsed. */
    const val CONTENT_MAX = 60
    /** The maximum number of words that can be displayed in expanded cards and notifications (the same as the upper limit when reporting). */
    const val DETAIL_MAX = 200
    /** Confirm the instructions on the card: You only need to agree to the operation of spending money, and only agree to this once at a time. */
    val NOTE: String get() = tr(R.string.confirm_note)

    fun actionLabel(action: IrrevAction): String = when (action) {
        IrrevAction.send -> tr(R.string.chat_send)
        IrrevAction.pay -> tr(R.string.confirm_pay)
        IrrevAction.delete -> tr(R.string.confirm_delete)
        IrrevAction.order -> tr(R.string.confirm_order)
        IrrevAction.submit -> tr(R.string.confirm_submit)
        IrrevAction.other -> tr(R.string.confirm_other)
    }

    /** root The command is not in App: The card title says it is a root command, "where" says the entire phone, and the command is displayed in its entirety (ask only if you know how to change things). */
    private fun root(r: ConfirmationRequest) = r.app == ROOT_CONFIRM_APP

    fun title(r: ConfirmationRequest) = tr(R.string.confirm_title, if (root(r)) tr(R.string.confirm_root) else actionLabel(r.action))

    /** The collapsed line: "In <App name> · Object: <to whom> · Content: <first 60 words> · Amount: <how much>"; do not write empty fields. */
    fun body(r: ConfirmationRequest, appName: String): String = fields(r, appName, CONTENT_MAX).joinToString(" · ")

    /** Expanded card and notification large text: one field per line, with complete content displayed (up to 200 words). */
    fun detail(r: ConfirmationRequest, appName: String): String = fields(r, appName, if (root(r)) Int.MAX_VALUE else DETAIL_MAX).joinToString("\n")

    private fun fields(r: ConfirmationRequest, appName: String, contentMax: Int): List<String> {
        val content = plain(r.content).let { if (it.length > contentMax) it.take(contentMax) + "…" else it }
        return listOfNotNull(
            tr(R.string.confirm_in_app, if (root(r)) tr(R.string.confirm_root_where) else plain(appName)),
            plain(r.target).takeIf { it.isNotEmpty() }?.let { tr(R.string.confirm_target, it) },
            content.takeIf { it.isNotEmpty() }?.let { tr(R.string.confirm_content, it) },
            r.amount?.let(::plain)?.takeIf { it.isNotEmpty() }?.let { tr(R.string.payment_amount, it) },
        )
    }

    private val INVISIBLE = Regex("[\\u061C\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]")
    private val SPACES = Regex("[\\s\\u2028\\u2029\\u0085\\u00A0\\u3000]+")

    private fun plain(s: String) = s.replace(INVISIBLE, "").replace(SPACES, " ")
        .filterNot { Character.isISOControl(it) }
        .replace('·', '/').replace(':', '∶').replace('：', '∶')
        .trim()
}

/** Eye-catching notice for confirming the level: and taking over the same high-priority channel, buttons "Agree" and "Disagree". */
object ConfirmationNotifier {
    /** Notification buttons and card buttons bring it, and the service accordingly discards answers clicked on old notifications and old cards. */
    const val EXTRA_REQUEST = "confirmation_request"

    /** The display name of App; use the package name when it cannot be read (not installed, the package is not visible). */
    fun appLabel(context: Context, packageName: String): String = if (packageName == ROOT_CONFIRM_APP) tr(R.string.confirm_root_where) else try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString().ifBlank { packageName }
    } catch (_: PackageManager.NameNotFoundException) {
        packageName
    }

    /** Declare a number each time: Each time the loop declares, a new waiting state is created. The service and interface in the same process get the same object. */
    fun requestKey(state: TaskState.WaitingConfirmation): Int = System.identityHashCode(state)

    /** The buttons Intent and data: are different for each declaration and each button is different. The system will not replace the buttons on the old notice with the new one. */
    fun intentData(key: Int, approve: Boolean) = "mika-confirm://request/$key/" + if (approve) "approve" else "decline"

    fun build(
        context: Context, channel: String, state: TaskState.WaitingConfirmation, service: Class<*>, approveAction: String, declineAction: String,
        contentIntent: PendingIntent,
        /** When several tasks are waiting for confirmation at the same time, each uses a request code, and the button carries [runExtra] to indicate which task it is. */
        codeOffset: Int = 0,
        runExtra: Pair<String, String>? = null,
        /** The message is sent but does not sound or the banner pops up (when the suspended capsule is being displayed), see [alertQuietly]. */
        quiet: Boolean = false,
    ): Notification {
        val r = state.request
        val key = requestKey(state)
        val app = appLabel(context, r.app)
        fun button(title: Int, action: String, approve: Boolean, code: Int): Notification.Action {
            val pi = PendingIntent.getService(
                context, code + codeOffset,
                Intent(context, service).setAction(action).setData(Uri.parse(intentData(key, approve))).putExtra(EXTRA_REQUEST, key)
                    .apply { runExtra?.let { (k, v) -> putExtra(k, v) } },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
            )
            return Notification.Action.Builder(null, context.getString(title), pi).apply {
                // Click "Agree" on the lock screen to unlock it first
                if (approve && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAuthenticationRequired(true)
            }.build()
        }
        // Only the type of operation you need to agree to is shown on the lock screen. The objects and content can only be seen after unlocking them.
        val public = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ConfirmationCopy.title(r))
            .setContentText(context.getString(R.string.confirmation_locked_hint))
            .build()
        return Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ConfirmationCopy.title(r))
            .setContentText(ConfirmationCopy.body(r, app))
            .setStyle(Notification.BigTextStyle().bigText(ConfirmationCopy.detail(r, app)))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent)
            .addAction(button(R.string.action_approve, approveAction, true, 20))
            .addAction(button(R.string.action_decline, declineAction, false, 21))
            .apply { if (quiet) alertQuietly() }
            .build()
    }
}
