package com.hmx.assistant.core.tool

import com.hmx.assistant.core.safety.gate.gateTargetOf
import com.hmx.assistant.core.safety.gate.GateTarget
import com.hmx.assistant.core.calls.PhoneCallPort
import com.hmx.assistant.core.calls.PhoneCallTask
import com.hmx.assistant.core.model.Part
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import com.hmx.assistant.core.testing.WEB_SCRIPT_TOOL
import com.hmx.assistant.core.assembly.toolDispatcher
import com.hmx.assistant.core.assembly.allTools
import com.hmx.assistant.core.cap.audio.AudioPort
import com.hmx.assistant.core.cap.image.ImagePort
import com.hmx.assistant.core.cap.image.SavedImage
import com.hmx.assistant.core.cap.image.StoredImage
import com.hmx.assistant.core.cap.transcribe.TranscribePort
import com.hmx.assistant.core.cap.transcribe.Transcript
import com.hmx.assistant.core.model.GeneratedImage
import com.hmx.assistant.core.model.ImageCapabilities
import com.hmx.assistant.core.model.ImageReference
import com.hmx.assistant.core.model.ImageRequest
import com.hmx.assistant.core.model.ImageResponse
import com.hmx.assistant.core.model.SavedAudio
import com.hmx.assistant.core.model.StoredAudio
import com.hmx.assistant.core.model.TtsCapabilities
import com.hmx.assistant.core.model.TtsRequest
import com.hmx.assistant.core.model.TtsResponse
import com.hmx.assistant.core.testing.SANDBOX_TOOLS
import com.hmx.assistant.core.testing.WEB_TOOLS

/** The classification derived from the risk declared by the tool is the same as the list by name before changing to the declaration; the two sets of screen tools for mobile phones and web pages each have the same verb. */
class ToolRiskTest {
    private fun both(vararg verbs: String) = verbs.flatMap { listOf("phone_$it", "web_$it") }.toSet()

    /** It turns out that I have to go through the tool list of the lock screen/pause level. */
    private val oldWriting = both("tap", "scroll", "swipe", "type_text", "clear_text", "back", "press_key", "diagnose") + setOf(
        "phone_launch_app", "phone_share_text", "phone_share_audio", "phone_share_image", "phone_share_video", "phone_gesture", "phone_sms_login", "hand_to_user",
        "phone_set_alarm", "phone_set_timer", "phone_show_alarms", "phone_add_calendar_event", "phone_set_wheel",
        "web_navigate", "web_tabs", "web_upload", "web_interact", "web_site_mode", "phone_open_link", "web_keep_open", "phone_app_after_task",
    )
    private val oldSandbox = setOf("run_command", "run_bundled_script", "read_file", "write_file", "search_files", "share_file", "view_image", "list_folder_files")
    private val oldWeb = setOf(
        "web_navigate", "web_read_page", "web_evaluate_js", "web_run_site_command", "web_tabs", "web_downloads", "web_upload",
        "web_site_mode", "web_script", "web_interact", "web_capture", "web_wait_for", "web_keep_open",
    ) + both("observe", "list_elements", "screenshot", "describe", "find_visually", "tap", "scroll", "swipe",
        "type_text", "clear_text", "back", "press_key", "diagnose").filter { it.startsWith("web_") }
    private val names = allTools().map { it.name }

    @Test fun writingToolsDerivedFromRisk() {
        assertEquals(oldWriting, names.filter { isWritingTool(it, JsonObject(emptyMap())) }.toSet())
    }

    @Test fun groupsMatchOldNameSets() {
        assertEquals(oldSandbox, names.filter(::isSandboxTool).toSet())
        assertEquals(oldSandbox, SANDBOX_TOOLS)
        assertEquals(oldWeb, WEB_TOOLS)
    }

    private object NoVideoPort : com.hmx.assistant.core.cap.video.VideoPort {
        override suspend fun info(path: String) = com.hmx.assistant.core.cap.video.VideoInfo(path, null, 0, 0, "video/mp4", 0, false)
        override suspend fun frames(path: String, count: Int) = emptyList<com.hmx.assistant.core.cap.video.VideoFrame>()
        override suspend fun saveToMovies(path: String, name: String?) = com.hmx.assistant.core.cap.video.SavedVideo("Movies/MAX/x.mp4", "content://x", 0)
    }

    private object NoVideoGeneration : com.hmx.assistant.core.cap.video.VideoGenerationPort {
        override val modelName = "test-video"
        override val capabilities = com.hmx.assistant.core.model.VideoCapabilities()
        override suspend fun generate(
            request: com.hmx.assistant.core.cap.video.VideoGenerationRequest,
            onStage: suspend (com.hmx.assistant.core.model.VideoJobStage) -> Unit,
        ) =
            com.hmx.assistant.core.cap.video.VideoTake("/workspace/out/video/x.mp4", null, 0, 0, null)
    }

    private object NoTranscribePort : TranscribePort {
        override suspend fun transcribe(path: String, language: String?) = Transcript("")
    }

    private object NoAudioPort : AudioPort {
        override val modelName = "test-voice"
        override val capabilities = TtsCapabilities(maxChars = 100, formats = setOf("wav"))
        override suspend fun synthesize(request: TtsRequest) = TtsResponse(ByteArray(0), "audio/wav")
        override suspend fun store(response: TtsResponse, nameHint: String?, text: String) = StoredAudio("/workspace/out/audio/x.wav", 0, "audio/wav")
        override suspend fun saveToMusic(path: String, name: String?) = SavedAudio("Music/MAX/x.wav", "content://x", 0)
        override suspend fun speak(request: TtsRequest) {}
    }

    private object NoImagePort : ImagePort {
        override val modelName = "test-image"
        override val capabilities = ImageCapabilities(supportsEdit = true, maxReferences = 1, maxCount = 1)
        override suspend fun generate(request: ImageRequest) = ImageResponse(emptyList())
        override suspend fun readReference(path: String) = ImageReference(ByteArray(0), "image/png")
        override suspend fun store(image: GeneratedImage, nameHint: String?, prompt: String) = StoredImage("/workspace/out/images/x.png", 0, 0, 0)
        override suspend fun saveToGallery(path: String, name: String?) = SavedImage("Pictures/MAX/x.png", "content://x", 0)
    }

    @Test fun readCallsRefuseWhatTheOldListsRefused() = runTest {
        val refused = oldWriting + oldSandbox + WEB_SCRIPT_TOOL +
            setOf("phone_find", "phone_collect", "phone_dialog", "phone_run", "do_each", "phone_system_command", "phone_calendar_bulk_insert", "schedule_task", "spawn_agent", "settings_set", "root_run_command", "web_search",
                "mika_open_screen", "mika_open_file", "mika_notify", "mika_copy",
                "mika_open_in_browser", "mika_search_in_browser", "mika_login_site", "mika_confirm_login", "mika_favorites",
                "phone_call_state", "phone_call_dial", "phone_call_answer", "phone_call_hangup", "phone_call_takeover",
                "list_device_files", "copy_device_file", "search_device_files", "list_device_directory_hints", "update_device_directory_description",
                "audio_generate", "audio_save", "audio_transcribe", "speak",
                "image_generate", "image_edit", "image_save",
                "video_frames", "video_info", "video_save", "video_generate", "wechat_send_owner")
        assertEquals(refused, allTools().filter { !it.readOnly }.map { it.name }.toSet())
        // root Commands and call tools are only registered when a port is given: one for each, all tools are
        val d = toolDispatcher(FakeScreen(), audio = NoAudioPort, audioSaveEnabled = true, audioSpeakTool = true, transcribe = NoTranscribePort,
            image = NoImagePort, imageSaveEnabled = true, video = NoVideoPort, videoGeneration = NoVideoGeneration, root = object : com.hmx.assistant.core.cap.root.RootPort {
            override suspend fun run(command: String, timeoutMs: Long) = com.hmx.assistant.core.cap.root.RootRun.Unavailable
        }, deviceFiles = object : com.hmx.assistant.core.cap.devicefiles.DeviceFilesPort {
            override suspend fun search(query: com.hmx.assistant.core.workspace.DeviceFileSearchQuery): com.hmx.assistant.core.workspace.DeviceFileSearchResult = error("read call reached device files")
            override suspend fun list(path: String?, cursor: String?, limit: Int): com.hmx.assistant.core.cap.devicefiles.DeviceFilePage = error("read call reached device files")
            override suspend fun importFile(path: String, workspace: String): com.hmx.assistant.core.workspace.DeviceFileImport = error("read call reached device files")
        }, phoneCalls = object : PhoneCallPort {
            override suspend fun state() = JsonObject(emptyMap())
            override suspend fun dial(number: String, simId: String?, task: PhoneCallTask?, ownerConversationId: String?) = JsonObject(emptyMap())
            override suspend fun answer(callId: String) = JsonObject(emptyMap())
            override suspend fun hangup(callId: String) = JsonObject(emptyMap())
            override suspend fun takeover() = JsonObject(emptyMap())
        }, wechatOwner = com.hmx.assistant.core.cap.wechat.WechatOwnerPort {
            com.hmx.assistant.core.cap.wechat.WechatOwnerResult(com.hmx.assistant.core.cap.wechat.WechatOwnerResult.Status.Unavailable)
        })
        for (name in names) {
            val r = d.executeRead(Part.ToolCall("c", name, "{}")).content
            assertEquals(name, name in refused, r["error"] == JsonPrimitive("not_a_read"))
        }
    }

    @Test fun externalToolsDeclareHowTheirTargetIsJudged() {
        for (t in allTools()) assertEquals(t.name, t.risk == Risk.External, t.gateTarget != null || t.approvalRisk != null)
        assertEquals(both("tap", "type_text", "press_key", "swipe", "scroll") + setOf("web_interact", "web_upload", "schedule_task",
            "mika_open_in_browser", "mika_search_in_browser", "mika_login_site"),
            allTools().filter { it.risk == Risk.External }.map { it.name }.toSet())
    }

    /**
     * Originally needsCheck / classify were divided into several branches by name, but now they are divided according to declared goals; the judgment method of each branch has not changed.
     * The mapping from name to target is the same as before, and the judgment result is the same (the specific situation is covered by IrreversibleDetectorTest).
     */
    @Test fun gateTargetsMatchOldNameBranches() {
        val perVerb = mapOf("tap" to GateTarget.Tap, "type_text" to GateTarget.Enter, "press_key" to GateTarget.Key, "swipe" to GateTarget.Swipe, "scroll" to GateTarget.Swipe)
        val old = perVerb.flatMap { (v, g) -> listOf("phone_$v" to g, "web_$v" to g) }.toMap() +
            mapOf("web_upload" to GateTarget.FileControl, "web_interact" to GateTarget.Interact)
        for (t in allTools().map { it.name } + "do_steps" + "unknown") assertEquals(t, old[t], gateTargetOf(t))
    }

    @Test fun everyToolHasAUniqueKnownName() {
        assertEquals(names.size, names.toSet().size)
    }
}
