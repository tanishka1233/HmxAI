package com.hmx.assistant.core.workspace

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * `files/sandbox/` The owner of this tree: Anyone who wants to write in the tree must get permission here first. A copy in the process, given by App, is passed to the place to be written via the construction parameters.
 *
 * - [exclusive]: Change the structure of the tree, or delete the entire piece (install/unpack/change the root file system, reset, clear or delete the workspace; App in `SandboxDirs.exclusiveWrite`). No one else was writing when I got it.
 * - [shared]: Adding things to the existing tree (skill synchronization, running commands, downloading web pages, importing attachments). There can be many at the same time,
 * But it is mutually exclusive with [exclusive]: when the reset is halfway through, no one will create a directory in it (so the last rmdir will be ENOTEMPTY).
 *
 * When someone is waiting for [exclusive], the new [shared] is also queued behind it, and the reset will not be starved to death by a steady stream of commands.
 * If the same coroutine chain is already holding (either type), it will be released directly. Nested calls will not lock themselves.
 *
 * - [lease]: The resident process (stdio MCP server) in the sandbox uses shared. It can be taken as long as it lives, but it can be taken back:
 * [exclusive] As soon as the entry is obtained, all leases will be recovered (notify the holder to stop the process, and the license will be released on the spot), and will not be blocked by a permanent process for dozens of minutes;
 * A missed lease cannot prevent reset. After changing the root file system and clearing the workspace, the process cannot run anymore. It is better to stop it than to let it continue to run in the deleted directory.
 */
class SandboxTree {
    /** You need to get it to start: [shared] only holds it briefly, [exclusive] holds it the whole time, so new readers wait while writers queue. */
    private val entry = Mutex()
    /** There are [shared] locked while in use. */
    private val noShared = Mutex()
    private val count = Mutex()
    private var holders = 0

    /** Which trees does this coroutine chain hold permissions for at this moment? */
    private class Held(val trees: Set<SandboxTree>) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Held>
    }

    private suspend fun heldTrees() = currentCoroutineContext()[Held]?.trees.orEmpty()

    suspend fun <T> exclusive(block: suspend () -> T): T {
        val held = heldTrees()
        if (this in held) return block()
        return entry.withLock {
            revokeLeases()
            noShared.withLock { withContext(Held(held + this)) { block() } }
        }
    }

    /** Registered leases (including those still queued); [exclusive] will be withdrawn one by one while holding [entry]. */
    private val leases = LinkedHashSet<Lease>()

    /**
     * A long-held shared lease, released on [Lease.close]. When [exclusive] needs it, call [onRevoke] first (on the IO thread; it may block waiting for the process to exit)
     * Release the permission again; thereafter the holder will continue close without error. If it is withdrawn during the queuing period, it will be picked up again after the [exclusive] time. The handed-in lease has not been withdrawn when you get it.
     * Things that the holder starts after getting the lease must be checked by himself [Lease.revoked]: The withdrawal may fall right between getting it and starting it.
     */
    suspend fun lease(onRevoke: () -> Unit): Lease {
        check(this !in heldTrees()) { "lease() must not be called while holding the tree" }
        while (true) {
            val lease = Lease(onRevoke)
            // Register first and then queue up: You can also collect the leases that are queued at the entrance. There will be no gap in getting the permit but not registering, blocking the reset.
            synchronized(leases) { leases += lease }
            val acquired = CompletableDeferred<Boolean>()
            val holder = CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
                try {
                    shared {
                        acquired.complete(lease.markHeld())
                        lease.released.await()
                    }
                } finally {
                    synchronized(leases) { leases -= lease }
                    acquired.complete(false)
                }
            }
            val ok = try {
                acquired.await()
            } catch (e: Throwable) {
                lease.close()
                holder.cancel()
                throw e
            }
            if (ok) return lease
        }
    }

    private suspend fun revokeLeases() {
        val all = synchronized(leases) { leases.toList() }
        if (all.isEmpty()) return
        withContext(Dispatchers.IO + NonCancellable) { for (l in all) l.revoke() }
    }

    /** See [lease]. */
    class Lease internal constructor(private val onRevoke: () -> Unit) : java.io.Closeable {
        internal val released = CompletableDeferred<Unit>()
        private var held = false

        /** It has been withdrawn by [exclusive]; after the withdrawal, the permission has been released, and the holder should not write in the tree anymore. */
        @Volatile var revoked = false
            private set

        /** When getting permission: Return false which has been previously withdrawn. */
        internal fun markHeld(): Boolean = synchronized(this) { if (revoked) { released.complete(Unit); false } else { held = true; true } }

        internal fun revoke() {
            val wasHeld = synchronized(this) {
                if (revoked || released.isCompleted) return
                revoked = true
                held
            }
            // If you are still in line, there is no need to stop: it will be picked up again after this time.
            if (wasHeld) runCatching { onRevoke() }
            released.complete(Unit)
        }

        override fun close() { released.complete(Unit) }
    }

    suspend fun <T> shared(block: suspend () -> T): T {
        val held = heldTrees()
        if (this in held) return block()
        entry.withLock { count.withLock { if (holders++ == 0) noShared.lock() } }
        try {
            return withContext(Held(held + this)) { block() }
        } finally {
            withContext(NonCancellable) { count.withLock { if (--holders == 0) noShared.unlock() } }
        }
    }
}
