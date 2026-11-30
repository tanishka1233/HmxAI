package com.hmx.assistant.core.capability

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Dependency direction: capability → core; the core does not reference any capabilities, and capabilities do not reference each other; only the assembly layer recognizes several capabilities at the same time.
 * The tool engine (core/tool) does not reference the interface state (core/screen/uistate): the interface state belongs to the ability of the interface, and the engine only uses it through SurfaceLayer.
 * The directories of each capability under App in cap/ also do not reference each other (except for the packages of corresponding capabilities in core). Search by import and the full name in the source code. The entire line of comments does not count.
 */
class PackageDependencyTest {
    private val core = File("src/main/kotlin/com/hmx/assistant/core")
    private val app = File("../app/src/main/java/com/hmx/assistant")
    private val ref = Regex("""com\.wangzan101\.mika\.(core\.)?(cap\.([a-z0-9_]+)|assembly|screen\.uistate)\b""")

    private class Use(val file: File, val line: Int, val text: String, val target: String)

    /** [root] The capability packages and assembly layers referenced in the source code ([Use.target] are cap.< capabilities> or core.assembly. */
    private fun uses(root: File): List<Use> = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
        f.readLines().asSequence().mapIndexedNotNull { i, line ->
            val t = line.trim()
            if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || t.startsWith("package ")) null else Triple(i, line, t)
        }.flatMap { (i, line, _) ->
            ref.findAll(line).map { m -> Use(f, i + 1, line.trim(), (m.groupValues[1] + m.groupValues[2]).removeSuffix(".")) }
        }.toList()
    }.toList()

    /** The name of the capability directory where [f] is located; if not under cap/, it is null. */
    private fun capOf(root: File, f: File): String? {
        val rel = f.relativeTo(root).invariantSeparatorsPath
        return if (rel.startsWith("cap/")) rel.removePrefix("cap/").substringBefore('/') else null
    }

    private fun report(bad: List<Use>, root: File) = bad.joinToString("\n") { "${it.file.relativeTo(root)}:${it.line}: ${it.text}" }

    @Test fun sourcesAreFound() {
        assertTrue("找不到源码目录(工作目录应为 core/)", core.isDirectory && File(core, "cap").isDirectory)
    }

    @Test fun coreDoesNotKnowCapabilities() {
        val bad = uses(core).filter { u ->
            val rel = u.file.relativeTo(core).invariantSeparatorsPath
            !rel.startsWith("cap/") && !rel.startsWith("assembly/") && (u.target.startsWith("core.cap.") || u.target == "core.assembly")
        }
        assertTrue("核心引用了能力或装配层:\n" + report(bad, core), bad.isEmpty())
    }

    @Test fun toolEngineDoesNotKnowInterfaceState() {
        val bad = uses(core).filter { u -> u.file.relativeTo(core).invariantSeparatorsPath.startsWith("tool/") && u.target == "core.screen.uistate" }
        assertTrue("工具引擎引用了界面状态:\n" + report(bad, core), bad.isEmpty())
    }

    @Test fun capabilitiesDoNotKnowEachOther() {
        val bad = uses(core).filter { u ->
            val own = capOf(core, u.file) ?: return@filter false
            u.target == "core.assembly" || (u.target.startsWith("core.cap.") && u.target != "core.cap.$own")
        }
        assertTrue("能力之间互相引用,或引用了装配层:\n" + report(bad, core), bad.isEmpty())
    }

    @Test fun appCapabilitiesDoNotKnowEachOther() {
        if (!File(app, "cap").isDirectory) return
        val bad = uses(app).filter { u ->
            val own = capOf(app, u.file) ?: return@filter false
            val other = u.target.removePrefix("core.").removePrefix("cap.")
            u.target.contains("cap.") && other != own
        }
        assertTrue("App 里的能力目录互相引用:\n" + report(bad, app), bad.isEmpty())
    }
}
