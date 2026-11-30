package com.hmx.assistant.core.cap.phone

import com.hmx.assistant.core.tool.ToolContext
import com.hmx.assistant.core.tool.Verb

/** Share the workspace video to a App, which will only open the sharing page and not send it out. */
internal object ShareVideo : ShareFileTool("phone_share_video", "video", "视频", "/workspace/out/video/clip.mp4") {
    override val verb = Verb.ShareVideo
    override val label = "分享视频到 App"
    override fun available(ctx: ToolContext) = ctx.phone.screen.canShareVideo
    override suspend fun share(ctx: ToolContext, packageName: String, path: String, text: String?) =
        ctx.phone.screen.shareVideo(packageName, path, text)
}
