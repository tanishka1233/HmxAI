package com.hmx.assistant.core.cap.phone

import com.hmx.assistant.core.tool.ToolContext
import com.hmx.assistant.core.tool.Verb

/** Share a workspace audio to a App, only open the sharing page, but not send it out. */
internal object ShareAudio : ShareFileTool("phone_share_audio", "audio", "音频", "/workspace/out/audio/line.wav") {
    override val verb = Verb.ShareAudio
    override val label = "分享音频到 App"
    override fun available(ctx: ToolContext) = ctx.phone.screen.canShareAudio
    override suspend fun share(ctx: ToolContext, packageName: String, path: String, text: String?) =
        ctx.phone.screen.shareAudio(packageName, path, text)
}
