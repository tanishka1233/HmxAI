package com.hmx.assistant.wechat

import com.hmx.assistant.MaxApp
import com.hmx.assistant.core.run.Channel
import com.hmx.assistant.core.run.Delivery
import com.hmx.assistant.core.run.DeliveryState
import com.hmx.assistant.core.run.Outbox
import com.hmx.assistant.core.cap.wechat.WechatAccount
import com.hmx.assistant.core.cap.wechat.WechatOwnerPort
import com.hmx.assistant.core.cap.wechat.WechatOwnerResult
import java.security.MessageDigest

/**
 * The exit of the host result push: snapshot account and delivery target during construction, re-read and compare when sending - it will be judged by changing the binding, deactivating or thread failure during operation.
 * Not available and not sent even once. Delivery experience [Outbox]: The same text will only be sent once for the same run, and the ending will not be automatically re-sent.
 */
class AndroidWechatOwnerPort internal constructor(
    private val store: WechatStore,
    private val channel: Channel,
    private val outbox: Outbox,
    private val runKey: String,
) : WechatOwnerPort {
    constructor(app: MaxApp, runKey: String) : this(app.wechat.store, app.wechat.channel, app.outbox, runKey)

    private val expectedAccount: WechatAccount? = store.account()
    private val expectedPeer = store.boundOwnerPeer()

    override suspend fun send(text: String): WechatOwnerResult {
        val account = expectedAccount
        val peer = expectedPeer
        if (account == null || peer == null) {
            return WechatOwnerResult(WechatOwnerResult.Status.Unavailable,
                "No WeChat chat is bound to the owner; nothing was sent.")
        }
        if (store.account() != account || store.boundOwnerPeer() != peer) {
            return WechatOwnerResult(WechatOwnerResult.Status.Unavailable,
                "The WeChat binding changed or was paused during this run; nothing was sent.")
        }
        val id = "owner-send:$runKey:${sha256(peer.threadId + text)}"
        val record = outbox.deliver(channel, peer, Delivery.Result(id, peer.threadId, text))
        return when (record.state) {
            DeliveryState.Delivered -> WechatOwnerResult(WechatOwnerResult.Status.Delivered)
            DeliveryState.Uncertain -> WechatOwnerResult(WechatOwnerResult.Status.Uncertain,
                "The message was handed to the channel but delivery was not confirmed; it was not resent.")
            else -> WechatOwnerResult(WechatOwnerResult.Status.Failed,
                "The WeChat channel did not accept the message.")
        }
    }

    private companion object {
        fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(16)
    }
}
