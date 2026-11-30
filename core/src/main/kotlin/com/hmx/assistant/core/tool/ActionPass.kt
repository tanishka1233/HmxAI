package com.hmx.assistant.core.tool

/**
 * Credentials for executing a tool that changes the outside world: [ToolDispatcher.execute] Ask for it. The constructor is internal,App and the module cannot be created;
 * There is only the execution entrance (core.action.ActionExecutor) in core, which is guarded by SingleEntryTest. Read-only calls go to [ToolDispatcher.executeRead].
 */
class ActionPass internal constructor()
