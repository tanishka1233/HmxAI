package com.hmx.assistant.task

import com.hmx.assistant.core.run.ChannelPeer
import com.hmx.assistant.core.run.RunOrigin
import com.hmx.assistant.wechat.WechatChannel

/**
 * When starting a run, unlocking is provided for scheduled tasks, authorized WeChat tasks, or interface tasks with the local switch turned on; the corresponding authorization will still be re-read during actual unlocking.
 * Other sources (MCP, subtasks) can never obtain unlock authorization.
 */
internal fun taskUnlockAuthorization(
    origin: RunOrigin,
    peer: ChannelPeer?,
    localUnlockEnabled: () -> Boolean = { false },
    canUnlockWechat: (ChannelPeer?) -> Boolean,
): (() -> Boolean)? = when {
    origin == RunOrigin.Trigger -> ({ true })
    origin == RunOrigin.Channel && peer?.channelId == WechatChannel.ID && canUnlockWechat(peer) ->
        ({ canUnlockWechat(peer) })
    origin == RunOrigin.Ui && localUnlockEnabled() -> ({ localUnlockEnabled() })
    else -> null
}
