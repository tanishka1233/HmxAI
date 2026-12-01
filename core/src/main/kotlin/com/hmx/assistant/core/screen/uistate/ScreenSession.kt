package com.hmx.assistant.core.screen.uistate

import com.hmx.assistant.core.tool.ToolDispatcher
import com.hmx.assistant.core.screen.visual.FrameDiff
import com.hmx.assistant.core.screen.visual.FrameGrid
import com.hmx.assistant.core.screen.visual.Recall
import com.hmx.assistant.core.screen.visual.Shots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt
import com.hmx.assistant.core.screen.vision.LocateRegistry
import com.hmx.assistant.core.screen.vision.Locator
import com.hmx.assistant.core.screen.vision.VisionService
import com.hmx.assistant.core.screen.observation.InputHints
import com.hmx.assistant.core.screen.observation.Look
import com.hmx.assistant.core.screen.observation.ObsKind
import com.hmx.assistant.core.screen.observation.Observation
import com.hmx.assistant.core.screen.observation.Place
import com.hmx.assistant.core.screen.observation.Trust
import com.hmx.assistant.core.prompt.Feedback
import com.hmx.assistant.core.tool.HINT_PROTECTED
import com.hmx.assistant.core.tool.HINT_DISPLAY_CAPTURE
import com.hmx.assistant.core.tool.MAX_READ_CHARS
import com.hmx.assistant.core.tool.NOTE_CHANGED_DURING_READ
import com.hmx.assistant.core.tool.ToolExecution
import com.hmx.assistant.core.tool.Verb
import com.hmx.assistant.core.tool.okObj
import com.hmx.assistant.core.net.UrlHost

internal const val MAX_ELEMENTS = 200
/** The maximum number of differences can be picked up after a full screen. */
private const val MAX_CHAIN_DIFFS = 5
/** The upper limit of the stability of the interface after writing operations and before reading the screen. */
private const val INLINE_SETTLE_MS = 1500L
/** OCR is a screen reading supplement and cannot block the next model call indefinitely. */
private const val OCR_WAIT_MS = 2000L
/** When the tree is not enough, the text on the screen is the main material: wait a while (the port needs to wait for the screen to stop before recognizing it). */
private const val OCR_WAIT_POOR_MS = 5000L
/** For irreversible determination, you need to find the element according to the screen reading that ref belongs to, and keep the most recent times. */
private const val RECENT_SNAPSHOTS = 8
/** Remember how many snapshotId have been issued. */
private const val ISSUED_MEMORY = 256
/** In the result, the sentence "The limit has been reached" can only be left as long as this. */
private const val LIMIT_TEXT_MAX = 120
/** When you read an empty tree at one time, waiting for so long and then rereading it again: the window has just been cut away, is being redrawn, or has not yet spit out the node, will make the screen temporarily empty. */
private const val BLANK_RETRY_MS = 300L

/** find_visually Find a point: what you are looking for, the original text given, the words seen by the visual model; all of them must be looked at for irreversible determination. [unverified]: Just by looking at pictures, without supporting evidence. */
internal class Located(val target: String, val text: String?, val seen: String?, val unverified: Boolean = false)

/**
 * The screen reading status of a screen: stable number, the screen and difference chain recently obtained by the model, the last few screen readings, and the points found by looking at the picture. One copy per screen,
 * Only use your own set of screen tools; the screen number is shared with the review screens ([shots]).
 */
internal class ScreenSession(
    val surface: Surface,
    stableRefs: Boolean,
    private val visionEnabled: Boolean,
    private val recordFrames: Boolean,
    /** The interface text that was last read (shared by several screens); if it is the same as it is read after the action, it will not be remembered again. */
    private val lastRead: () -> String?,
    val shots: Shots,
    vision: VisionService? = null,
    private val adaptiveVision: Boolean = false,
) {
    /** Mobile model results are not truncated by the number of elements; the web page still uses its own output budget. */
    private val modelElementsLimit get() = if (surface.id == "phone") Int.MAX_VALUE else MAX_ELEMENTS
    val screen: ScreenPort get() = surface.screen
    private var textOnlyDepth = 0

    /** The composite phone command only leaves text and status inside, and the model will request the picture when needed. */
    suspend fun <T> textOnly(block: suspend () -> T): T {
        textOnlyDepth++
        try { return block() } finally { textOnlyDepth-- }
    }

    val stabilizer = if (stableRefs) RefStabilizer(surface.family.snapshotPrefix) else null
    /** The last screen the model got (observe or screen in the write operation result, base for the difference. */
    private var shown: ModelSnapshot? = null
    /** The snapshotId: difference between the most recent full screen and subsequent differences requires the entire chain to be understood. If one link is missing, the full screen will be issued. */
    private val chain = mutableListOf<String>()
    /** The screen reading snapshotId;null that is still visible to the model at this time means that the loop has not been told yet (all can be seen). */
    var visible: Set<String>? = null
    var lastSnapshot: ScreenSnapshot? = null
    val recentSnapshots = ArrayDeque<ScreenSnapshot>()
    val readAt = mutableMapOf<String, Long>()
    /** This screen has emitted snapshotId (longer than [RECENT_SNAPSHOTS]: the model may use a very early serial number). */
    private val issued = object : LinkedHashMap<String, Unit>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) = size > ISSUED_MEMORY
    }

    /** find_visually The point found on this screen (@vN); cleared after any writing operation on this screen. */
    val located = LocateRegistry()
    val locatedInfo = mutableMapOf<String, Located>()
    /** After the last write operation, I saw describe:. The coordinates clicked during this period are treated as points obtained from the picture. */
    var described = false
    val locator = vision?.let { Locator(screen, it, located, surface.family) }

    fun clearLocated() { located.clear(); locatedInfo.clear(); described = false }

    private var accessRevision = screen.appAccess.current().revision

    suspend fun checkAppAccess(current: Boolean = true) {
        val state = screen.appAccess.current()
        if (state.revision != accessRevision) {
            clearLocated()
            clearPrimed()
            lastSnapshot = null
            recentSnapshots.clear()
            readAt.clear()
            shown = null
            chain.clear()
            stale = true
            accessRevision = state.revision
        }
        if (current) screen.checkAppAccess()
    }

    /** This snapshotId (read the screen, or find the point by looking at the picture) is emitted by this screen. */
    fun owns(snapshotId: String): Boolean = snapshotId in issued || located.has(snapshotId)

    /** This screen has been read several times (reading of the registration number); when judging the effect, it will be known whether it has been read after the action. */
    var reads = 0
        private set

    /**
     * The most recent screen in the model's hand is out of date: the interface has changed after the action, and the screen after the action is not brought back in the results. It will be true until the next screen reading.
     */
    var stale = false
        private set

    /** MAX I moved this screen myself (scrolled a few times while staying): The position of the screen in the model's hand is no longer accurate and is marked as outdated. */
    fun movedByMax() { stale = true }

    /**
     * Read the screen and register the number. [internal]: It is not for the model to see (when searching for the target according to the description). It remains the same whether the screen in the model's hand has passed;
     * The screen with the port as it is is left as the "pre-action" that follows that action ([probe] use it and don't read it again).
     * When an empty tree is read once, it will wait for [BLANK_RETRY_MS] to read again, using the time when the content is read: the instantaneous failure to read should not be regarded as the screen is really empty.
     */
    suspend fun snapshot(internal: Boolean = false): ScreenSnapshot = screen.snapshot().let { first ->
        // If you read an empty tree once, wait and read it again. If it is empty twice, it will be handed over to the judgment. If the page cannot be read immediately, the whole screen should not be judged as unusable and the model should be forced to read the whole page as OCR.
        val second = if (blankTree(first)) {
            delay(BLANK_RETRY_MS)
            screenAttempt { screen.snapshot() }
        } else null
        (if (second != null && !blankTree(second)) second else first).let { p ->
            (stabilizer?.next(p)?.screen ?: p).also { primed = if (internal) it.snapshotId to p else null }
        }
    }.also {
        reads++
        if (!internal) stale = false
        lastSnapshot = it
        recentSnapshots.addLast(it)
        readAt[it.snapshotId] = System.currentTimeMillis()
        issued[it.snapshotId] = Unit
        while (recentSnapshots.size > RECENT_SNAPSHOTS) recentSnapshots.removeFirst().snapshotId.let { id -> readAt.remove(id) }
    }

    /** There is not a single element with a name in the tree on this screen: it has probably just been cut/redrawn/nodes have not been spit out yet. It is worth reading again. */
    private fun blankTree(s: ScreenSnapshot): Boolean {
        if (s.protected) return false
        // The window cannot be read (unreadableApp) and does not retry: that is a persistent state at the accessibility service or permission level. It is not that the node has not been spit out yet, and it cannot be read even if it is reread;
        // Treating this as a transient problem will cause you to wait for a reread every time this App is read.
        if (s.unreadableApp != null) return false
        if (!s.hasWindow) return false
        val named = s.elements.count { it.name.isNotBlank() }
        return s.elements.isEmpty() || (named == 0 && s.elements.size <= 1)
    }

    /** Now read the screen again without registering the number or changing the screen reading in the model's hand; if it cannot be read, it will be null. */
    suspend fun peek(): ScreenSnapshot? = screenAttempt { screen.peek() }

    suspend fun observe(withImage: Boolean, adaptiveImage: Boolean = false, recordFrame: Boolean = true): ToolExecution {
        val s = snapshot()
        val (tree, ocr, ocrStatus) = readTree(s)
        val imageReason = if (adaptiveImage && tree.poor) tree.reason else null
        val sendImage = withImage || imageReason != null
        stabilizer?.latest?.let { shown = it; chain.clear(); chain += it.snapshotId }
        val seen = interfaceRead(s, ocr.orEmpty())
        val (elements, hidden) = ScreenJson.elements(s, modelElementsLimit)
        val shotId = shots.next()
        val content = okObj {
            val w = s.web
            if (w == null) put("currentApp", s.packageName ?: s.unreadableApp)
            else { put("currentSite", UrlHost.of(w.url)); put("url", w.url); put("title", w.title); put("tabId", w.tabId) }
            w?.dialog?.let { put("dialog", dialogJson(it)) }
            put("snapshotId", s.snapshotId)
            put("screenshotId", shotId)
            imageReason?.let { put("imageReason", it) }
            quality(tree)?.let { put("treeQuality", it) }
            ocrStatus?.let { put("ocr", it) }
            put("screenChangedDuringRead", s.changedDuringRead)
            if (s.changedDuringRead) put("note", NOTE_CHANGED_DURING_READ)
            s.opened?.let { put("opened", openedJson(it)) }
            if (s.captureError != null) {
                put("captureError", s.captureError)
                put("hint", HINT_DISPLAY_CAPTURE)
            }
            else if (s.protected) { put("protected", true); put("hint", HINT_PROTECTED) }
            else if (unreadable(s) != null && ocr.isNullOrEmpty()) {
                put("readable", false)
                // The fact that the window is unreadable does not mean that the screen is unusable: when there are screenshots and visual positioning, it cannot be covered to Back or handed over to the user.
                put("hint", unreadableHint(s, tree, ocrStatus))
            }
            else if (s.packageName == null && s.elements.isEmpty() && !s.hasWindow) put("hint", Feedback[surface.family.emptyHint])
            else treeHint(tree, ocrStatus)?.let { put("hint", it) }
            put("viewport", buildJsonObject { put("width", s.width); put("height", s.height) })
            put("elements", elements)
            if (surface.id == "phone" && s.windows.isNotEmpty()) put("tree", UiTreeJson.windows(s))
            ocr?.let { put("visibleText", VisibleText.json(it)) }
            if (surface.id == "phone") ScreenMap.json(s, ocr.orEmpty())?.let { put("screenMap", it) }
            val omitted = s.web?.omitted ?: 0
            put("truncated", hidden > 0 || omitted > 0)
            if (omitted > 0) put("omitted", hidden + omitted)
        }
        // Frames that are protected or permanently black are not given to the visual model; the latter still retains readable controls for degradation operations.
        val png = if ((sendImage && textOnlyDepth == 0 || (recordFrames && recordFrame && textOnlyDepth == 0)) &&
            !s.protected && s.captureError == null) screen.screenshotPng() else null
        // Only the main model can view the pictures. The payment page and the ordinary page are processed according to the same rules.
        val kept = png?.takeIf { visionEnabled }
        shots.remember(Recall(shotId, shots.step, s.packageName, kept, observationText(s, ocr.orEmpty())))
        val image = png.takeIf { sendImage }
        return ToolExecution(content, image = image, frame = png, imageIds = listOfNotNull(image?.let { shotId }), observations = listOf(seen))
    }

    /**
     * The main model can view a frame of the screen at the moment (original image) and its screenshotId, registered for review. Same rules as screen reading:
     * The protected page will not be intercepted; there is no App on the screen, and null will be displayed if the page cannot be intercepted.
     */
    /** Local playback frame: does not rely on the model for viewing pictures, does not register the model screenshot number, and does not update the screen reading status. */
    suspend fun playbackFrame(): ByteArray? = kotlinx.coroutines.withTimeoutOrNull(1_000L) {
        if (!recordFrames || textOnlyDepth != 0) return@withTimeoutOrNull null
        screenAttempt {
            screen.checkAppAccess()
            val s = screen.peek()
            if (s.protected || !s.hasWindow || screen.isProtected()) null else screen.screenshotPng()
        }
    }

    suspend fun currentFrame(): Pair<ByteArray, Int>? {
        if (!visionEnabled) return null
        val s = screenAttempt { screen.peek() } ?: return null
        if (s.protected || s.captureError != null) return null
        if (s.packageName == null && s.elements.isEmpty() && !s.hasWindow) return null
        val png = screenAttempt { if (screen.isProtected()) null else screen.screenshotPng() } ?: return null
        val shotId = shots.next()
        shots.remember(Recall(shotId, shots.step, s.packageName, png, screenText(s)))
        return png to shotId
    }

    /**
     * The main model can display a screen after the action when viewing the picture: the picture and the element table must be at the same time. The model operates according to ref/snapshotId in the element table, and the picture is only for viewing.
     * The same as observe: the protected page will not display the screen; when there is no App on the screen, it will be null.
     */
    suspend fun currentView(): ToolDispatcher.Glance? {
        if (!visionEnabled && !adaptiveVision) return null
        val peeked = screenAttempt { screen.peek() } ?: return null
        if (peeked.packageName == null && peeked.elements.isEmpty() && !peeked.hasWindow) return null
        if (textOnlyDepth > 0) {
            val obs = screenAttempt { observe(withImage = false, recordFrame = false) } ?: return null
            val shotId = (obs.content["screenshotId"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return null
            return ToolDispatcher.Glance(JsonObject(obs.content - "ok"), null, shotId, obs.observations)
        }
        if (adaptiveVision) {
            val obs = screenAttempt { observe(withImage = false, adaptiveImage = visionEnabled) } ?: return null
            val shotId = (obs.content["screenshotId"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return null
            return ToolDispatcher.Glance(JsonObject(obs.content - "ok"), obs.image, shotId, obs.observations)
        }
        // First read the element table (register snapshotId), then press this screen to determine whether it can be intercepted: protected pages will not be intercepted
        val obs = screenAttempt { observe(withImage = false) } ?: return null
        val s = lastSnapshot ?: return null
        val shotId = (obs.content["screenshotId"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return null
        val png = if (s.protected || s.captureError != null) null else screenAttempt { obs.frame ?: if (screen.isProtected()) null else screen.screenshotPng() }
        // Looking back, I will add this picture
        val recalls = shots.recalls
        if (png != null) recalls.indexOfLast { it.id == shotId }.takeIf { it >= 0 }?.let { i ->
            val r = recalls[i]; recalls[i] = Recall(r.id, r.step, r.app, png, r.elementsText)
        }
        return ToolDispatcher.Glance(JsonObject(obs.content - "ok"), png, shotId, obs.observations)
    }

    /** After the action is successful, the current screen is attached (the port has waited for the interface change during the action): the element table is put into the screen field, the screen is attached separately, and its screenshotId is written in the result. */
    suspend fun withFrame(r: ToolExecution): ToolExecution {
        val v = currentView() ?: return r
        return r.with(content = JsonObject(r.content + ("screen" to v.content) + ("screenshotId" to JsonPrimitive(v.imageId))), images = listOfNotNull(v.image),
            screenElements = v.content["elements"] as? JsonArray ?: r.screenElements, imageIds = if (v.image != null) listOf(v.imageId) else emptyList(),
            observations = r.observations + v.observations)
    }

    /**
     * After the write operation is successful: wait for the interface to be stable (upper limit [INLINE_SETTLE_MS] and then read another screen. Compared with the last screen obtained by the model, the difference is put into the screen field.
     * base or the most recent full screen model is no longer visible. If the screen cannot be read, the action result will be returned as is.
     */
    suspend fun withScreen(r: ToolExecution): ToolExecution {
        val cur = try {
            screen.waitStable(INLINE_SETTLE_MS)
            snapshot()
            stabilizer!!.latest!!
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.rethrowAppAccess()

            return r
        }
        val v = visible
        // If there are at most MAX_CHAIN_DIFFS consecutive differences, the full amount will be sent once: the longer the chain, the harder it is to read, and the more round trips need to be retained during compression.
        val seen = chain.isNotEmpty() && chain.size - 1 < MAX_CHAIN_DIFFS && (v == null || chain.all { it in v })
        val s = cur.screen
        val (tree, ocr, ocrStatus) = readTree(s)
        val shotId = shots.next()
        val diff = if (s.protected) {
            // The screen and elements cannot be seen on the protected page; start over from the full page next time
            shown = null; chain.clear()
            buildJsonObject {
                put("snapshotId", cur.snapshotId); put("currentApp", s.packageName); put("full", false)
                put("protected", true); put("hint", HINT_PROTECTED)
                put("screenshotId", shotId)
            }
        } else {
            val d = InterfaceUpdate.between(shown, cur, seen, modelElementsLimit)
            shown = cur
            if (d["full"] == JsonPrimitive(true)) chain.clear()
            chain += cur.snapshotId
            JsonObject(d + ("screenshotId" to JsonPrimitive(shotId)) +
                (ocr?.let { mapOf("visibleText" to VisibleText.json(it)) } ?: emptyMap()) +
                (if (surface.id == "phone") ScreenMap.json(s, ocr.orEmpty())?.let { mapOf("screenMap" to it) } ?: emptyMap() else emptyMap()) +
                (if (s.changedDuringRead) mapOf("note" to JsonPrimitive(NOTE_CHANGED_DURING_READ)) else emptyMap()) +
                (s.opened?.let { mapOf("opened" to openedJson(it)) } ?: emptyMap()) +
                (s.web?.dialog?.let { mapOf("dialog" to dialogJson(it)) } ?: emptyMap()) +
                (quality(tree)?.let { mapOf("treeQuality" to JsonPrimitive(it)) } ?: emptyMap()) +
                (ocrStatus?.let { mapOf("ocr" to JsonPrimitive(it)) } ?: emptyMap()) +
                (s.captureError?.let { mapOf("captureError" to JsonPrimitive(it), "hint" to JsonPrimitive(HINT_DISPLAY_CAPTURE)) } ?:
                    (unreadable(s)?.takeIf { ocr.isNullOrEmpty() }?.let {
                        mapOf("readable" to JsonPrimitive(false), "hint" to JsonPrimitive(unreadableHint(s, tree, ocrStatus)))
                    } ?: treeHint(tree, ocrStatus)?.let { mapOf("hint" to JsonPrimitive(it)) } ?: emptyMap())))
        }
        val text = observationText(s, ocr.orEmpty())
        // If it is the same as the last time I read it, I won’t memorize it again, so as not to crowd out the earlier screen reading.
        val read = if (lastRead() != text) interfaceRead(s, ocr.orEmpty()) else null
        // The same rules as observe: no screenshots will be taken if the images are not available; only the main model can view the images and the images will be retained for review.
        val imageReason = if (adaptiveVision && visionEnabled && tree.poor) tree.reason else null
        val sendImage = visionEnabled && (!adaptiveVision || imageReason != null)
        val png = if ((recordFrames || sendImage) && textOnlyDepth == 0 && !s.protected && s.captureError == null) {
            screenAttempt { screen.screenshotPng() }
        } else null
        val kept = png?.takeIf { visionEnabled }
        shots.remember(Recall(shotId, shots.step, s.packageName, kept, text))
        // The old mode always attached images; the graded mode only attached images when elements were obviously insufficient.
        val attach = kept?.takeIf { sendImage && r.images.isEmpty() }
        val shownDiff = if (imageReason == null) diff else JsonObject(diff + ("imageReason" to JsonPrimitive(imageReason)))
        return r.with(content = JsonObject(r.content + ("screen" to onSurface(shownDiff))),
            frame = r.frame ?: png?.takeIf { recordFrames }, images = attach?.let { listOf(it) } ?: r.images,
            screenElements = ScreenJson.elements(s, modelElementsLimit).first, imageIds = if (attach != null) listOf(shotId) else r.imageIds).observing(read)
    }

    /** The interface status before the action (no registration number) and one frame are used to judge the effect; the ones that cannot be read are null. */
    class EffectProbe internal constructor(before: ScreenSnapshot?, frame: FrameGrid?) {
        var before: ScreenSnapshot? = before
            internal set
        var frame: FrameGrid? = frame
            internal set
    }

    /** The glance taken before this action is retained before the action is judged and its effect is judged: MAX before the action starts, and [reprobe] when the user moves through the interface again. */
    private var pendingProbe: EffectProbe? = null

    /** The effect of this action has been judged (or not judged). */
    fun probeDone() { pendingProbe = null }

    /**
     * Before the action starts, MAX has moved the interface (scrolled the page slightly while staying on the webpage): take another look at it as it was before the action, so as not to count this scrolling as the effect of the action;
     * The position of the screen in the model's hand is also incorrect and marked as outdated. Do nothing while waiting for an action to take effect.
     */
    suspend fun reprobe() {
        val p = pendingProbe ?: return
        stale = true
        withTimeoutOrNull(EffectTuning.PROBE_MS) { p.before = peek(); p.frame = grid() }
    }

    /** A screen just read for finding a target by description: a screen with the model's snapshotId and ports as they are; valid until removed or invalidated by [probe]. */
    private var primed: Pair<String, ScreenSnapshot>? = null

    fun clearPrimed() { primed = null }

    /**
     * Taking a look before taking action will cost you at most [EffectTuning.PROBE_MS]; the part that is too late is null (then only judge based on the fact of the port).
     * The action uses the exact screen you just read as described ([snapshotId] matches it), just use it and don’t read it again.
     */
    suspend fun probe(snapshotId: String? = null): EffectProbe {
        val ready = primed?.takeIf { it.first == snapshotId }?.second
        primed = null
        if (ready != null) {
            var frame: FrameGrid? = null
            withTimeoutOrNull(EffectTuning.PROBE_MS) { frame = grid() }
            return EffectProbe(ready, frame).also { pendingProbe = it }
        }
        var before: ScreenSnapshot? = null
        var frame: FrameGrid? = null
        withTimeoutOrNull(EffectTuning.PROBE_MS) { before = peek(); frame = grid() }
        return EffectProbe(before, frame).also { pendingProbe = it }
    }

    private suspend fun grid(): FrameGrid? = screenAttempt { screen.frameGrid() }

    /**
     * After the action is successful, determine its actual effect on the interface state (see [ActionEffect]), write the effect field of the result, and give a prompt according to the effect; the changed of the result follows the effect.
     * If it has been read after the action ([readsAtAction] and then read again, that is, the interface is included in the result, use that copy. Otherwise: the port has already waited for the interface in the action (the report has not changed or the page has been silent)
     * Just take a look at it without waiting for the interface to stabilize (upper limit [EffectTuning.SETTLE_MS]). If it looks unchanged, wait for [EffectTuning.RECHECK_MS] and rewatch it again (asynchronous update).
     * The entire judgment will take at most [EffectTuning.BUDGET_MS], and when it comes time to draw conclusions based on the facts of the port. Read-only interface, take the picture, do not perform any action.
     * When the interface changes and there is no new interface in the results, the copy in the model's hand is marked as outdated ([stale]).
     */
    suspend fun withEffect(
        r: ToolExecution, probe: EffectProbe, verb: Verb, readsAtAction: Int, target: UiElement?, region: List<Int>?, typed: String?,
    ): ToolExecution {
        val c = r.content
        val opened = c["opened"] as? JsonObject
        val port = PortFacts(
            changed = r.changed,
            switchedTo = (c["app_switched"] as? JsonPrimitive)?.content,
            verified = c["verification"] == JsonPrimitive("match"),
            loading = c["settled"] == JsonPrimitive(false),
            onUserScreen = opened?.takeIf { it["onUserScreen"] == JsonPrimitive(true) }?.let { (it["package"] as? JsonPrimitive)?.content },
        )
        val portWaited = r.changed != null || "settled" in c
        val fresh = reads > readsAtAction
        fun judge(after: ScreenSnapshot?, frame: FrameGrid?) = ActionEffect.classify(
            verb, probe.before, after, port, FrameDiff.compare(probe.frame, frame, region), target, typed,
            pressedEnter = c["pressedEnter"] == JsonPrimitive(true), secret = c["secret"] == JsonPrimitive(true),
        )
        var effect: ActionEffect? = judge(null, null)
        // A new statement "The limit has been reached" appears in the interface you see after the action (if you see it twice, it will count if you see it once: the prompt will disappear after a while)
        var limit: String? = null
        withTimeoutOrNull(EffectTuning.BUDGET_MS) {
            if (!fresh && !portWaited) settle(EffectTuning.SETTLE_MS)
            val after = if (fresh) lastSnapshot else peek()
            limit = LimitNotice.find(probe.before, after)
            effect = judge(after, grid())
            if (effect?.kind == EffectKind.NoEffect) {
                // The interface may be updated asynchronously: wait a while and watch it again. If it still hasn’t changed, it’s considered ineffective.
                delay(EffectTuning.RECHECK_MS)
                val again = peek()
                limit = limit ?: LimitNotice.find(probe.before, again)
                effect = judge(again, grid())
            }
        }
        // The point where the tree cannot be read (only judged on the mobile phone: there is no question of whether the web page is enough for the tree): not being able to see the change does not mean that it is not clicked.
        val e = effect?.let { judged ->
            if (surface.id != "phone") return@let judged
            val quality = probe.before?.let { TreeAdequacy.ofTree(it).quality } ?: lastTree?.quality
            if (judged.kind == EffectKind.NoEffect && ActionEffect.treeBlind(verb, quality, probe.before, target, region)) judged.copy(treeBlind = true) else judged
        } ?: return r
        if ("screen" !in c && e.kind != EffectKind.NoEffect) stale = true
        val changed = e.kind != EffectKind.NoEffect
        val hint = listOfNotNull(limit?.let { Feedback.format("effect.limit_reached", "text" to it.take(LIMIT_TEXT_MAX)) },
            EffectFeedback.hint(e, verb, portSwitched = "app_switched" in c || opened != null),
            Feedback["effect.stale"].takeIf { stale && e.kind != EffectKind.SmallChange }, (c["hint"] as? JsonPrimitive)?.content)
        val content = JsonObject(c - "hint" + ("effect" to e.toJson()) +
            (if ("changed" in c) mapOf("changed" to JsonPrimitive(changed)) else emptyMap()) +
            (if (verb == Verb.Scroll && e.kind == EffectKind.NoEffect) mapOf("atEnd" to JsonPrimitive(true)) else emptyMap()) +
            (if (stale) mapOf("interfaceStale" to JsonPrimitive(true)) else emptyMap()) +
            (limit?.let { mapOf("limitReached" to JsonPrimitive(it.take(LIMIT_TEXT_MAX))) } ?: emptyMap()) +
            (if (hint.isNotEmpty()) mapOf("hint" to JsonPrimitive(hint.joinToString(" "))) else emptyMap()))
        return r.with(content = content, changed = changed)
    }

    /** The most recent screen reading judged whether the trees were enough; when judging the effect, it was said that "no change can be seen" or "no clicks". */
    private var lastTree: TreeCheck? = null

    /**
     * The tree on this screen is missing a piece or cannot be used (it can only be judged on the mobile phone, which is the same as treeQuality in the screen reading results): If you cannot judge accurately by just looking at the tree, press the judgment based on the most recent screen reading (reading the text on the screen).
     * If the search input box by description cannot be found in the tree, look at the picture accordingly.
     */
    fun treeBlind(s: ScreenSnapshot): Boolean = surface.id == "phone" &&
        (TreeAdequacy.ofTree(s).quality ?: lastTree?.quality).let { it == TreeQuality.Partial || it == TreeQuality.Unusable }

    private suspend fun settle(ms: Long) {
        screenAttempt { screen.waitStable(ms) }
    }

    /** The App: that was just moved back from the user's home screen before reading the screen is the same field as the opened in the action result, with the additional description. */
    private fun openedJson(o: OpenedElsewhere): JsonObject = JsonObject(o.toJson() + ("note" to JsonPrimitive(openedHint(o))))

    /**
     * The description given to the model when the front desk App is open but the window cannot be read (not "not open", do not start it again); when the window can be read or you do not know who the front desk is, it is null.
     */
    private fun unreadable(s: ScreenSnapshot): String? {
        val app = s.unreadableApp ?: return null
        if (s.elements.any { it.meaningful }) return null
        return Feedback.format("unreadable_window", "app" to app)
    }

    /** When the window is unreadable but screenshots are available, keep "Do not start again", and use the OCR/ visual fallback of this tree for subsequent routes. */
    private fun unreadableHint(s: ScreenSnapshot, tree: TreeCheck, ocrStatus: String?): String {
        val fallback = treeHint(tree, ocrStatus) ?: return unreadable(s)!!
        return Feedback.format("unreadable_window.fallback", "app" to s.unreadableApp!!, "fallback" to fallback)
    }

    /** The interface status read this time: the text of the readable element, where it is, the title of the web page, and the words in the input box. */
    private fun interfaceRead(s: ScreenSnapshot, ocr: List<VisibleTextLine> = emptyList()): Observation {
        val f = inputFields(s)
        val place = s.web?.url?.let(Place::page) ?: s.packageName?.let(Place::app)
        return Observation(ObsKind.Read, observationText(s, ocr), source = surface.id, place = place, title = s.web?.title,
            trust = if (s.web != null) Trust.Untrusted else Trust.Trusted, inputs = InputHints(f.names, f.focused))
    }

    /**
     * Whether the tree on this screen is enough ([TreeAdequacy]), and the on-screen text to be added (OCR, only leave the ones that are not in the tree and remove the line admitting the mistake).
     * When the tree is obviously sufficient and protected, the characters will not be read; when it is judged that it is not accurate, the characters will be read; when the tree is not enough, the characters must be read: the main model that cannot see the picture depends on it.
     * The main model that can see pictures can also use its location to click, and the evidence ledger (answer source, verification) and phone_collect can only be obtained from here to see what is written on the screen.
     */
    private suspend fun readTree(s: ScreenSnapshot): TreeRead {
        val tree = TreeAdequacy.ofTree(s)
        if (tree.quality == TreeQuality.Adequate || tree.quality == TreeQuality.Protected) return TreeRead(tree, null, null).also { lastTree = it.tree }
        val (ocr, status) = visibleText(s, if (tree.poor) OCR_WAIT_POOR_MS else OCR_WAIT_MS)
        val checked = TreeAdequacy.withText(tree, ocr)
        lastTree = checked
        // There are not enough trees, and there is not a single line of text on the screen: tell the truth why, and the model will know to look at the picture instead of reading it again.
        return TreeRead(checked, ocr, status.takeIf { quality(checked) != null && ocr.isNullOrEmpty() })
    }

    /**
     * There are no words in the tree on the screen, and the reasons why not a single line has been read: empty (the words were not recognized on the screen), illegible (any words recognized were mistaken),
     * timeout (not recognized within the time limit), unavailable (port cannot be given: no screen, the screen keeps changing), failed (recognition error).
     * When not reading (webpage, protected, no window), it is null. The tree changes during the reading process but remains the same: the position of the words comes from the picture itself,
     * The port itself will wait for the screen to stabilize, and will recognize it again if the entire page changes during the recognition process.
     */
    private suspend fun visibleText(s: ScreenSnapshot, waitMs: Long): Pair<List<VisibleTextLine>?, String?> {
        if (surface.id != "phone" || s.protected || s.captureError != null || !s.hasWindow) return null to null
        var timedOut = true
        val raw = try {
            withTimeoutOrNull(waitMs) { screen.readVisibleText().also { timedOut = false } }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { e.rethrowAppAccess(); return null to "failed" }
        if (raw == null) return null to if (timedOut) "timeout" else "unavailable"
        if (raw.isEmpty()) return raw to "empty"
        val legible = VisibleText.legible(raw)
        if (legible.isEmpty()) return legible to "illegible"
        return VisibleText.missing(s, legible) to null
    }

    /** The treeQuality: written into the screen reading result is only written on the mobile phone and when the tree is not enough (the web page has no on-screen text to supplement). */
    private fun quality(tree: TreeCheck): String? = tree.quality?.takeIf { surface.id == "phone" && tree.poor }?.wire

    /** When the tree is not enough, explain to the model: where the text on the screen comes from and how to click it; when the model is equipped with a picture view, explain how to find the icon without words; when you can't even read the words, explain why and how to find it. */
    private fun treeHint(tree: TreeCheck, ocrStatus: String? = null): String? = when {
        quality(tree) == null -> null
        ocrStatus != null && locator != null -> Feedback.format("tree_poor.no_text.visual", "ocr" to ocrStatus)
        ocrStatus != null -> Feedback.format("tree_poor.no_text", "ocr" to ocrStatus)
        locator != null -> Feedback.format("tree_poor.visual", "tree_poor" to Feedback["tree_poor"])
        else -> Feedback["tree_poor"]
    }

    /**
     * Take another look before checking: read the screen again at this moment (without registering the number, the ref in the model's hand will not be affected), and take another picture when [withImage] (the anti-screenshot page will not be taken);
     * When you read it, add the [extra](the beginning of the web page body: screen reading only returns elements in the viewport) given by the ability. If it cannot be read, it will still be returned (no observation).
     */
    suspend fun freshLook(withImage: Boolean, extra: (suspend () -> Observation?)? = null): Look {
        val s = screenAttempt { screen.snapshot() }
        val png = if (withImage && s != null && !s.protected && s.captureError == null) {
            screenAttempt { screen.screenshotPng() }
        } else null
        // When you don’t have enough trees, you can still read the text on the screen: What you need to check is what is written on the screen.
        val seen = s?.let { interfaceRead(it, readTree(it).ocr.orEmpty()) }?.takeIf { it.text.isNotEmpty() }
        val more = if (s != null) extra?.invoke() else null
        return Look(listOfNotNull(seen, more), png, s?.protected == true)
    }

    /** "Where" is reported according to the meaning of this screen (the webpage is the site): Just like observe, the "where" of the mobile phone and the webpage are not mixed. */
    private fun onSurface(o: JsonObject): JsonObject {
        val key = surface.family.placeKey
        if (key == ScreenFamily.APP_PLACE || ScreenFamily.APP_PLACE !in o) return o
        return JsonObject(o.filterKeys { it != ScreenFamily.APP_PLACE } + (key to (o[ScreenFamily.APP_PLACE] ?: JsonNull)))
    }
}

/** The words in the input box on this screen (not the prompt, not the password box), and the one with the input focus; the evidence ledger will distinguish the words returned by the input box and filled in by the user when accepting. */
internal fun inputFields(s: ScreenSnapshot): InputFields {
    val fields = s.elements.filter { it.editable && !it.hint && !it.secret && it.name.isNotBlank() }
    return InputFields(fields.map { it.name.replace('\n', ' ') }, fields.firstOrNull { it.focused }?.name?.replace('\n', ' '))
}

internal class InputFields(val names: List<String>, val focused: String?)

/** The tree judgment of a screen read, the added on-screen text, and the reason why there are not enough trees and there is no line of text (see ScreenSession.visibleText). */
internal data class TreeRead(val tree: TreeCheck, val ocr: List<VisibleTextLine>?, val ocrStatus: String?)

/** The element text for screen reading is one per line; the first line is the foreground App. If there is no text, it is an empty string. Don't remember the words in the password box. */
internal fun screenText(s: ScreenSnapshot): String {
    val names = s.elements.filter { it.meaningful && it.name.isNotBlank() && !it.secret }.map { it.name.replace('\n', ' ') }
    // The fact that the webpage title is not in the element is also a fact of this screen (it is given by the page and is the same material to be checked as the element text); webpages without readable elements are still retained.
    val title = s.web?.title?.takeIf { it.isNotBlank() }?.let { "网页标题:${it.replace('\n', ' ')}" }
    val dialog = s.web?.dialog?.let { "网页弹框(${it.kind}):${it.message.replace('\n', ' ')}" }
    if (names.isEmpty() && title == null && dialog == null) return ""
    val where = s.web?.let { "当前网页:${it.url}" } ?: "当前 App:${s.packageName ?: "未知"}"
    return (listOfNotNull(where, title, dialog) + names).joinToString("\n").take(MAX_READ_CHARS)
}

/** Accessible text remains the primary evidence; native OCR only appends missing screen text in the tree. */
private fun observationText(s: ScreenSnapshot, ocr: List<VisibleTextLine>): String {
    val tree = screenText(s)
    if (ocr.isEmpty()) return tree
    return listOf(tree, "屏幕可见文字(OCR):", ocr.joinToString("\n") { it.text }).filter(String::isNotEmpty)
        .joinToString("\n").take(MAX_READ_CHARS)
}

internal fun toPx(n: Int, size: Int) = (n * (size - 1) / 999.0).roundToInt()

/** Page pop-up box in the screen reading result: The model must first reply with web_interact and dialog before the page can continue to run. */
internal fun dialogJson(d: PageDialog): JsonObject = buildJsonObject {
    put("kind", d.kind)
    put("message", d.message.take(PageDialog.MAX_MESSAGE))
    d.defaultText?.let { put("defaultText", it.take(PageDialog.MAX_MESSAGE)) }
    put("hint", Feedback["page_dialog"])
}
