package com.hmx.assistant.cap.phone.a11y

import android.content.Context
import com.hmx.assistant.core.screen.uistate.SplashMemory
import java.util.concurrent.ConcurrentHashMap

/**
 * Each App screen "skip" button id memorized on this phone (see [SplashMemory]) is stored in a small SharedPreferences of this phone.
 * The key is the package name and the value is newline separated id. The screen of MAX is shared with the user's own screen; what has been read is retained in the memory, and the disk is not touched when opening App.
 */
internal class SplashButtons private constructor(context: Context) : SplashMemory {
    private val prefs = context.getSharedPreferences("splash_buttons", Context.MODE_PRIVATE)
    private val cache = ConcurrentHashMap<String, List<String>>()

    override fun ids(pkg: String): List<String> = cache.getOrPut(pkg) {
        prefs.getString(pkg, null)?.split('\n')?.filter(String::isNotBlank).orEmpty()
    }

    override fun remember(pkg: String, id: String) {
        val now = (listOf(id) + ids(pkg)).distinct().take(MAX_IDS)
        if (now == ids(pkg)) return
        cache[pkg] = now
        prefs.edit().putString(pkg, now.joinToString("\n")).apply()
    }

    companion object {
        /** Each App can remember at most a few: the same App uses several advertisements SDK in rotation, and the buttons id are different; if you remember too many, you have to check several times in each round. */
        const val MAX_IDS = 3

        @Volatile private var instance: SplashButtons? = null
        fun of(context: Context): SplashButtons =
            instance ?: synchronized(this) { instance ?: SplashButtons(context.applicationContext).also { instance = it } }
    }
}
