package com.hmx.assistant.core.agent

import com.hmx.assistant.core.screen.observation.Place
import com.hmx.assistant.core.screen.observation.PlaceKind
import com.hmx.assistant.core.prompt.Feedback
import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.learn.knowledge.ChannelAdvisor
import com.hmx.assistant.core.learn.knowledge.KnowledgeEntry
import com.hmx.assistant.core.learn.memory.MemoryContext
import com.hmx.assistant.core.learn.memory.MemoryEmbeddingSupport
import com.hmx.assistant.core.learn.memory.MemoryStatus
import com.hmx.assistant.core.learn.memory.ProfileContext
import com.hmx.assistant.core.learn.knowledge.toolsNote
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.proactive.ObservedContext
import com.hmx.assistant.core.run.record.Redactor
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.run.RunInbox
import com.hmx.assistant.core.learn.replay.RouteAnchors
import com.hmx.assistant.core.screen.map.ScreenMapRender
import com.hmx.assistant.core.screen.uistate.interfaces
import kotlinx.coroutines.CancellationException
import com.hmx.assistant.core.general.HISTORY_READ
import com.hmx.assistant.core.general.MemoryRequests
import com.hmx.assistant.core.general.VIEW_USER_SCREEN
import com.hmx.assistant.core.agent.AgentLoop.LoopHistory
import com.hmx.assistant.core.agent.AgentLoop.LoopOpening
import com.hmx.assistant.core.agent.AgentLoop.Companion.STEER_MARKER

// Agent Loop: opening and historical preparation, knowledge injection, running status and interjection splicing
internal suspend fun AgentLoop.prepareOpening(raw: String, rawPrior: List<Turn>): LoopOpening {
    // The screen sent by the user: this sentence is for the whole (that sentence, screenshot, details), and the harvest in the previous rounds is one row; the replaced sentence is used below.
    val shots = UserScreenTurns(userScreens, zone, tools.seesImages, canAskVision = !tools.seesImages && tools.vision != null && tools.definitions().any { it.name == VIEW_USER_SCREEN },
        image = { tools.modelImage(it, null) }, seen = tools::noteUserScreen).also { screens = it }
    user.answerText = shots::asText
    val opening = shots.render(raw)
    val task = opening?.said ?: raw
    taskText = task
    latestWords = ownWords(raw, opening)
    val priorTurns = shots.collapse(rawPrior)
    // If there are no users in the notification round, it will not be included in the "what users said in previous rounds"
    earlierGoals = priorTurns.filterNot(NoticeTurn::isNotice).map { it.userText }
    val context = Conversation.context(priorTurns)
    // Only "explicit confirmation from users in the previous round + suggestions/questions from assistants in the previous round" can be used for memory_save cross-round citation; original texts from earlier rounds and assistants will not be included.
    val confirmation = rawPrior.lastOrNull()
    val proposal = rawPrior.dropLast(1).lastOrNull()
    // This exception is not made when there is a notification reminder (third-party text) in the conversation: the reminder round ends with a question, and the user's reply of "Okay" cannot be used as a basis for quoting the content of the notification.
    // What we are looking at is all the saved rounds: after a few rounds of reminders, the assistant may still relay the notification in his answer.
    // The task with the paragraph "obtained from the notification" was not opened for a while: the suggestions in the previous round may have been based on that paragraph, and the user replied "ok"
    // Don't let the things inside become "user-said" memories. What the user said clearly (what was included in the original words of this cycle) can still be remembered.
    if (confirmation != null && proposal != null && !NoticeTurn.tainted(rawPrior) && observed == null) {
        utterances?.addPreviousConfirmation(UserWords.said(confirmation.userText, tools), proposal.outcome, proposal.status)
    }
    utterances?.add(UserWords.said(opening?.words ?: raw, tools))
    // Memory block: after the dialogue above and before the original task text; the items used are recorded by the code
    usedMemory = emptyList()
    // If the memory file was not read last time (the keystore is temporarily unavailable), read it again; if it still cannot be read, do not use the memory this time.
    // Product default: only pinned + relevant items, capped at MemoryContext.MAX_TOKENS. Full memory is an explicit opt-in.
    // "What do you remember about me?" shares no words with the stored facts: relevance search alone can return
    // nothing even though memory exists, so such a question gets the full (budget-capped) memory instead.
    val recallAll = MemoryRequests.asksToRecallAll(task)
    val store = memory?.takeIf { it.reloadIfNeeded() }
    val block = store?.let {
        it.maintain()
        val (qEmb, itemEmbs) = MemoryEmbeddingSupport.embeddingsForSearch(
            listOfNotNull(task, priorTurns.lastOrNull()?.userText).joinToString("\n"),
            it.items.value,
            tools.ctx.config.memoryEmbedder,
            tools.ctx.config.memoryEmbeddings,
        )
        MemoryContext.build(it.items.value, task, priorTurns.lastOrNull()?.userText, tools.legacy::rewrite,
            mode = if (recallAll) MemoryContext.Mode.Full else memoryMode,
            queryEmbedding = qEmb, itemEmbeddings = itemEmbs, contextTokens = model.capabilities.contextTokens)
    }
    // Phrase matching above is only a fast path. Whenever stored memory exists but nothing was injected, the model
    // must still know memory is available: otherwise any wording it did not anticipate ("what do I like?") makes it
    // claim it remembers nothing, even though the fact is stored.
    val hasStoredMemory = store?.items?.value?.any { it.status == MemoryStatus.active } == true
    if (block?.message != null) {
        usedMemory = block.usedIds
        memory?.markUsed(block.usedIds)
        emit(RunEvent.MemoryUsed(now(), block.usedIds))
    }
    val hint = when {
        memory == null -> null
        MemoryRequests.asksToRemember(task) ->
            "The user asked you to remember something in this message. Call memory_save in this turn before your final reply, " +
                "with the user's exact words from this message as quote. Only tell the user it is remembered after the tool result confirms it was saved."
        recallAll ->
            "The user is asking what you remember about them. The memory section above is the stored memory: answer from it, " +
                "and call memory_search if you need to look up more. Do not claim to have no memories when the section lists any."
        MemoryRequests.ambiguousSaveRequest(task) ->
            "The user's wording may be asking you to remember something for later, but it can also be an instruction for this task only. " +
                "Do not save it on your own: if it would be worth remembering, ask once with ask_user (e.g. whether to remember it) " +
                "and call memory_save only after they agree, quoting their own words. If ask_user is not available, do not save; just complete the task."
        hasStoredMemory && block?.message == null ->
            "Stored memories about the user exist, but none matched this message by keyword. If the user asks about themselves, " +
                "their preferences, personal details or earlier instructions, call memory_search (translate the words if needed) " +
                "before answering. Never say you have no memories without searching."
        else -> null
    }
    return LoopOpening(task, priorTurns, opening, context, block?.message, hint)
}

internal suspend fun AgentLoop.prepareHistory(opening: LoopOpening): LoopHistory {
    val installed = try { installedApps() } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    val labels = installed.toMap()
    val matched = knowledge?.matchTask(opening.task, Int.MAX_VALUE, installed).orEmpty()
    stages?.prepare(latestWords, installed, matched)
    val index = if (skills != null && recommendSkills) GuideRecommender.index(skills, opening.task) else null
    val start = ctx.start(
        opening.task, priorTurns = opening.context?.let { (it.parts.single() as Part.Text).text }?.let { prior ->
            // Say something when you can find something you read in previous rounds (only when there is a demerit running round and history_read is provided)
            if (tools.definitions().any { it.name == HISTORY_READ }) Feedback.format("history_hint", "turns" to prior) else prior
        },
        memory = listOfNotNull(ProfileContext.render(profileSnapshot), opening.memoryMessage, opening.memoryHint).takeIf { it.isNotEmpty() }?.joinToString("\n\n"),
        observed = observed,
        deskNote = deskNote,
        channel = if (knowledge != null) channelLine(matched) else null,
        knowledge = matched, knowledgeNote = toolsNote(tools.scriptsOffered()), withLinks = flags.deepLinks,
        skillsIndex = index,
        taskImages = opening.screen?.images.orEmpty(), screens = opening.screen?.details.orEmpty(),
    )
    val history = start.messages.toMutableList()
    // For the paragraph "obtained from the notice": write down one stroke (only the length). Even if you give it, don’t see if you can let it go in the end.
    observed?.let { emit(RunEvent.State(now(), ObservedContext.RUN_STATE, it.length.toString())) }
    start.knowledge.filter { it.trial }.forEach { emit(RunEvent.State(now(), "knowledge_trial_used", it.name)) }
    // The link will only be given when open_link is available, and only those copies that are really given to the model will be released.
    if (flags.deepLinks) start.knowledge.forEach { if (it.links.isNotEmpty()) tools.allowLinks(it.links) }
    return LoopHistory(history, labels)
}

/** The reference materials of the front desk App/ site are added to the history (certainty, no guessing based on keywords); all skill openings have been listed, so there is no need to add them here. App with a screen image is followed by APP.md followed by a page structure. */
internal suspend fun AgentLoop.injectKnowledge(history: MutableList<Message>, e: KnowledgeEntry?, pkg: String?) {
    ctx.knowledge(e, toolsNote(tools.scriptsOffered()), flags.deepLinks)?.let { m ->
        if (flags.deepLinks && e!!.links.isNotEmpty()) tools.allowLinks(e.links)
        history += m
        if (e?.trial == true) emit(RunEvent.State(now(), "knowledge_trial_used", e.name))
    }
    // Only try the screen image once: remove the duplicates first. No more screen or disk reading if there is no connection, tried or no picture.
    if (pkg == null || screenMaps == null || !ctx.firstScreenMapAttempt(pkg)) return
    val graph = screenMaps.load(pkg)
    if (graph == null || graph.nodes.isEmpty()) return
    val skeleton = tools.interfaces.peek()?.let { s -> RouteAnchors.texts(s).toSet() }
    ScreenMapRender.renderMapFor(graph, skeleton)?.let { map ->
        history += ctx.screenMap(pkg, map)
    }
}

/**
 * The runtime status of this step is connected to the end of the last message of this step (the one that has not yet been sent), and is cut and folded together with this step;
 * The messages that have been sent will not be changed, and the request prefix will only increase gradually. When the last one is an assistant message (which does not happen in the normal process), add a separate one.
 * The version on the web page is read from the version actually used by the browser's current tab.
 */
internal suspend fun AgentLoop.appendRuntimeState(history: MutableList<Message>, place: Place?, labels: Map<String, String>, step: Int, pending: String?) {
    val mode = if (place?.kind == PlaceKind.Site) tools.placeMode() else null
    val state = ctx.runtimeState(place, place?.name?.let(labels::get), mode, step, maxSteps, now(), latestWords,
        listOfNotNull(pending, stages?.hint()).takeIf { it.isNotEmpty() }?.joinToString("\n"))
    val last = history.lastOrNull()
    if (last == null || last.role == Role.Assistant) history += Message(Role.User, listOf(state), Author.MAX)
    else history[history.lastIndex] = last.copy(parts = last.parts + state)
}

/**
 * What the user typed in this sentence: the description of the screen, the page description of the browser page, the quotation paragraph and the attachment line were removed one after another (see [UserWords.typed]; remove all of them when they are included),
 * If there are none, it means the original words; if only the screen is sent, only a paragraph is quoted, only words are selected, and only attachments are attached, it is empty.
 * The sentence given to the model has a fixed English description and interrupt mark, and may be followed by a runtime status. It cannot be used to judge the language used by the user.
 */
internal fun AgentLoop.ownWords(raw: String, shown: UserScreenTurns.Rendered?): String = UserWords.typed(shown?.words ?: raw, tools)

internal suspend fun AgentLoop.channelLine(matched: List<KnowledgeEntry>): String? {
    val facts = channelFacts ?: return null
    val f = try { facts() } catch (e: CancellationException) { throw e } catch (e: Exception) { return null }
    return ChannelAdvisor.line(matched, tools.skillCatalog, f)
}

/**
 * Interjections are independent lines of real users; they are only appended between steps and never overwrite messages already sent to the model.
 * The interjection takes the user's current screen and changes it to the original sentence at the beginning: the sentence is accompanied by a screenshot, followed by the details of the screen.
 */
internal suspend fun AgentLoop.appendSteers(history: MutableList<Message>, inbox: RunInbox?): Boolean =
    appendSteers(history, inbox?.takeSteers().orEmpty())

internal suspend fun AgentLoop.appendSteers(history: MutableList<Message>, updates: List<RunInbox.UserSteer>): Boolean {
    updates.forEach { update ->
        val shown = screens?.render(update.text)
        val words = ownWords(update.text, shown)
        if (words.isNotBlank()) latestWords = words
        history += Message(Role.User, listOf(Part.Text("$STEER_MARKER\n${shown?.said ?: update.text}")) + shown?.images.orEmpty(), Author.User)
        shown?.details?.forEach { (source, body) -> history += ctx.userScreen(source, body) }
        utterances?.add(UserWords.said(shown?.words ?: update.text, tools))
        emit(RunEvent.State(now(), "steer_received", RunEvent.clip(Redactor.text(update.messageId))))
    }
    return updates.isNotEmpty()
}
