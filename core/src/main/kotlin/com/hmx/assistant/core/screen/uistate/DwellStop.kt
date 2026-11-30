package com.hmx.assistant.core.screen.uistate

import com.hmx.assistant.core.run.SKIPPED_FOR_NEW_MESSAGE
import com.hmx.assistant.core.tool.FAILURE_MESSAGES
import com.hmx.assistant.core.tool.ToolExecution
import com.hmx.assistant.core.tool.fail
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The pages and screens viewed in this task on this website and App have reached the upper limit: no more page or screen changes (see [PageLimitReached]). */
const val PAGE_LIMIT = "page_limit"

/** The pause before page change or screen change does not allow this action to be performed: the caller does not perform it and presses [code] to report (see [dwellStopped]). Shared between web pages ([com.hmx.assistant.core.cap.web.PageDwell]) and App (mobile phone capability stays). */
internal sealed class DwellStop(message: String) : Exception(message) {
    abstract val code: String
    /** Details attached to the description; none for null. */
    open val detail: String? get() = null
}

/** In this task, the pages from this website and the App that limit the browsing speed have reached the upper limit of screen changes: no more page or screen changes, answer or ask the user first. [site] is the website hostname or App the package name. */
internal class PageLimitReached(val site: String, val pages: Int, val cap: Int, val scope: Scope) :
    DwellStop("MAX reached its per-task ${scope.label} budget for $site ($pages/$cap).") {
    enum class Scope(val wireName: String, val label: String) {
        APP_SCREENS("app_screens", "app screen"),
        WEB_PAGES("web_pages", "web page"),
    }

    override val code get() = PAGE_LIMIT
    override val detail get() = message
}

/** During the pause, the user interrupted: I won’t do it this time, but read that sentence first. */
internal class DwellInterrupted : DwellStop("The pause before this action was cut short by a new message from the user.") {
    override val code get() = SKIPPED_FOR_NEW_MESSAGE
}

/** The tool result of not doing this action: explain why it stopped and what to do next (when the limit is reached, attach this website, App and read a few pages). */
internal fun dwellStopped(e: DwellStop): ToolExecution {
    val failure = fail(e.code, listOfNotNull(FAILURE_MESSAGES.getValue(e.code), e.detail).joinToString(" "))
    if (e !is PageLimitReached) return failure
    val budget = buildJsonObject {
        put("scope", e.scope.wireName)
        put("target", e.site)
        put("used", e.pages)
        put("limit", e.cap)
    }
    return failure.with(content = JsonObject(failure.content + ("navigationBudget" to budget)))
}
