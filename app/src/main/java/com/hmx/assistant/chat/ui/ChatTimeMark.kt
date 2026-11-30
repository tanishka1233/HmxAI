package com.hmx.assistant.chat.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType

/** After a while, between the two rounds, there is a line of small, light-colored words in the center: time (see [timeMarkAt]). */
@Composable
internal fun TimeMarkLine(ms: Long, key: String) {
    val context = LocalContext.current
    Text(
        chatTime(context, ms),
        Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 10.dp).testTag(key),
        style = MaxType.Hint, color = MaxTheme.colors.ink3, textAlign = TextAlign.Center, maxLines = 1,
    )
}

/** Time in the conversation: Today's is only given the time, yesterday's is "yesterday 21:30", and the earlier date is included. */
internal fun chatTime(context: Context, ms: Long): String =
    if (!DateUtils.isToday(ms) && DateUtils.isToday(ms + DateUtils.DAY_IN_MILLIS)) {
        context.getString(R.string.chat_time_yesterday, DateUtils.formatDateTime(context, ms, DateUtils.FORMAT_SHOW_TIME))
    } else {
        callTime(context, ms)
    }
