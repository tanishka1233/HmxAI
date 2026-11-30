package com.hmx.assistant.cap.phone.a11y

import com.hmx.assistant.cap.phone.shell.ShellService
import com.hmx.assistant.core.screen.uistate.AppCopies
import com.hmx.assistant.core.screen.uistate.AppCopy
import com.hmx.assistant.core.screen.uistate.AppProfiles
import com.hmx.assistant.core.screen.uistate.UserProfile
import com.hmx.assistant.shell.IMikaShell

/** Ask the built-in assistant: Another copy App that can be opened (installed in another user such as clones and work materials). */
internal object AppCopyReader {
    /** The user where MAX is located: the original copy App is here; the other user's copy is another one. */
    val myUser: Int get() = android.os.Process.myUid() / 100_000 // UserHandle.PER_USER_RANGE

    /**
     * The built-in assistant determines which copies can be used by users (for rules, see [AppCopies]), then checks what is installed in those copies, and matches it with [apps] that the current user can open;
     * The name is given by the system in `pm list users` (depending on the system language). It cannot be asked for null, and there is no other copy and it is empty.
     */
    fun read(shell: IMikaShell, apps: List<Pair<String, String>>): List<AppCopy>? {
        val ids = shell.appCopyUsers()?.getIntArray(ShellService.KEY_COPY_USERS) ?: return null
        if (ids.isEmpty()) return emptyList()
        val names = AppProfiles.parseUsers(shell.listUsers().orEmpty()).associate { it.id to it.name }
        val packages = ids.associateWith { AppProfiles.parsePackages(shell.listPackages(it) ?: return null) }
        return AppCopies.copies(apps, ids.map { UserProfile(it, names[it].orEmpty(), running = true) }, packages)
    }
}
