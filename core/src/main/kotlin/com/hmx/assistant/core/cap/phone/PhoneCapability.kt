package com.hmx.assistant.core.cap.phone

import com.hmx.assistant.core.capability.Capability
import com.hmx.assistant.core.capability.CapabilityKey
import com.hmx.assistant.core.capability.CapabilityStatus
import com.hmx.assistant.core.capability.Paced
import com.hmx.assistant.core.screen.uistate.DwellStop
import com.hmx.assistant.core.screen.uistate.IdleScroll
import com.hmx.assistant.core.screen.uistate.PlacePace
import com.hmx.assistant.core.screen.uistate.dwellStopped
import com.hmx.assistant.core.capability.PromptEnv
import com.hmx.assistant.core.screen.uistate.Surface
import com.hmx.assistant.core.screen.observation.Look
import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.screen.uistate.ScreenPort
import com.hmx.assistant.core.tool.AgentTool
import com.hmx.assistant.core.tool.ArgError
import com.hmx.assistant.core.tool.PACKAGE_NAME_RE
import com.hmx.assistant.core.tool.ToolContext
import com.hmx.assistant.core.tool.Verb
import com.hmx.assistant.core.screen.uistate.EffectKind
import com.hmx.assistant.core.screen.uistate.ScreenSnapshot
import com.hmx.assistant.core.screen.uistate.sessions
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Mobile phone: A set of screen tools for mobile phones, open App and links.
 * [pacing] is the rhythm of step-by-step operations in App (see [AppPacing]): make up for the pause before changing the screen action, limiting the browsing speed App There is an upper limit on the number of screens;
 * [appTempo] Give the actual rhythm of this App according to the package name ([AppTempo]), what [appCapped] says App Limit the browsing speed (screen count, upper limit);
 * [idle] gave Shi Xin a pause on the screen and scrolled a few times (see [IdleScroll]).
 */
internal class PhoneCapability(
    val screen: ScreenPort,
    /** The speed-up switch deepLinks: provides tools for opening links. */
    val deepLinks: Boolean,
    pacing: AppPacing = AppPacing.Off,
    appTempo: (String) -> AppTempo = { AppTempo.NORMAL },
    appCapped: (String) -> Boolean = { false },
    idle: IdleScroll? = null,
    val smsLogin: com.hmx.assistant.core.cap.phone.sms.SmsLoginPort? = null,
) : Capability {
    val dwell = AppDwell(pacing, appTempo, appCapped, idle)

    override val id = PHONE
    private val tools = PhoneGroup.tools

    override val folds = true

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = tools

    override val family = PHONE_FAMILY

    override val surface = Surface(PHONE_FAMILY, screen, declaredTarget = { app ->
        if (!PACKAGE_NAME_RE.matches(app)) throw ArgError("app", "must be an Android package name")
        app
    }, targetNote = "the exact package name of the app")

    /**
     * The mobile phone group follows the tools that open and list App; the mobile phone group is not given when it is stored.
     * The rules for application access are only followed when the user has disabled App (or the settings cannot be read): when the list is empty, the mobile tool will not be rejected because of it, and the model does not need this section.
     */
    override fun sections(env: PromptEnv): List<String> {
        if (!env.isOpen(id) || tools.none { it.verb in SECTION_VERBS && it.name in env.offered }) return emptyList()
        val access = screen.appAccess.current()
        return listOfNotNull(
            env.gate(Prompts.capability(PHONE)),
            Prompts.capability(APP_ACCESS).takeIf { !access.available || access.blocked.isNotEmpty() },
        )
    }

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
        dwell.onIdleScroll = { ctx.sessions[id]?.movedByMax() }
    }

    /** The user replied: The number of screens for App that limits browsing speed will be recalculated (the user agreed and continued to browse). */
    override fun onUserAnswered(ctx: ToolContext) = dwell.userAnswered()

    /** After the external actions in App are completed, this App will no longer have an upper limit on the number of screens (batch contact and delivery will be done until App reaches your upper limit). */
    override fun onOutwardEnd(ctx: ToolContext, site: String, done: Boolean) = dwell.outwardEnd(site, done)

    /**
     * Before changing the screen, press the rhythm in App to stop: which App you are at now, and the number of words on this screen are calculated according to the screen the model recently read.
     * In App, screen changing actions (click, slide, return, key press, gesture) will not be performed when the maximum number of screens is reached in App, which limits the browsing speed, and will report page_limit; typing, clearing, scrolling,
     * Turning the scroll wheel, opening other App and external actions are not blocked. When the next action is not performed according to the position on the screen (return, press the button, scroll according to the direction), you can roll lightly a few times while staying.
     */
    override suspend fun beforeWrite(ctx: ToolContext, verb: Verb?, outward: Boolean): Paced {
        if (!dwell.paced) return Paced.NONE
        val shown = ctx.sessions[id]?.lastSnapshot
        return try {
            val d = dwell.before(shown?.packageName, shown?.let(::textChars) ?: 0, gate = !outward && verb in BROWSES,
                port = screen.takeIf { verb in IDLE_BEFORE })
            Paced(d.waitMs, d.idleScrolls)
        } catch (e: DwellStop) {
            Paced(stop = dwellStopped(e))
        }
    }

    /** The action is completed: the interface has changed drastically or App has been changed to a new screen (scrolling down to read the remaining content on the same page does not count as the number of screens entered). */
    override fun afterWrite(ctx: ToolContext, verb: Verb?, result: JsonObject) {
        if (!dwell.paced) return
        val effect = result["effect"] as? JsonObject
        val kind = EffectKind.of((effect?.get("kind") as? JsonPrimitive)?.contentOrNull)
        val newScreen = kind == EffectKind.Done || kind == EffectKind.PlaceChanged
        val app = (effect?.get("to") as? JsonPrimitive)?.contentOrNull ?: ctx.sessions[id]?.lastSnapshot?.packageName
        dwell.after(app, newScreen, counts = verb != Verb.Scroll)
    }

    /** Take another look: the interface status of App on the phone at this moment. */
    override suspend fun freshLook(ctx: ToolContext, withImage: Boolean): Look? = ctx.sessions[id]?.freshLook(withImage)

    /** After opening App, stare at the late opening screen advertisement in the background (see [SplashAdSkipper.watch]); replace it when opening App again. */
    var splashWatch: kotlinx.coroutines.Job? = null

    /** The system command fails several times in a row; it is cleared once it succeeds. */
    var commandFailures = 0

    /** This task has reminded the system command to change back to a special tool: commands to do those types of things later will not be executed. */
    var commandSteered = false

    companion object {
        val KEY = CapabilityKey<PhoneCapability>(PHONE)
        private val SECTION_VERBS = setOf(Verb.LaunchApp, Verb.ListApps)

        /** The section to which access rules apply (capabilities/app-access.md). */
        private const val APP_ACCESS = "app-access"

        /** The action of changing screens in App: The maximum number of screens in App is limited by the browsing speed. */
        private val BROWSES = setOf(Verb.Tap, Verb.Swipe, Verb.Back, Verb.PressKey, Verb.PhoneGesture)

        /** Actions that do not follow the position on the screen: rolling a few times during the previous stop will not cause it to deviate. */
        private val IDLE_BEFORE = setOf(Verb.Back, Verb.PressKey, Verb.Scroll)

        /** The number of words displayed on one screen (words in the input box and prompts are not counted). */
        internal fun textChars(s: ScreenSnapshot): Int =
            s.elements.filter { !it.editable && !it.hint }.sumOf { it.name.codePointCount(0, it.name.length) }

        /** All the tools a mobile phone set might offer. */
        fun tools(): List<AgentTool> = PhoneGroup.tools
    }
}

/** Mobile phone capabilities for this task. */
internal val ToolContext.phone: PhoneCapability get() = this[PhoneCapability.KEY]!!
