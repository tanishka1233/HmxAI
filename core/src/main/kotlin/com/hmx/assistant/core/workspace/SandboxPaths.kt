package com.hmx.assistant.core.workspace

import java.io.File
import java.nio.file.Files

/** The model only sees paths in the sandbox; here it is normalized and judged to be out of bounds. */
object SandboxPaths {
    const val WORKSPACE = "/workspace"
    const val SKILLS = "/opt/mika/skills"
    /** The MCP package cache shared by each workspace and writable by the sandbox (only written by the command through binding mounting, not shared by the bridge of normalize/isWritable). */
    const val MCP_CACHE = "/opt/mika/mcp-cache"

    /** Single file name: does not contain path separators, control characters, format characters (rewriting direction, zero width, etc., which can make the displayed name inconsistent with the actual one) and line/paragraph separators. */
    fun plainName(n: String): Boolean =
        n.isNotEmpty() && '/' !in n && '\\' !in n && n != "." && n != ".." &&
            n.codePoints().noneMatch(::hiddenChar)

    /** Control characters, format characters (Cf) and U+2028/U+2029. */
    fun hiddenChar(cp: Int): Boolean =
        Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT.toInt() || cp == 0x2028 || cp == 0x2029

    /** Relative paths are based on [cwd]; normalization does not return null under [WORKSPACE] or [SKILLS]. */
    fun normalize(path: String, cwd: String = WORKSPACE): String? {
        if (path.isEmpty() || '\u0000' in path) return null
        val parts = ArrayDeque<String>()
        for (seg in (if (path.startsWith("/")) path else "$cwd/$path").split('/')) when (seg) {
            "", "." -> Unit
            ".." -> parts.removeLastOrNull() ?: return null
            else -> parts.addLast(seg)
        }
        val n = "/" + parts.joinToString("/")
        return n.takeIf { under(it, WORKSPACE) || under(it, SKILLS) }
    }

    /** Only the workspace is writable; the skills directory is read-only. */
    fun isWritable(normalized: String): Boolean = under(normalized, WORKSPACE)

    /**
     * [sandboxRel] under [root]; check symbolic links section by section: those pointing outside [root] and the target does not exist (you can’t tell where it will end up when you write it down) are all null,
     * The final canonicalFile must also still be under [root].
     */
    fun resolveHost(root: File, sandboxRel: String): File? {
        val base = root.canonicalFile
        var cur = base
        for (seg in sandboxRel.split('/')) {
            if (seg.isEmpty() || seg == ".") continue
            if (seg == "..") return null
            cur = File(cur, seg)
            val p = cur.toPath()
            if (Files.isSymbolicLink(p)) {
                if (!Files.exists(p)) return null
                cur = cur.canonicalFile
                if (!inside(cur, base)) return null
            }
        }
        return cur.canonicalFile.takeIf { inside(it, base) }
    }

    private fun under(p: String, root: String) = p == root || p.startsWith("$root/")
    private fun inside(f: File, base: File) = f == base || f.path.startsWith(base.path + File.separator)
}
