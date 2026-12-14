package com.hmx.assistant.core.cap.phone

import com.hmx.assistant.core.tool.Entry
import com.hmx.assistant.core.screen.observation.ObsKind
import com.hmx.assistant.core.screen.observation.Observation
import com.hmx.assistant.core.prompt.Feedback
import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.tool.ArgError
import com.hmx.assistant.core.tool.Args
import com.hmx.assistant.core.tool.EvidenceLog
import com.hmx.assistant.core.tool.Risk
import com.hmx.assistant.core.tool.ToolContext
import com.hmx.assistant.core.tool.ToolDef
import com.hmx.assistant.core.tool.ToolExecution
import com.hmx.assistant.core.tool.Verb
import com.hmx.assistant.core.tool.argStr
import com.hmx.assistant.core.tool.bool
import com.hmx.assistant.core.tool.int
import com.hmx.assistant.core.tool.fail
import com.hmx.assistant.core.tool.failCode
import com.hmx.assistant.core.tool.ok
import com.hmx.assistant.core.tool.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import com.hmx.assistant.core.tool.LinkPolicy
import com.hmx.assistant.core.screen.uistate.ActionResult
import com.hmx.assistant.core.screen.uistate.sessions
import com.hmx.assistant.core.screen.uistate.APP_IN_USE_BY_OTHER_TASK
import com.hmx.assistant.core.screen.uistate.AppWait
import com.hmx.assistant.core.screen.uistate.action
import com.hmx.assistant.core.screen.uistate.session

/** Listing and opening App: on the phone will always work on the phone. */
internal object ListApps : PhoneTool {
    override val verb = Verb.ListApps
    override val label = "查看已装的 App"
    override val risk = Risk.Read
    override val entry = Entry.Alone
    override val def = ToolDef("phone_list_apps", Prompts.tool("phone_list_apps"))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val apps = ctx.phone.screen.listApps()
        // It is also installed in another user copy such as clones and work materials: each copy has a separate item and brings the user used to open it.
        val copies = ctx.phone.screen.appCopies().groupBy { it.packageName }
        val access = ctx.phone.screen.appAccess.current()
        return ok {
            put("apps", JsonArray(apps.flatMap { (p, l) ->
                listOf(buildJsonObject {
                    put("package", p); put("label", l)
                    // false is the default state and is not written repeatedly for each App; this result will remain in the history of each subsequent step.
                    if (p in access.blocked) put("blocked", true)
                    if (p in access.shareAllowed) put("screenShareAllowed", true)
                }) +
                    copies[p].orEmpty().map { c -> buildJsonObject { put("package", p); put("label", c.label(l)); put("user", c.userId) } }
            }))
        }
    }

    /** The listed names of App are not used as evidence alone, but are written down for later use when opening App (the names of the other copies are not recorded, so as not to cover up the original ones). */
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (r.content["ok"] != JsonPrimitive(true)) return emptyList()
        (r.content["apps"] as? JsonArray)?.forEach { a ->
            val o2 = a as? JsonObject ?: return@forEach
            if ("user" in o2) return@forEach
            val p = (o2["package"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
            (o2["label"] as? JsonPrimitive)?.contentOrNull?.let { log.appLabels[p] = it }
        }
        return emptyList()
    }
}

internal object LaunchApp : PhoneTool {
    override val verb = Verb.LaunchApp
    override val batchable = true
    override val routable = true
    override val label = "打开 App"
    override val risk = Risk.Write
    override val entry = Entry.Opens
    override val showsScreenAfter = true
    override val logged = true
    override val def = ToolDef("phone_launch_app", Prompts.tool("phone_launch_app"),
        mapOf(
            "name" to str("The app's name as the user said it or as its phone_list_apps label shows, e.g. Instagram."),
            "package" to str("Exact package from phone_list_apps, e.g. com.example.app. Leave out when you pass name."),
            "cold" to bool("Restart the app first (default false)."),
            "user" to int("Only to open another copy of the app (a clone or work-profile copy): the user value of that copy's phone_list_apps entry. Leave out for the main app.", min = 0, max = MAX_USER),
            "wait" to int("Only when another task is using this app: seconds to wait for it to be free, then open it (at most $MAX_WAIT_S). Leave out to get the in-use result at once.", min = 1, max = MAX_WAIT_S),
        ))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val name = a.str("name", max = 100)?.trim()?.ifEmpty { null }
        val packageArg = a.str("package")?.trim()?.ifEmpty { null }
        if (name == null && packageArg == null) {
            throw ArgError("name", "give the app's name, or its exact package from phone_list_apps")
        }
        var resolved: AppLookup.Match? = null
        val p = if (packageArg != null) {
            if (!LinkPolicy.PACKAGE.matches(packageArg)) throw ArgError("package", "must be an Android package name")
            // A name that points at another installed app is a contradiction the model must see, not a coin flip.
            if (name != null) when (val r = AppLookup.resolve(name, ctx.phone.screen.listApps())) {
                is AppLookup.Result.Found ->
                    if (!r.match.packageName.equals(packageArg, ignoreCase = true)) {
                        throw ArgError("name", "「$name」 is ${r.match.packageName}, not $packageArg: pass name or package, not both")
                    } else resolved = r.match
                else -> Unit
            }
            packageArg
        } else {
            when (val r = AppLookup.resolve(name!!, ctx.phone.screen.listApps())) {
                is AppLookup.Result.Found -> { resolved = r.match; r.match.packageName }
                is AppLookup.Result.Ambiguous -> return fail(APP_AMBIGUOUS, Feedback.format("failure.app_ambiguous",
                    "name" to name,
                    "candidates" to r.candidates.joinToString("; ") { "「${it.label}」 ${it.packageName}" } +
                        if (r.total > r.candidates.size) " (and ${r.total - r.candidates.size} more)" else ""))
                is AppLookup.Result.None -> return fail(APP_NAME_NOT_FOUND, Feedback.format("failure.app_name_not_found",
                    "name" to name,
                    "closest" to if (r.closest.isEmpty()) "No installed name is close to it."
                    else "Installed names near it: " + r.closest.joinToString("; ") { "「${it.label}」 ${it.packageName}" } + "."))
            }
        }
        val user = a.int("user", 0, MAX_USER)
        val cold = a.bool("cold", false)
        val wait = a.int("wait", 1, MAX_WAIT_S)
        // Only open the ones listed: those that are not available for another user (private space, other people's users, not installed) will not be touched.
        if (user != null && ctx.phone.screen.appCopies().none { it.packageName == p && it.userId == user }) {
            return ctx.action(ActionResult.Failed(COPY_NOT_FOUND))
        }
        // Changed App, the payment declaration that was rejected before is not this time.
        ctx.refusedPay = null
        suspend fun open() = if (user != null) ctx.phone.screen.openAppCopy(p, user, cold) else ctx.phone.screen.openApp(p, cold)
        var opened = open()
        // Other tasks are in use, the model is required, wait: wait for it to be released and open it again; wait for each other (no one can wait), wait until the time limit is still occupied, tell the truth
        if (wait != null && opened is ActionResult.Failed && opened.reason == APP_IN_USE_BY_OTHER_TASK) {
            when (ctx.phone.screen.awaitAppFree(p, user, wait * 1_000L)) {
                AppWait.Free -> opened = open()
                AppWait.WouldDeadlock -> return failCode(WAIT_WOULD_DEADLOCK)
                AppWait.TimedOut -> return failCode(WAIT_TIMED_OUT)
                AppWait.Unsupported -> Unit
            }
        }
        val r = ctx.action(opened)
        if (r.content["ok"] != JsonPrimitive(true)) return r
        ctx.appOpened = true
        val byName = resolved?.let { m ->
            r.with(content = JsonObject(r.content + ("resolved" to buildJsonObject {
                put("name", name!!); put("package", m.packageName); put("label", m.label)
                if (!m.exact) put("approximate", true)
            })))
        } ?: r
        return unreadable(ctx, p, skipSplashAd(ctx, p, opened, byName))
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) =
        launchedPackage(o, r)?.let { p -> (o["user"] as? JsonPrimitive)?.contentOrNull?.let { "$p (user $it)" } ?: p }

    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (r.content["ok"] != JsonPrimitive(true)) return emptyList()
        val p = launchedPackage(o, r) ?: return emptyList()
        val label = launchedLabel(r) ?: log.appLabels[p]
        val copy = (o["user"] as? JsonPrimitive)?.contentOrNull?.let { "(另一份,用户 $it)" }.orEmpty()
        return listOf(Observation(ObsKind.Fact, "$name 打开了 $p$copy" + (label?.let { "(App 名字「$it」)" } ?: ""), source = PHONE))
    }

    /** What was opened: the package argument, or the package a name resolved to (the result then carries `resolved`). */
    private fun launchedPackage(o: JsonObject, r: ToolExecution): String? =
        o.argStr("package") ?: (r.content["resolved"] as? JsonObject)?.get("package")?.jsonPrimitive?.contentOrNull

    private fun launchedLabel(r: ToolExecution): String? =
        (r.content["resolved"] as? JsonObject)?.get("label")?.jsonPrimitive?.contentOrNull

    /** The upper limit of Android user numbers (within UserHandle.PER_USER_RANGE). */
    private const val MAX_USER = 99_999
    /** Wait for other tasks to be released App Wait a few seconds at most: it is better to do other things first, or tell the user. */
    const val MAX_WAIT_S = 180
    const val COPY_NOT_FOUND = "copy_not_found"
    const val APP_AMBIGUOUS = "app_ambiguous"
    const val APP_NAME_NOT_FOUND = "app_name_not_found"
    const val WAIT_WOULD_DEADLOCK = "app_wait_would_deadlock"
    const val WAIT_TIMED_OUT = "app_wait_timed_out"
}

/**
 * When the task ends, this App should be kept or turned off. Keep it by default (put it back in the background, stay on the page you finished, and use it next time), and turn off the sound when it ends;
 * Use it to mark when the user wants it to continue playing, or when it is finished and closed (temporary login type). Just write it down, nothing is moving at this moment; mark the same App again and the last time shall prevail.
 */
internal object AppAfterTask : PhoneTool {
    override val verb = Verb.AppAfterTask
    override val label = "定下 App 做完后留着还是关掉"
    override val risk = Risk.Write
    override val logged = true
    override val def = ToolDef("phone_app_after_task", Prompts.tool("phone_app_after_task"),
        mapOf(
            "package" to str("Exact package name of the app, e.g. com.example.app."),
            "action" to str("keep: leave it running in the background after the task (even if it is playing sound). close: close it when the task ends.", listOf(KEEP, CLOSE)),
            "reason" to str("Why, in a few words (e.g. the user wants the music to keep playing; a one-time sign-in)."),
            "user" to int("Only for another copy of the app (a clone or work-profile copy): the user value of that copy's phone_list_apps entry. Leave out for the main app.", min = 0, max = MAX_USER),
        ),
        listOf("package", "action", "reason"))

    /** Just note it down, don't switch the screen you are working on. */
    override fun aimAt(o: JsonObject): String? = null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val p = a.str("package")!!
        if (!LinkPolicy.PACKAGE.matches(p)) throw ArgError("package", "must be an Android package name")
        val action = a.str("action")!!
        if (action != KEEP && action != CLOSE) throw ArgError("action", "must be keep or close")
        val reason = a.str("reason", max = 200)!!.trim()
        val user = a.int("user", 0, MAX_USER)
        val marks = ctx.phone.screen.afterTask ?: return failCode(AFTER_TASK_UNAVAILABLE)
        val previous = marks.mark(p, user, action == KEEP, reason)
        return ok {
            put("package", p)
            user?.let { put("user", it) }
            put("action", action)
            previous?.takeIf { it.keep != (action == KEEP) }?.let { put("replaces", if (it.keep) KEEP else CLOSE) }
            put("hint", Feedback[if (action == KEEP) "after_task.keep" else "after_task.close"])
        }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) =
        listOfNotNull(o.argStr("package"), o.argStr("action")).joinToString(" ").ifEmpty { null }

    const val KEEP = "keep"
    const val CLOSE = "close"
    const val AFTER_TASK_UNAVAILABLE = "after_task_unavailable"
    private const val MAX_USER = 99_999
}

/**
 * Share a piece of text with a App(ACTION_SEND text/plain), open its sharing page on the screen of MAX: the recipient and sender click on that page,
 * Nothing is emitted here. When you can't type words into an interface that you can't read, share the words and bring them in.
 */
internal object ShareText : PhoneTool {
    override val verb = Verb.ShareText
    override val label = "分享文字到 App"
    override val risk = Risk.Write
    override val showsScreenAfter = true
    override val logged = true
    override val def = ToolDef("phone_share_text", Prompts.tool("phone_share_text"),
        mapOf(
            "package" to str("Exact package name of the app to share the text to, e.g. com.example.app."),
            "text" to buildJsonObject { put("type", "string"); put("description", "The text to share, 1-10000 characters."); put("minLength", 1); put("maxLength", 10000) },
            "reason" to str("Optional: why you share it, e.g. the message the user asked to send to a contact."),
        ),
        listOf("package", "text"))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val p = a.str("package")!!
        if (!LinkPolicy.PACKAGE.matches(p)) throw ArgError("package", "must be an Android package name")
        val text = a.str("text", max = 10000)!!
        // Changed App, the payment declaration that was rejected before is not this time.
        ctx.refusedPay = null
        val r = ctx.action(ctx.phone.screen.shareText(p, text))
        if (r.content["ok"] != JsonPrimitive(true)) return r
        ctx.appOpened = true
        // When the system first asks which one to use (two copies are installed and there is more than one sharing page), the prompt already tells you how to choose; when you get to the sharing page, you can talk about the next step.
        val opened = if (r.content["chooser"] != null) r else withHint(r, Feedback["share.opened"])
        return unreadable(ctx, p, opened)
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.argStr("package")

    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (r.content["ok"] != JsonPrimitive(true)) return emptyList()
        return listOfNotNull(o.argStr("package")?.let { p ->
            Observation(ObsKind.Fact, "$name 打开了 $p 的分享页(还没发出)" + (log.appLabels[p]?.let { "(App 名字「$it」)" } ?: ""), source = PHONE)
        })
    }
}

private fun withHint(r: ToolExecution, hint: String): ToolExecution {
    val all = listOfNotNull((r.content["hint"] as? JsonPrimitive)?.content, hint).joinToString(" ")
    return ToolExecution(JsonObject(r.content + ("hint" to JsonPrimitive(all))), changed = r.changed)
}

/**
 * After opening, click on the opening screen advertisement first (see [SplashAdSkipper]), and write a few points in the result. What the model gets is the page after the advertisement.
 * The system does not move when asking which one to open, when it is opened on the user's home screen, or when it is covered by other windows.
 */
private suspend fun skipSplashAd(ctx: ToolContext, p: String, opened: ActionResult, r: ToolExecution): ToolExecution {
    val ok = opened as? ActionResult.Ok ?: return r
    if (ok.chooser != null || ok.opened != null || ok.coveredBy != null) return r
    val tapped = SplashAdSkipper.run(ctx.phone.screen, p).tapped
    // The ads that come late (will not be played until after the homepage comes out) are handed over to the backend to keep an eye on; when they are clicked, the screen in the model’s hand is marked as outdated.
    ctx.phone.splashWatch?.cancel()
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.currentCoroutineContext().minusKey(kotlinx.coroutines.Job) + kotlinx.coroutines.SupervisorJob())
    ctx.phone.splashWatch = SplashAdSkipper.watch(scope, ctx.phone.screen, p) { ctx.sessions[ctx.phone.id]?.movedByMax() }
    if (tapped.isEmpty()) return r
    return ToolExecution(JsonObject(r.content + ("splashAdSkipped" to JsonPrimitive(tapped.size))), changed = r.changed)
}

/** When you get to the front desk, you can't see the window (security window, startup screen...): tell the truth, lest the model thinks it is not open and starts it again. */
private suspend fun unreadable(ctx: ToolContext, p: String, r: ToolExecution): ToolExecution {
    val s = ctx.session.peek()
    if (s?.unreadableApp != p || s.elements.any { it.meaningful }) return r
    return withHint(ToolExecution(JsonObject(r.content + ("readable" to JsonPrimitive(false))), changed = r.changed), Feedback.format("unreadable_window", "app" to p))
}
