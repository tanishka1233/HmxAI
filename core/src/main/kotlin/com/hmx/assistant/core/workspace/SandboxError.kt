package com.hmx.assistant.core.workspace

/** Known errors reported by the sandbox implementation to the tool layer; [code] become error as the tool result (such as sandbox_network_isolation_unavailable). */
class SandboxError(val code: String, message: String, val recoverable: Boolean = false) : Exception(message)
