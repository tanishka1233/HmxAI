package com.hmx.assistant.browser

/**
 * Where the web view of the browser page is hung. There is only one web page tag (placed in the process), but there may be several browser pages at the same time: App When there is more than one instance of the interface
 * (Another one is opened from notifications, desktop, and other App, covering the original one), each instance may be stopped on the browser page, and a container will be left for the web page.
 * A view can only be hung in one container at the same time. If it is hung in the wrong container (hanging it in the covered one), the user will see nothing.
 *
 * Rules: Hang the place where the container was last returned to the foreground ([started]) among the several places where the container is located, and the same new one will be taken later. After leaving that area, I moved to the rest of the room and returned to the front desk recently.
 * [close] Tells the caller whether it is the last place: the web page will be closed only when the last place is gone (and not screen switching). Leaving the browser page elsewhere will not close the web page that others are looking at.
 *
 * [C] is the container that holds the view, and [A] is the interface where this place is located (the view environment is changed to it when it is hung up). Only called on the main thread.
 */
class PageHosts<C : Any, A : Any> {
    /** A browser page. */
    class Host<C : Any, A : Any>(val activity: A) {
        /** This is the container reserved for the web page at the moment; when there is no open web page, it is null. */
        var container: C? = null
            internal set
        internal var startedAt = 0L
    }

    private val hosts = mutableListOf<Host<C, A>>()
    private var clock = 0L

    /** This is the browser page. */
    fun open(host: Host<C, A>) {
        if (host !in hosts) hosts += host
    }

    /** This point has left the browser page (or the interface is gone); returning true means that there is no other browser page. */
    fun close(host: Host<C, A>): Boolean {
        hosts.remove(host)
        host.container = null
        return hosts.isEmpty()
    }

    /** This is back to the front desk (visible). */
    fun started(host: Host<C, A>) {
        host.startedAt = ++clock
    }

    /** The container here is present or missing. */
    fun setContainer(host: Host<C, A>, container: C?) {
        host.container = container
    }

    /** The place where the view should hang: the one that has recently returned to the foreground among the several places on the browser page where there are containers; none is null. */
    fun target(): Host<C, A>? =
        hosts.withIndex().filter { it.value.container != null }
            .maxWithOrNull(compareBy<IndexedValue<Host<C, A>>>({ it.value.startedAt }, { it.index }))?.value
}
