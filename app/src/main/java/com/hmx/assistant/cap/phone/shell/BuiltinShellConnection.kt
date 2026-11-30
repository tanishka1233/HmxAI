package com.hmx.assistant.cap.phone.shell

import com.hmx.assistant.core.device.shell.HelperLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import com.hmx.assistant.shell.IMikaShell

/**
 * Connectivity for built-in assistants. The assistant process is resident and does not end with unbinding: when unbinding, let it undo this change ([IMikaShell.releaseAll]),
 * The effect is the same as ending the service; use Binder directly in hand when rebinding. If there is no assistant, ask the watchdog to pick one up.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BuiltinShellConnection(hub: HelperHub, need: () -> Unit) : ShellBinding {
    // Single thread: Undo and next release are executed in sequence; undo is a synchronous binder call, leaving the main thread alone
    private val link = HelperLink(
        hub.shell,
        CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1)),
        release = { it.releaseAll() },
        need = need,
    )

    override val shell: StateFlow<IMikaShell?> get() = link.shell
    override val dropped: StateFlow<Boolean> get() = link.dropped
    override fun bind() = link.bind()
    override fun unbind() = link.unbind()
    override fun reconnect() = link.reconnect()
}
