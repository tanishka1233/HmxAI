package com.hmx.assistant.voice.ondevice

import com.hmx.assistant.voice.model.SttBinding
import com.hmx.assistant.voice.model.SttProtocol
import com.hmx.assistant.voice.model.VoiceAccount
import com.hmx.assistant.voice.model.VoiceCapability
import com.hmx.assistant.voice.model.VoiceModel
import com.hmx.assistant.voice.model.VoiceModelOrigin
import com.hmx.assistant.voice.model.VoiceModelRef
import com.hmx.assistant.voice.model.VoiceService

/**
 * What the installed voice packages look like in the voice directory: Under fixed service [SERVICE], each package has a model (model id is package id).
 * The directory snapshot is stored like other models (unlike android-system, which is temporarily generated each time), and no special processing is required for the backup chain and arrangement rules;
 * Models and selections are retained when the file is not available, using the [com.hmx.assistant.voice.model.VoiceModelError.PackMissing].
 */
object OnDeviceCatalog {
    const val SERVICE_ID = "on-device"
    val SERVICE = VoiceService(SERVICE_ID, "On-device", VoiceAccount.None)

    fun model(entry: VoicePackEntry): VoiceModel = VoiceModel(
        serviceId = SERVICE_ID,
        id = entry.id,
        displayName = entry.displayName,
        stt = SttBinding(SttProtocol.OnDevice, endpoint = entry.id),
        origin = VoiceModelOrigin.Builtin,
    )

    fun ref(packId: String): VoiceModelRef = VoiceModelRef(SERVICE_ID, packId, VoiceCapability.STT)

    fun isOnDevice(ref: VoiceModelRef): Boolean = ref.serviceId == SERVICE_ID
}
