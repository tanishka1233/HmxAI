package com.hmx.assistant.voicecall

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The sound-producing device for voice calls. Speaker is played externally; Earpiece/Wired/Bluetooth are both "private listening devices" (the sound is not played externally). */
enum class RouteDevice { Speaker, Earpiece, Wired, Bluetooth }

/**
 * Hands-free routing decisions, pure functions, fully testable.
 *
 * Strategy, three states [speakerRequested]:
 * - `true` (User needs to be hands-free): Use the speaker when present, and return to private mode when not present.
 * - `false` (User turns off hands-free): Optimal privacy - wired > Bluetooth > earpiece, only leave speaker (tablet form) if no private device is available.
 * - `null` (not yet expressed, automatic): Wired > Bluetooth > Speaker - the plugged-in headset is almost always the one that the user has just connected and takes over directly;
 * No one is listening to the assistant, so it automatically skips the earpiece.
 * The decision itself has nothing to do with SDK: [sdkInt] only shunts at the landing level (API 31+ setCommunicationDevice, following speakerphone switches),
 * Parameters are retained in the signature so that the call site does not have to write a separate branch.
 */
fun chooseRoute(available: List<RouteDevice>, sdkInt: Int, speakerRequested: Boolean?): RouteDevice {
    val set = available.toSet()
    if (speakerRequested == true && RouteDevice.Speaker in set) return RouteDevice.Speaker
    when {
        RouteDevice.Wired in set -> return RouteDevice.Wired
        RouteDevice.Bluetooth in set -> return RouteDevice.Bluetooth
    }
    return when {
        speakerRequested == false && RouteDevice.Earpiece in set -> RouteDevice.Earpiece
        RouteDevice.Speaker in set -> RouteDevice.Speaker
        RouteDevice.Earpiece in set -> RouteDevice.Earpiece
        else -> RouteDevice.Speaker
    }
}

/**
 * Hands-free routing of calls: Put [chooseRoute] decisions down to system audio.
 *
 * - API 31+:setCommunicationDevice Exact selection; hang up clearCommunicationDevice Restore default.
 * - API 29–30:speakerphone switch (the selection of private devices is automatically completed by the system according to the connection status); hang up and restore the switch status before the call.
 * - The selected state always reads the actual communication device of the system ([route] only reflects the system reading and does not record its own intention).
 * - AudioDeviceCallback Hot plug: Re-decision and application when equipment is added or removed.
 *
 * Assembly sequence: first let the call audio implementation enter MODE_IN_COMMUNICATION([VoiceCallAudio.requestCallAudio]), then [begin];
 * To hang up, first [end] restore routing, and then abandonCallAudio exit mode. This class doesn't touch audio mode and focus (that's VoiceCallAudio's territory).
 */
// isSpeakerphoneOn/isWiredHeadsetOn/isBluetoothScoOn is deprecated, but they are the only way to implement API 29–30, 31+ don’t go here
@Suppress("DEPRECATION")
class VoiceCallAudioRoute(context: Context) {
    private val manager = context.applicationContext.getSystemService(AudioManager::class.java)

    private val _route = MutableStateFlow(RouteDevice.Speaker)
    /** The currently effective sound device reads the actual status of the system, which is not "the status we want". */
    val route: StateFlow<RouteDevice> = _route

    private val lock = Any()
    private var active = false
    private var speakerRequested: Boolean? = null // unset: automatic — a plugged-in headset takes over, otherwise speaker (see chooseRoute)
    private var legacySpeakerBefore = false

    private val hotPlug = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
    }

    /** Call starts: Takes over routing and registers hotplug listening. Repeatable call (idempotent); [speaker] is only given by the hands-free switch on the interface. */
    fun begin(speaker: Boolean? = null) {
        synchronized(lock) {
            if (!active) {
                active = true
                legacySpeakerBefore = manager.isSpeakerphoneOn
                manager.registerAudioDeviceCallback(hotPlug, null)
            }
            speakerRequested = speaker
        }
        refresh()
    }

    /** Hands-free switch: Request to go out or return to private device. */
    fun setSpeakerRequested(requested: Boolean) {
        synchronized(lock) { speakerRequested = requested }
        refresh()
    }

    /** Hang up: Restore the route before the call and remove the hot plug monitoring. Can be called repeatedly (idempotent). */
    fun end() {
        synchronized(lock) {
            if (!active) return
            active = false
            manager.unregisterAudioDeviceCallback(hotPlug)
            runCatching {
                if (Build.VERSION.SDK_INT >= 31) {
                    manager.clearCommunicationDevice()
                } else {
                    manager.isSpeakerphoneOn = legacySpeakerBefore
                }
            }
        }
    }

    /** After hot plugging or external routing change: Re-decision, application, and flash the actual selected state of the system into [route]. */
    private fun refresh() {
        val decision = synchronized(lock) {
            if (!active) return
            val available = availableDevices()
            available to chooseRoute(available, Build.VERSION.SDK_INT, speakerRequested)
        }
        applyLocked(desired = decision.second, available = decision.first)
    }

    private fun applyLocked(desired: RouteDevice, available: List<RouteDevice>) {
        if (Build.VERSION.SDK_INT >= 31) {
            val current = manager.communicationDevice
            if (routeOf(current) != desired) {
                val target = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { routeOf(it) == desired }
                if (target == null || !manager.setCommunicationDevice(target)) {
                    // The target device has just been unplugged/the system refuses to select: stay on the system default, and read the selected state as it is
                }
            }
        } else {
            val wantSpeaker = desired == RouteDevice.Speaker
            if (manager.isSpeakerphoneOn != wantSpeaker) {
                runCatching { manager.isSpeakerphoneOn = wantSpeaker }
            }
        }
        _route.value = readSystemRoute(available)
    }

    /** The current actual communication device of the system; when the communication device cannot be read, the default is pushed according to the available set (the handset defaults to the handset if it is present, otherwise the speaker). */
    private fun readSystemRoute(available: List<RouteDevice>): RouteDevice {
        if (Build.VERSION.SDK_INT >= 31) {
            routeOf(manager.communicationDevice)?.let { return it }
            return if (RouteDevice.Earpiece in available) RouteDevice.Earpiece else RouteDevice.Speaker
        }
        return when {
            manager.isSpeakerphoneOn -> RouteDevice.Speaker
            manager.isWiredHeadsetOn -> RouteDevice.Wired
            manager.isBluetoothScoOn -> RouteDevice.Bluetooth
            RouteDevice.Earpiece in available -> RouteDevice.Earpiece
            else -> RouteDevice.Speaker
        }
    }

    private fun availableDevices(): List<RouteDevice> =
        manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).mapNotNull { routeOf(it) }.distinct()

    private companion object {
        fun routeOf(device: AudioDeviceInfo?): RouteDevice? = when (device?.type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> RouteDevice.Speaker
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> RouteDevice.Earpiece
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            -> RouteDevice.Wired
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_HEARING_AID,
            -> RouteDevice.Bluetooth
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY,
            -> RouteDevice.Wired
            else -> null
        }
    }
}
