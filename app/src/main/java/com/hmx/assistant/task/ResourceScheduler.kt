package com.hmx.assistant.task

import com.hmx.assistant.cap.web.TabBudget
import com.hmx.assistant.core.screen.uistate.AppWait
import com.hmx.assistant.takeover.TakeoverQueue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.locks.ReentrantLock

/** Shared resource entry within the process. TaskCenter Pipe run queue, where pipe runs compete for resources. */
class ResourceScheduler(
    val tabBudget: TabBudget = TabBudget(),
    val takeoverQueue: TakeoverQueue = TakeoverQueue(),
    val clipboard: ReentrantLock = ReentrantLock(true),
) {
    /** App(package name, another user's is written as "package name@user")→ occupies its task. */
    private val apps = HashMap<String, String>()
    /** The task that is waiting for other tasks releases App → the one it is waiting for App. */
    private val waiting = HashMap<String, String>()
    /** If a task releases the App it occupies, it will be incremented by one: the waiting task will take a look at it immediately without waiting for the next poll. */
    private val released = MutableStateFlow(0L)

    /** Occupy and check in the same lock; App is allowed to take over when it has been released or closed by another task. */
    @Synchronized
    fun reserveApp(packageName: String, owner: String, holderActive: (String) -> Boolean, stillUsed: () -> Boolean): Boolean {
        if (!appFree(packageName, owner, holderActive, stillUsed)) return false
        apps[packageName] = owner
        return true
    }

    /** [owner] Can it be occupied at this moment [packageName]: No one is occupying it, it is occupied by myself, the occupied task is no longer there or it is no longer used ([stillUsed] is false). Only checking but not accounting. */
    @Synchronized
    fun appFree(packageName: String, owner: String, holderActive: (String) -> Boolean, stillUsed: () -> Boolean): Boolean {
        val holder = apps[packageName]
        return holder == null || holder == owner || !holderActive(holder) || !stillUsed()
    }

    @Synchronized fun releaseOwner(owner: String) {
        waiting.remove(owner)
        if (apps.values.removeAll { it == owner }) released.value++
    }

    @Synchronized fun appHolder(packageName: String): String? = apps[packageName]

    /**
     * [owner] and so on [packageName] are released, up to [timeoutMs]. [free] is the complete judgment of the caller (in addition to registration, check whether there is it on other screens),
     * Watch it every [pollMs], and watch it again immediately when there is a task to release App. Just wait and don’t occupy it: wait until the caller arrives and then occupy or open it.
     *
     * Waiting for each other is not equal: occupying its task (finding all the way along "who is waiting for App in whose hand") and finally waiting for App in the hand of [owner],
     * Return [AppWait.WouldDeadlock]; Query and registration are in the same lock, and the two tasks start waiting at the same time. The one that comes later can see the one that came first.
     * [holderActive] Check whether the occupied task is still occupied (the absence is not counted as occupied).
     */
    suspend fun awaitApp(
        packageName: String, owner: String, timeoutMs: Long,
        holderActive: (String) -> Boolean, free: suspend () -> Boolean, pollMs: Long = POLL_MS,
    ): AppWait {
        if (!startWaiting(owner, packageName, holderActive)) return AppWait.WouldDeadlock
        try {
            return withTimeoutOrNull(timeoutMs) {
                while (!free()) {
                    val seen = released.value
                    withTimeoutOrNull(pollMs) { released.first { it != seen } }
                }
                AppWait.Free
            } ?: AppWait.TimedOut
        } finally {
            stopWaiting(owner)
        }
    }

    @Synchronized private fun startWaiting(owner: String, packageName: String, holderActive: (String) -> Boolean): Boolean {
        if (wouldDeadlock(owner, packageName, holderActive)) return false
        waiting[owner] = packageName
        return true
    }

    @Synchronized private fun stopWaiting(owner: String) {
        waiting.remove(owner)
    }

    /** Starting from the occupier of [packageName], follow "Whose hand is it waiting for App", then go back to [owner] to wait for each other. */
    private fun wouldDeadlock(owner: String, packageName: String, holderActive: (String) -> Boolean): Boolean {
        fun holderOf(pkg: String) = apps[pkg]?.takeIf(holderActive)
        var holder = holderOf(packageName)?.takeIf { it != owner } ?: return false
        val seen = HashSet<String>()
        while (seen.add(holder)) {
            val next = holderOf(waiting[holder] ?: return false) ?: return false
            if (next == owner) return true
            holder = next
        }
        return false
    }

    private companion object {
        /** App on other screens. If you turn it off yourself, it will not notify you here: Take another look after so long. */
        const val POLL_MS = 1_000L
    }
}
