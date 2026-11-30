package com.hmx.assistant.core.cap.phone

import com.hmx.assistant.core.safety.gate.IrreversibleDetector
import com.hmx.assistant.core.prompt.Feedback
import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.tool.Args
import com.hmx.assistant.core.tool.Risk
import com.hmx.assistant.core.tool.ToolContext
import com.hmx.assistant.core.tool.ToolDef
import com.hmx.assistant.core.tool.ToolExecution
import com.hmx.assistant.core.tool.Verb
import com.hmx.assistant.core.tool.argStr
import com.hmx.assistant.core.tool.fail
import com.hmx.assistant.core.tool.str
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.hmx.assistant.core.tool.LinkPolicy
import com.hmx.assistant.core.screen.uistate.action
import com.hmx.assistant.core.screen.uistate.session

/**
 * Opens a link or settings page; only available when the speed boost switch deepLinks is on. In the irreversible judgment, it just opens the page;
 * When landing on the payment page, let the model be handed over to the user, and the operations on the page will pass the level as usual.
 */
internal object OpenLink : PhoneTool {
    override val verb = Verb.OpenLink
    override val batchable = true
    override val routable = true
    override val risk = Risk.Write
    override val showsScreenAfter = true
    override val logged = true
    override val def = ToolDef("phone_open_link",
        Prompts.tool("phone_open_link", "settings_actions" to LinkPolicy.SETTINGS_ACTIONS.joinToString(), "app_details" to LinkPolicy.APP_DETAILS),
        mapOf(
            "uri" to str("The link to open, e.g. a link from the reference notes, or package:<name> for app details."),
            "action" to str("An Android settings action from the list above."),
            "package" to str("Exact package name of the app that should open the link; required for http(s) links."),
        ))

    override fun available(ctx: ToolContext) = ctx.phone.deepLinks

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val uri = a.str("uri", max = 2000)?.trim()
        val action = a.str("action")?.trim()
        val pkg = a.str("package")?.trim()
        LinkPolicy.check(action, uri, pkg)?.let { return fail("invalid_link", it) }
        if (action == null && (uri to pkg) !in ctx.allowedLinks) {
            return fail("invalid_link", Feedback["link_not_listed"])
        }
        // After changing the page, the payment declaration that was rejected before is not this time.
        ctx.refusedPay = null
        val r = ctx.action(ctx.phone.screen.openLink(action, uri, pkg))
        if (r.content["ok"] != JsonPrimitive(true)) return r
        ctx.appOpened = true
        val s = ctx.session.peek()
        val pay = s?.let { IrreversibleDetector.paymentPage(it) }
        val hints = listOfNotNull((r.content["hint"] as? JsonPrimitive)?.content)
        return ToolExecution(JsonObject(r.content.filterKeys { it != "hint" } + buildMap {
            put("currentApp", s?.packageName?.let(::JsonPrimitive) ?: JsonNull)
            if (pay != null) put("paymentPage", JsonPrimitive(true))
            if (hints.isNotEmpty()) put("hint", JsonPrimitive(hints.joinToString(" ")))
        }), changed = r.changed)
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.argStr("action") ?: o.argStr("uri")
}
