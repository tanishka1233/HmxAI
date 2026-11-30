package com.hmx.assistant.voicecall.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.chat.ui.ChatCopy
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import com.hmx.assistant.voicecall.VoiceCallState

/** The one that has not yet ended (retry on connection, on connection, error, etc.); if there is no or has been hung up, it is null. Follow the session state changes. */
@Composable
fun VoiceCallController.liveCall(): VoiceCallHolder? {
    val call = (stage as? VoiceCallStage.InCall)?.call ?: return null
    val state by call.session.state.collectAsState()
    return call.takeIf { state !is VoiceCallState.Ended }
}

/**
 * When the call page is not at the top, there is a green bar at the top of all pages: "Call in progress·Return to call" and the timer. Click to return to the call page.
 * It occupies the status bar, and the following pages start below it.
 */
@Composable
fun VoiceCallBar(call: VoiceCallHolder, onClick: () -> Unit) {
    val c = MaxTheme.colors
    val state by call.session.state.collectAsState()
    val startedAt = (state as? VoiceCallState.Active)?.startedAt
    val clock by produceState("", startedAt) {
        if (startedAt == null) return@produceState
        while (true) {
            value = ChatCopy.clock(System.currentTimeMillis() - startedAt)
            kotlinx.coroutines.delay(500)
        }
    }
    Row(
        Modifier.fillMaxWidth().background(c.ok).clickable(role = Role.Button, onClick = onClick)
            .statusBarsPadding().height(36.dp).padding(horizontal = 16.dp).testTag("voicecall-bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(MaxIcons.Handset, null, Modifier.size(15.dp), tint = Color.White)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.voicecall_bar), style = MaxType.Label, color = Color.White, maxLines = 1)
        if (clock.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(clock, style = MaxType.Label, color = Color.White.copy(alpha = 0.85f), maxLines = 1)
        }
    }
}
