package com.hmx.assistant.cap.phone.shell

import kotlinx.coroutines.flow.StateFlow
import com.hmx.assistant.shell.IMikaShell

/** A connection to the shell identity service; [SharedShell] bind/unbind by reference count, the caller only sees these. */
interface ShellBinding {
    /** When connected during binding, it is the interface of the service, otherwise it is null. */
    val shell: StateFlow<IMikaShell?>

    /** It was connected and still needed, but now it's disconnected. Reconnect or unbind and reset. */
    val dropped: StateFlow<Boolean>

    fun bind()

    /** After unbundling, the virtual screen, mute and clipboard changes will not be left. */
    fun unbind()

    /** "Reconnect": If you fail to connect automatically after disconnection, try again manually. */
    fun reconnect()
}
