package com.hmx.assistant.mcp.ui

/** MCP Several layers in the server page: [List] is the homepage of this page, and the rest are service directory, guided connection, service management and custom server. */
internal enum class McpRoute { List, Catalog, Connect, Manage, Custom }

/**
 * Return to the previous level. The return button on the top bar and the system return key all follow this table; [List] returns null, which means that you will leave this page if you return again.
 * [customFrom] is the level from which the "custom server" comes in (list or directory): return there without skipping a level.
 */
internal fun McpRoute.up(customFrom: McpRoute): McpRoute? = when (this) {
    McpRoute.List -> null
    McpRoute.Catalog -> McpRoute.List
    McpRoute.Connect -> McpRoute.Catalog
    McpRoute.Manage -> McpRoute.List
    McpRoute.Custom -> customFrom
}
