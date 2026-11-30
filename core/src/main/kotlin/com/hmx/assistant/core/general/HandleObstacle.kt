package com.hmx.assistant.core.general

import com.hmx.assistant.core.prompt.Feedback
import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.tool.ArgError
import com.hmx.assistant.core.tool.Args
import com.hmx.assistant.core.tool.BARRIER_KINDS
import com.hmx.assistant.core.tool.Risk
import com.hmx.assistant.core.tool.ToolContext
import com.hmx.assistant.core.tool.ToolDef
import com.hmx.assistant.core.tool.ToolExecution
import com.hmx.assistant.core.tool.Verb
import com.hmx.assistant.core.tool.ok
import com.hmx.assistant.core.tool.str
import kotlinx.serialization.json.put

/** Say what is blocking the current App or web page and get the next step on how to deal with it. */
internal object HandleObstacle : SurfaceAware {
    override val verb = Verb.HandleObstacle
    override val label = "遇到障碍"
    override val risk = Risk.Read
    override val withScreens = true
    override val def = ToolDef("handle_obstacle",
        Prompts.tool("handle_obstacle"),
        mapOf("kind" to str("What is in the way: popup = a promotion, guide or update dialog that can be closed; login = a sign-in wall; captcha = a human-verification puzzle; access_blocked = the app or site is limiting access (操作频繁, 环境异常, or a verification that keeps coming back); payment = paying, entering a password or an identity check.", BARRIER_KINDS),
            "reason" to str("What on the screen shows it.")),
        listOf("kind"))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        checkSurface(a, ctx)
        val k = a.str("kind")!!
        if (k !in BARRIER_KINDS) throw ArgError("kind", "must be one of ${BARRIER_KINDS.joinToString("|")}")
        a.str("reason", max = 300)
        return ok { put("kind", k); put("hint", hint(k)) }
    }

    private fun hint(kind: String): String = when (kind) {
        "popup" -> Feedback["barrier.popup"]
        "login" -> Feedback["barrier.login"]
        "captcha" -> Feedback["barrier.captcha"]
        "access_blocked" -> Feedback["barrier.access_blocked"]
        else -> Feedback["barrier.payment"]
    }
}
