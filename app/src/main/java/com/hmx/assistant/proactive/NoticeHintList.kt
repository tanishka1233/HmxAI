package com.hmx.assistant.proactive

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.hmx.assistant.MaxApp
import com.hmx.assistant.R
import com.hmx.assistant.core.proactive.NoticeHints
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.task.TaskService
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.ListRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Entrance to "Reminder Worthy": Take the number of items on the capsule from here; click on the number on the capsule, or the line on the active ability page, and write those items as a message for MAX in the conversation ([openTalk]).
 * Do not adjust the model, do not trigger the click or reply that comes with the notification; what happens after writing the conversation (the user replies, the task starts) is the same as other conversations.
 */
object NoticeHintList {
    /** The number of items that have not been read yet; when the active ability switch is turned off, it is 0, and the active ability will not be built (see [FeatureFlags.proactiveChanges]). Don't time it, just follow the changes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun unseenCount(context: Context): Flow<Int> = FeatureFlags.get(context).proactiveChanges().flatMapLatest { on ->
        if (on) (context.applicationContext as MaxApp).proactive.hints.map { it.unseen } else flowOf(0)
    }.distinctUntilChanged()

    /**
     * The user clicked on the reminder: see [ProactiveRuntime.openHintTalk]. Returns id to remind the conversation (set as the current conversation); if there is no one to open, the error is null.
     * Only adjust it where you can see the reminder (when the active ability is on).
     */
    suspend fun openTalk(context: Context): String? = try {
        (context.applicationContext as MaxApp).proactive.openHintTalk()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "could not open the notice talk: ${e.javaClass.simpleName}")
        null
    }

    private const val TAG = "MaxNoticeHint"
}

/**
 * The line on the active ability page (the entrance when the capsule cannot display reminders: the switch is not "Always display", or the person is in MAX): "Worth reminding (N)",
 * The following two numbers are the number of items that have been viewed and those that have been processed without viewing; the click to open is the same reminder dialogue, which is opened in MAX.
 */
@Composable
internal fun NoticeHintEntry(state: NoticeHints.State) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    GroupCard {
        ListRow(
            null, stringResource(R.string.notice_hint_entry, state.unseen),
            stringResource(R.string.notice_hint_feedback, state.seenTotal, state.dismissedUnseenTotal),
            first = true,
            onClick = {
                scope.launch {
                    val id = NoticeHintList.openTalk(context) ?: return@launch
                    runCatching { context.startActivity(TaskService.openAppIntent(context, id)) }
                }
            },
        )
    }
}
