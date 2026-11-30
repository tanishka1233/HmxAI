package com.hmx.assistant.core.tool

/**
 * The tool waits for a reply from the user in its own execute (the same consent for its own operation).
 * When there is no one to ask (unattended, timed out, channel unable to answer), null is returned; the caller must reject the request and never agree automatically.
 */
internal interface AskPort {
    suspend fun awaitAnswer(prompt: String, options: List<String>?): String?
}
