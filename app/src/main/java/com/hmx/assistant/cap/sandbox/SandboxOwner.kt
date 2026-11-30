package com.hmx.assistant.cap.sandbox

import android.content.Context
import com.hmx.assistant.core.workspace.SandboxTree

/** The state of the sandbox in the process is the same as the tree lock: given by App, the settings page, installation, and Agent see it. */
interface SandboxOwner {
    val sandboxState: SandboxState
    val sandboxTree: SandboxTree

    companion object {
        fun of(context: Context): SandboxOwner = context.applicationContext as? SandboxOwner
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement SandboxOwner to give the sandbox's shared state")
    }
}
