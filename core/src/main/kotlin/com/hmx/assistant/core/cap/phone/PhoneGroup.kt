package com.hmx.assistant.core.cap.phone

import com.hmx.assistant.core.screen.uistate.ScreenFamily
import com.hmx.assistant.core.screen.uistate.tools.ScreenTool
import com.hmx.assistant.core.tool.AgentTool

/** The id of the mobile phone's capabilities is also the prefix of the name of the set of tools on the mobile phone. */
const val PHONE = "phone"

/** The snapshotId for mobile phone screen reading starts with it (both the random number and the stable number of the port). You can tell by looking at the number that it belongs to the mobile phone. */
const val PHONE_SNAPSHOT_PREFIX = "p"

/** The set of screen tools on the mobile phone: the experience route only remembers the methods on the mobile phone. */
internal val PHONE_FAMILY = ScreenFamily(PHONE, snapshotPrefix = PHONE_SNAPSHOT_PREFIX, routable = true, sandboxCallable = true, ownPrompts = setOf("observe", "back", "scroll", "type_text", "clear_text"))

/** Tools specific to mobile phones. */
internal interface PhoneTool : AgentTool {
    override val capability: String get() = PHONE
    override val sandboxCallable: Boolean get() = true
}

/**
 * A set of mobile phones: a set of screen tools (screen reading, picture viewing, point, slide, input, keystrokes, diagnostic screen), plus listing, opening App and links,
 * Mark the end of the task App to leave it on or off, and set the alarm clock, timer, schedule, and scroll wheel through the system's standard interface. In the order issued to the model.
 */
internal object PhoneGroup {
    val tools: List<AgentTool> = ScreenTool.of(PHONE_FAMILY) + listOf(
        PhoneQuery, PhoneFind, PhoneExtract, PhoneCollect, PhoneWait, PhoneEventTool,
        PhoneDialog, PhoneGesture, PhoneSmsLogin, SetWheel, PhoneRun, DoEach, PhoneCommand, ListApps, LaunchApp, AppAfterTask, ShareText, ShareAudio, ShareImage, ShareVideo, OpenLink,
        SetAlarm, SetTimer, ShowAlarms, AddCalendarEvent, BulkAddCalendarEvents,
    )
}
