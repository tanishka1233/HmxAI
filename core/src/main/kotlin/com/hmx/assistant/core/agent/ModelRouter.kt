package com.hmx.assistant.core.agent

import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.tool.Verb

/** Look at the previous step when deciding which model to use next. */
data class StepContext(
    val step: Int,
    val lastOk: Boolean,
    val lastHadGuard: Boolean,
    /** The screen remains unchanged after the previous step; screen reading without time reporting is null. */
    val lastChanged: Boolean?,
    /** Playback return, batch stop, verification return, takeover or recovery after questioning. */
    val lastWasRecovery: Boolean,
    val sameAppAsLast: Boolean,
    /** There are screenshots in the context to be sent; lightweight models without pictures cannot be accepted. */
    val hasImages: Boolean = false,
    /** After the previous model reply, the user said something again (interjected): To re-understand the goal, this step is for the main model. */
    val userSpoke: Boolean = false,
)

/**
 * Division of labor for the experimental switch lightSteps: simple steps are given to the lightweight model, and the rest are given to the main model.
 * When the lightweight model is not configured and does not support tool calls, the main model is always used. If there is an error in one step, a guard prompts, or the screen does not change, the next [TROUBLE_STEPS] step will force the master model.
 * The step where the user just interrupted ([StepContext.userSpoke]) is also given to the main model.
 *
 * The lightweight side continues to use multi-level backup (Light Waterfall Chain): when the current lightweight model is unavailable, it switches to the next one in sequence, and only returns to the main model when all are used up.
 * Both the main model and the lightweight model can be model groups ([ModelPool]); [pick] returns the pool itself. The pool will be selected by member, and members will be replaced if it fails.
 */
class ModelRouter(
    private val main: ChatModel,
    private val light: ChatModel?,
    private val fallbacks: List<ChatModel> = emptyList(),
) {
    private val mainPool: ModelPool = main.asPool()
    /** Lightweight side backup chain; each level may be a single model or a group of models. */
    private val lightChain: List<ChatModel> = listOfNotNull(light) + fallbacks
    private val lightPools: List<ModelPool> = lightChain.map { it.asPool() }
    private var lightIndex = 0
    private var forcedMain = 0
    private var disabled = false

    /** The currently active lightweight model (possibly a group). */
    val currentLight: ChatModel? get() = lightChain.getOrNull(lightIndex)
    private val currentPool: ModelPool? get() = lightPools.getOrNull(lightIndex)

    /** Whether the lightweight model can receive mobile phone steps; if not, lightSteps will not take effect. As long as there is one member in the group who supports the tool, filter by need for each step. */
    val active: Boolean get() = !disabled && currentPool?.members?.any { it.model.capabilities.toolCalls } == true

    /**
     * The lightweight model has an error that makes retrying useless (Key, quota, model name, and request incorrect):
     * If there is a backup lightweight model, switch to the next backup; otherwise, use the main model for the rest.
     */
    fun disable() {
        if (!switchToNextLight()) {
            disabled = true
        }
    }

    /** Try to switch to the next lightweight backup model. If successful, true will be returned. If there is no more backup, false will be returned. */
    fun switchToNextLight(): Boolean {
        if (lightIndex + 1 < lightChain.size) {
            lightIndex++
            return true
        }
        disabled = true
        return false
    }

    fun pick(ctx: StepContext): ChatModel {
        if (!ctx.lastOk || ctx.lastHadGuard || ctx.lastChanged == false) noteTrouble()
        if (forcedMain > 0) {
            forcedMain--
            return main
        }
        val l = currentLight?.takeIf { active } ?: return main
        val simple = ctx.step > 1 && !ctx.lastWasRecovery && !ctx.userSpoke && ctx.sameAppAsLast && (!ctx.hasImages || l.capabilities.vision)
        return if (simple) l else main
    }

    /** A situation occurred (including lightweight model call failure, reply was redirected to the main model): After [TROUBLE_STEPS], use the main model. */
    fun noteTrouble() { forcedMain = TROUBLE_STEPS }

    /** Is this model a member of the lightweight side (including backup) (not equal by object: it must be recognized even if members are changed in the group); the lightweight pool itself also counts. */
    fun isLight(m: ChatModel): Boolean = lightChain.any { it === m } || lightPools.any { it.owns(m) }

    /** Which model group this member belongs to; single model is null. Also counts when the group itself is passed in as a member. */
    fun groupOf(m: ChatModel): String? {
        val pool = if (isLight(m)) {
            lightChain.firstOrNull { it === m }?.asPool() ?: lightPools.firstOrNull { it.owns(m) }
        } else {
            mainPool.takeIf { it === m || it.owns(m) }
        }
        return pool?.groupName
    }

    companion object {
        const val TROUBLE_STEPS = 2
        /** The lightweight model does not execute these calls (and do_steps when they are given. This step is changed to the main model: abandon, confirm, take over, challenge, sandbox commands, and root commands are all determined by the main model. */
        private val MAIN_ONLY_VERBS = setOf(Verb.EndNotDone, Verb.RequestConfirmation, Verb.HandToUser, Verb.AskUser, Verb.HandleObstacle,
            Verb.PhoneRun, Verb.Collect, Verb.PhoneFind, Verb.PhoneDialog, Verb.PhoneGesture, Verb.PhoneCommand,
            // Running as root is the command written by the model. Like phone_system_command, only the main model can write the command.
            Verb.RootCommand) +
            // The commands written by the model are run in the sandbox: only the main model is allowed to write
            setOf(Verb.RunCommand, Verb.RunBundledScript, Verb.ReadFile, Verb.WriteFile, Verb.SearchFiles, Verb.ShareFile, Verb.ViewImage, Verb.ListFolderFiles)
        /** Calls that can only be given by the main model ([name] is the tool name, [verb] is the action it does). */
        fun mainOnly(name: String, verb: Verb?): Boolean = name == DO_STEPS_TOOL || verb in MAIN_ONLY_VERBS

        /** The step after these actions counts as recovery (waiting for the user). */
        internal val RECOVERY_VERBS = setOf(Verb.HandToUser, Verb.AskUser, Verb.RequestConfirmation)
        /** These actions will change the frontend App or web page (open URL, change tab); the subsequent steps are not considered the same place. */
        internal val APP_SWITCH_VERBS = setOf(Verb.LaunchApp, Verb.OpenLink, Verb.ShareText, Verb.ShowAlarms, Verb.AddCalendarEvent, Verb.Navigate, Verb.Tabs)
    }
}

/** AgentLoop Use: write down the situation of each step and spell out [StepContext] for the next step. */
internal class StepTrack {
    private var ok = true
    private var guard = false
    private var changed: Boolean? = null
    private var recovery = false
    private var app: String? = null
    private var appBefore: String? = null
    private var switched = false

    fun context(step: Int, hasImages: Boolean) =
        StepContext(step, ok, guard, changed, recovery, !switched && app != null && app == appBefore, hasImages)

    /** [app] is null, which means that the result of this step is not reported to the front desk App, and the previous one is used. */
    /** Just recovered from the situation of playback return and batch stop: the next step is to follow the recovery steps. Called after [after]. */
    fun markRecovery() { recovery = true }

    fun after(verb: Verb?, ok: Boolean, guard: Boolean, changed: Boolean?, recovery: Boolean, app: String?) {
        this.ok = ok
        this.guard = guard
        this.changed = changed
        this.recovery = recovery || verb in ModelRouter.RECOVERY_VERBS
        appBefore = this.app
        if (app != null) this.app = app
        switched = verb in ModelRouter.APP_SWITCH_VERBS
    }
}
