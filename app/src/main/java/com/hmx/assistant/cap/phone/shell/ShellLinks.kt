package com.hmx.assistant.cap.phone.shell

import com.hmx.assistant.core.tool.LinkPolicy

/** The two judgments made by the shell service before opening the link do not rely on the Android class, and the unit test can be directly called. */
internal object ShellLinks {
    /** Returns [ShellService.START_INVALID_LINK] when the link is not allowed to be opened, and null when allowed. The distributor has been checked, check again here. */
    fun refuse(action: String?, uri: String?, pkg: String?): Int? =
        if (LinkPolicy.check(action, uri, pkg) != null) ShellService.START_INVALID_LINK else null

    /** If one of the App that can open the link has a task on the home screen, it will be considered in use; if none of the links can be parsed and cannot be seen clearly, it will be treated as in use. */
    fun inUse(candidates: List<String>, onMainScreen: Set<String>): Boolean =
        candidates.isEmpty() || candidates.any { it in onMainScreen }
}
