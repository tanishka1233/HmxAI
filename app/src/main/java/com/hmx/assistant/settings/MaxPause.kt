package com.hmx.assistant.settings

import android.content.Context
import com.hmx.assistant.core.run.PauseFlag
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The persistent mark of "pause MAX" is shared by the entire process. This is the only source of truth: task services, timing, channels, tasks handed over by computers, workflow,
 * The watchdog and handover, automatic repair and pairing notifications of the built-in assistant only read it ([paused]) and do not save each; the Paused state of the built-in assistant is just its projection.
 * To change it, just go through [set]: write to the disk synchronously first, and then update the value in the memory after writing, so the process is killed at any time, and what is read after restarting is the last one written.
 * [set] will wait for the disk, do not increase it in the main thread (the pause page is switched to the IO thread via [com.hmx.assistant.task.MaxPauseControl].
 */
class MaxPause internal constructor(initial: Boolean, private val persist: (Boolean) -> Boolean) : PauseFlag {
    private val _state = MutableStateFlow(initial)
    /** Use it for places that need to change (interface, automatic repair "can you move at this moment"). */
    val state: StateFlow<Boolean> = _state.asStateFlow()

    override fun paused(): Boolean = _state.value

    /** If disk writing fails, false is returned, and the value in the memory remains unchanged. */
    @Synchronized
    fun set(paused: Boolean): Boolean {
        if (_state.value == paused) return true
        if (!persist(paused)) return false
        _state.value = paused
        return true
    }

    companion object {
        private const val PREFS = "mika_pause"
        private const val KEY_PAUSED = "paused"

        @Volatile private var instance: MaxPause? = null

        fun get(context: Context): MaxPause = instance ?: synchronized(this) {
            instance ?: run {
                val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                MaxPause(prefs.getBoolean(KEY_PAUSED, false)) { prefs.edit().putBoolean(KEY_PAUSED, it).commit() }
            }.also { instance = it }
        }
    }
}
