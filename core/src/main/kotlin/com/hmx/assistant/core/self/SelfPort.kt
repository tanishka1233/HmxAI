package com.hmx.assistant.core.self

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The model is the only entry point for viewing and operating MAX (App implementation, the core only recognizes these data).
 *
 * The set of mobile phone tools cannot touch MAX's own bag (see [com.hmx.assistant.core.action.ConfirmDecision]'s ownApp):
 * Don’t give yourself permission and don’t change the settings yourself. This port is the main entrance and only does a few specific things:
 * Read your own status, open your own pages/files, send notifications, and write to the clipboard. Each piece is subject to user switching and consent.
 */
interface SelfPort {
    /** Your own state at this moment. Contains only components and counts, excluding Key/Token/ other conversation content/browsing history. */
    suspend fun status(): SelfStatus

    /** Open MAX its own page. The front desk enters the navigation stack and the background sends notifications. */
    suspend fun openScreen(screen: SelfScreen, note: String? = null): SelfResult

    /** Use the viewer in App to open the file in the workspace of this task ([path] in the form /workspace/…). */
    suspend fun openFile(path: String, name: String? = null): SelfResult

    /** Send a notification to the user; take a "view" action when [screen] is not null. */
    suspend fun notify(title: String, body: String, screen: SelfScreen? = null): SelfResult

    /** Write text to the clipboard; only write, not read. */
    suspend fun copy(text: String): Boolean

    // ---- User browser (B stage) ----

    /** What the user's browser looks like at this moment; read-only. */
    suspend fun browserState(): SelfBrowserState = SelfBrowserState()

    /** Open a page in a browser visible to the user; only put background tags when [show] is false (multiple tags are required). */
    suspend fun openInBrowser(url: String, show: Boolean, reason: String?): SelfResult =
        SelfResult(ok = false, reason = "not_supported")

    /** Search with your browser's default search engine and open the results page. */
    suspend fun searchInBrowser(query: String, show: Boolean): SelfResult =
        SelfResult(ok = false, reason = "not_supported")

    /** Site registration form: login status and recent verification code/risk control record. */
    suspend fun sites(): List<SelfSite> = emptyList()

    /** Open the "Login for MAX" page and let the user log in to [host]. */
    suspend fun loginSite(host: String): SelfResult = SelfResult(ok = false, reason = "not_supported")

    /** The user says they are logged in: check it once and write down the login status. */
    suspend fun confirmLogin(): SelfResult = SelfResult(ok = false, reason = "not_supported")

    /** Commonly used websites: list / add / remove;[host] Required when add/remove. Return the modified list. */
    suspend fun favorites(op: String, host: String?): List<SelfFavorite> = emptyList()

    /** Open the consent copy of the link (in the current language of App; search when [query] is not null. */
    fun browserConsent(url: String, query: String?, replaces: Boolean): SelfConsent = SelfConsent("", "", "")

    /** Consent copy for logging in. */
    fun loginConsent(host: String, replaces: Boolean): SelfConsent = SelfConsent("", "", "")
}

/** What the user's browser looks like at this moment; no history included. */
data class SelfBrowserState(
    val pageOpen: Boolean = false,
    val host: String? = null,
    val title: String? = null,
    val url: String? = null,
    /** This page is being lent to a task (this task or another task) and cannot be grabbed forcefully. */
    val loaned: Boolean = false,
    /** Whether to support multiple labels (show=false does not work for single label). */
    val multiTab: Boolean = false,
)

/** An entry in the site registration form. */
data class SelfSite(val host: String, val loggedIn: Boolean, val challenged: Boolean = false)

/** A grid for commonly used websites. */
data class SelfFavorite(val host: String, val loggedIn: Boolean)

/** One-time consent copy and two options (written in App language). */
data class SelfConsent(val prompt: String, val allow: String, val deny: String)

/** MAX Own top-level page; only give these, no permissions/root/ to advanced sub-pages such as developers. */
enum class SelfScreen(val wire: String) {
    Chat("chat"),
    Settings("settings"),
    Memory("memory"),
    Plans("plans"),
    Browser("browser"),
    Models("models"),
    Usage("usage"),
    Screens("screens"),
    About("about"),
    ;

    companion object {
        fun of(wire: String?): SelfScreen? = entries.firstOrNull { it.wire == wire }
    }
}

/** The result of a self-operation; the cause only appears on failure and is shown to the model. */
data class SelfResult(
    val ok: Boolean,
    val opened: Boolean = false,
    /** The front desk has handed the request to the interface (the interface will process it later). */
    val requested: Boolean = false,
    /** A notification has been sent in the background, and the user clicks to enter. */
    val notified: Boolean = false,
    val foreground: Boolean = false,
    val reason: String? = null,
)

fun SelfResult.toJson(): JsonObject = buildJsonObject {
    put("ok", ok)
    if (opened) put("opened", true)
    if (requested) put("requested", true)
    if (notified) put("notified", true)
    put("foreground", foreground)
    reason?.let { put("reason", it) }
}

/**
 * own state. All fields can be left blank: don’t write if you can’t get it, and don’t guess.
 * Name fields (model name, MCP server name, web page title) come from settings or websites. When the data is viewed, the instructions are inappropriate.
 */
data class SelfStatus(
    val appVersion: String = "",
    val appBuild: String = "",
    val beta: Boolean = false,
    val sdk: Int = 0,
    val selfOperate: Boolean = false,
    val selfConfigure: Boolean = false,
    val foreground: Boolean = false,
    val mainModel: String? = null,
    val accessibility: String = "",
    val builtinShell: String = "",
    val notificationsAllowed: Boolean = false,
    val batteryUnrestricted: Boolean? = null,
    val browserAvailable: Boolean = false,
    val webSearchConfigured: Boolean = false,
    /** The site host name of the user's browser at the moment (only given when "Operation Self" is turned on). */
    val userPageHost: String? = null,
    val userPageTitle: String? = null,
    val keptPages: Int = 0,
    /** The status of the task this conversation is running; is not null. */
    val taskState: String? = null,
    val taskStep: Int? = null,
    /** The number of tasks being run by other dialogues; only the count is given, not the content. */
    val otherRuns: Int = 0,
    /** The number of scheduled tasks for this conversation. */
    val plans: Int = 0,
    /** The version number when there is a new version; if not, it is null. */
    val updateVersion: String? = null,
    val sandbox: String = "",
    val mcpInbound: Boolean = false,
    /** The name of the external MCP server; do not write the address, Token. */
    val mcpServers: List<String> = emptyList(),
    val relayEnabled: Boolean = false,
)

fun SelfStatus.toJson(): JsonObject = buildJsonObject {
    putJsonObject("app") {
        put("version", appVersion)
        put("build", appBuild)
        put("beta", beta)
        put("sdk", sdk)
    }
    putJsonObject("self") {
        put("operate", selfOperate)
        put("configure", selfConfigure)
        put("foreground", foreground)
    }
    putJsonObject("model") {
        mainModel?.let { put("main", it) }
        put("configured", mainModel != null)
    }
    putJsonObject("phone") {
        put("accessibility", accessibility)
        put("builtinShell", builtinShell)
        put("notifications", notificationsAllowed)
        batteryUnrestricted?.let { put("batteryUnrestricted", it) }
    }
    putJsonObject("web") {
        put("browser", browserAvailable)
        put("webSearch", webSearchConfigured)
        userPageHost?.let {
            putJsonObject("userPage") {
                put("host", it)
                put("title", userPageTitle.orEmpty())
            }
        }
        put("keptPages", keptPages)
    }
    putJsonObject("sandbox") { put("status", sandbox) }
    putJsonObject("mcp") {
        put("inbound", mcpInbound)
        putJsonArray("servers") { mcpServers.forEach { add(JsonPrimitive(it)) } }
    }
    putJsonObject("relay") { put("enabled", relayEnabled) }
    putJsonObject("tasks") {
        taskState?.let { put("thisConversation", it) }
        taskStep?.let { put("step", it) }
        put("otherConversations", otherRuns)
    }
    putJsonObject("plans") { put("thisConversation", plans) }
    updateVersion?.let { putJsonObject("update") { put("available", it) } }
}
