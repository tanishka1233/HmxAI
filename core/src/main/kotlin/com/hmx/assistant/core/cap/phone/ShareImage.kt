package com.hmx.assistant.core.cap.phone

import com.hmx.assistant.core.tool.ToolContext
import com.hmx.assistant.core.tool.Verb

/** Share a picture in the workspace to App, which only opens the sharing page and does not send it out. */
internal object ShareImage : ShareFileTool("phone_share_image", "image", "图片",
    "/workspace/out/images/cat.png or /workspace/inbox/photo.jpg") {
    override val verb = Verb.ShareImage
    override val label = "分享图片到 App"
    override fun available(ctx: ToolContext) = ctx.phone.screen.canShareImage
    override suspend fun share(ctx: ToolContext, packageName: String, path: String, text: String?) =
        ctx.phone.screen.shareImage(packageName, path, text)
}
