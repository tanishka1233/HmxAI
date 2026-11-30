package com.hmx.assistant.cap.web.cdp

import com.hmx.assistant.core.cap.web.cdp.CdpTargetInfo

/** The correspondence between the label and the DevTools target: first write the mark in the label, and then evaluate the candidate targets one by one to find it. */
object TargetMatch {
    /** Put the marked global variable name on the page; delete it after finding it. */
    const val KEY = "__mikaDevtoolsMark"

    fun markScript(marker: String): String = "window['$KEY']='$marker';1"
    const val READ_SCRIPT = "window['$KEY']||''"
    const val CLEAR_SCRIPT = "delete window['$KEY'];1"

    /**
     * Targets to try one by one: as long as the page is not connected to other clients (with webSocketDebuggerUrl) and is not claimed by other tags;
     * If the URL and the current URL of the label are the same, it will be ranked first (most likely it will be).
     */
    fun candidates(targets: List<CdpTargetInfo>, claimed: Set<String>, tabUrl: String?): List<CdpTargetInfo> =
        targets.filter { it.type == "page" && it.webSocketDebuggerUrl != null && it.id !in claimed }
            .sortedBy { if (!tabUrl.isNullOrEmpty() && it.url == tabUrl) 0 else 1 }

    fun isMarker(value: String?, marker: String): Boolean = marker.isNotEmpty() && value == marker
}
