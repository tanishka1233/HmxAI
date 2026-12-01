package com.hmx.assistant.core.mcp

import com.hmx.assistant.core.remote.RemoteAccess
import kotlinx.serialization.json.Json
import com.hmx.assistant.core.remote.RemoteTaskApi
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Computer connection via USB: Open the computer with adb and only monitor on the local loopback. The computer connects via `adb forward`.
 * Here is the agreement with the computer: the content of the connection information file and the script running on the computer. Only use the commands in the original Android version sh and toybox.
 */
object McpUsb {
    /** The connection information file name is placed in the external file directory of App: from Android 11 onwards, other App cannot read it, and the computer has been debugged by USB to read it as shell. */
    const val INFO_FILE = "mcp-usb.json"

    /** The name of the script file running on the computer is put together with the "Start with Computer" script. */
    const val SCRIPT = "connect-computer.sh"

    private val pretty = Json { prettyPrint = true }

    /**
     * Connection information: MCP on the computer. The address and request header to be filled in by the client, plus the port forwarding to be run first.
     * [boot] is the number of this boot (the same as `settings get global boot_count` read in shell), and the script recognizes that it is not an old file left after the last boot.
     */
    fun info(port: Int, token: String, boot: String): String = pretty.encodeToString(
        kotlinx.serialization.json.JsonObject.serializer(),
        buildJsonObject {
            put("api_version", 1)
            put("api_url", "http://127.0.0.1:$port${RemoteTaskApi.ROOT}")
            put("transport", "streamable-http")
            put("url", "http://127.0.0.1:$port${McpRpc.PATH}")
            putJsonObject("headers") { put("Authorization", "Bearer $token") }
            put("token", token)
            put("port", port)
            put("forward", forward(port))
            put("boot", boot)
        },
    ) + "\n"

    /** The command on the computer to transfer the local port to the loopback port of the mobile phone; it must be run again after unplugging and plugging in the data cable. */
    fun forward(port: Int) = "adb forward tcp:$port tcp:$port"

    /**
     * The computer is debugged and run by USB script (`adb shell sh <scriptPath>`, add `off` at the end when shutting down). Without any password or token, you can leave it there forever.
     * Open: First run the "Start with computer" script [helperScript](start it if the phone helper is not running, otherwise just say a word),
     * Then start the front-end service [component] and action [onAction] of shell as shell, wait until the connection information file [infoPath] for this startup is written, and type it out.
     * Turn off: start the same service, action [offAction], wait for the connection information file to be deleted (the token will be invalidated accordingly).
     * Does not run when the identity is not shell: The service only accepts callers with shell level permissions, ordinary App cannot activate it.
     */
    fun script(scriptPath: String, helperScript: String, infoPath: String, component: String, onAction: String, offAction: String, port: Int): String {
        val again = "adb shell sh $scriptPath"
        return """
            |#!/system/bin/sh
            |# Written by MAX. Lets AI tools on a computer use MAX over USB: $again   (turn off: $again off)
            |if [ "${'$'}(id -u)" != "2000" ]; then
            |  echo "Run this from a computer over USB: $again"
            |  exit 1
            |fi
            |info=${quote(infoPath)}
            |if [ "${'$'}1" = "off" ]; then
            |  out=${'$'}(am start-foreground-service -n ${quote(component)} -a ${quote(offAction)} 2>&1)
            |  case "${'$'}out" in *rror*|*xception*) echo "${'$'}out"; exit 1 ;; esac
            |  i=0
            |  while [ -f "${'$'}info" ]; do
            |    i=${'$'}((i + 1))
            |    if [ ${'$'}i -gt 10 ]; then echo "MAX did not confirm. Open MAX > Settings > Computer access (MCP) and turn off USB there."; exit 1; fi
            |    sleep 1
            |  done
            |  echo "Computer access over USB is off. The old token no longer works."
            |  exit 0
            |fi
            |if [ -f ${quote(helperScript)} ]; then
            |  sh ${quote(helperScript)} || echo "Phone control is not ready yet; tasks that operate apps wait until it is."
            |fi
            |boot=${'$'}(settings get global boot_count 2>/dev/null)
            |out=${'$'}(am start-foreground-service -n ${quote(component)} -a ${quote(onAction)} 2>&1)
            |case "${'$'}out" in *rror*|*xception*) echo "${'$'}out"; echo "Is MAX installed and up to date?"; exit 1 ;; esac
            |i=0
            |until grep -q "\"boot\": *\"${'$'}boot\"" "${'$'}info" 2>/dev/null; do
            |  i=${'$'}((i + 1))
            |  if [ ${'$'}i -gt 15 ]; then echo "MAX did not open the connection. Open MAX > Settings > Computer access (MCP) to see why, then run this again."; exit 1; fi
            |  sleep 1
            |done
            |echo "Computer access over USB is on. On the computer, run: ${forward(port)}"
            |echo "Then add this MCP server (Streamable HTTP) to your AI tool:"
            |cat "${'$'}info"
            |""".trimMargin()
    }

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
}
