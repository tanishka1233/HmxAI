package com.hmx.assistant.shell

import androidx.annotation.Keep
import com.hmx.assistant.cap.phone.shell.ScreenInspect

/**
 * The entrance to the read-only screen: the full name is written in the command CLI(`mika screen`) on the computer side and will not be renamed with internal reconstruction; it is implemented in the mobile phone capability.
 * `CLASSPATH=<base.apk> app_process /system/bin com.hmx.assistant.shell.ScreenInspectMain`
 */
@Keep
object ScreenInspectMain {
    @JvmStatic
    fun main(args: Array<String>) = ScreenInspect.main(args)
}
