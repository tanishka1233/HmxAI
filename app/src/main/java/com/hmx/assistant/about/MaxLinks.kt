package com.hmx.assistant.about

import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import java.net.URLEncoder

/** MAX The external addresses are all here: warehouse, issues, and two sources for checking and updating. When changing the address, only change this part. */
object MaxLinks {
    /** Canonical source repository and issue tracker. */
    const val REPO = "https://github.com/tanishka1233/HmxAI"
    const val REPO_LABEL = "github.com/tanishka1233/HmxAI"
    const val README = "$REPO#readme"
    /**
     * Distribution channel for update checks and APK downloads. The canonical repository does not publish
     * GitHub Releases yet, so this intentionally points at the verified upstream release channel that has the
     * actual APK and voice-model assets. Move it to [REPO] only after that repository publishes equivalent releases.
     */
    const val RELEASES = "https://github.com/wangzan101/Mika/releases"
    const val NEW_ISSUE = "$REPO/issues/new"
    const val X = REPO
    const val X_HANDLE = "HMXPANEL"
    /** To check for updates, please only ask the GitHub publishing page (no login required, limited number of times per hour). */
    const val LATEST_RELEASE_API = "https://api.github.com/repos/wangzan101/Mika/releases/latest"

    /** When giving feedback, pre-fill in the device and version information of the problem template. */
    data class Device(
        val manufacturer: String,
        val model: String,
        val androidRelease: String,
        val sdk: Int,
        val versionName: String,
        val build: String,
    )

    /** Pre-filled question text: three lines of model, Android version, and MAX version. Leave a few blank paragraphs below for the user to write. */
    fun issueBody(d: Device): String {
        val model = if (d.model.startsWith(d.manufacturer, ignoreCase = true)) d.model else "${d.manufacturer} ${d.model}"
        return buildString {
            append(tr(R.string.issue_body, model.trim(), d.androidRelease, d.sdk, d.versionName, d.build))
        }
    }

    /** Create the address of the new question, leave the title blank, and pre-fill the text; the parameters are encoded as URL (spaces are written as %20). */
    fun issueUrl(d: Device): String = "$NEW_ISSUE?title=&body=${encode(issueBody(d))}"

    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
