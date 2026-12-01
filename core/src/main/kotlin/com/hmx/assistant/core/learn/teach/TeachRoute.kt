package com.hmx.assistant.core.learn.teach

/** A collapsed route step. [kind] is null indicating the start/switching step of synthesis, not an operation in the demonstration. */
data class RouteStep(val app: String?, val text: String, val kind: TeachKind?)

/** App is actually used in this demonstration. [browser] It is judged by the caller according to the system default browser and is only used as a prompt. */
data class RouteApp(val packageName: String, val label: String, val browser: Boolean)

data class TeachRoute(
    val steps: List<RouteStep>,
    val apps: List<RouteApp>,
    val folded: List<String>,
) {
    /**
     * The first decisive step to organize "human operations" into "MAX practices":
     * Return to the desktop, find the icon, and click on App. These are just to let people enter App. The skill is written as "Start/Change/Return to <App>".
     *
     * When the desktop is not recognized ([launcherPackages] is empty, the entire section is retained as it is, and no steps are deleted by mistake.
     * When the browser cannot be recognized, the character prompt will not be given and folding will not be affected.
     */
    companion object {
        fun fold(
            steps: List<TeachStep>,
            launcherPackages: Set<String>,
            browserPackages: Set<String>,
            label: (String) -> String,
        ): TeachRoute {
            if (launcherPackages.isEmpty()) return failOpen(steps, browserPackages, label)

            val apps = LinkedHashMap<String, RouteApp>()
            val out = ArrayList<RouteStep>(steps.size)
            val folded = ArrayList<String>()
            var lastApp: String? = null
            var viaLauncher = false

            steps.forEach { step ->
                val pkg = step.packageName
                if (pkg != null && pkg in launcherPackages) {
                    folded += foldLine(step)
                    viaLauncher = true
                    return@forEach
                }
                // The window itself is not an operation: it may be a negative screen, input method, or system pop-up layer. Therefore, you cannot regard that package as the one to be used this time App.
                if (step.kind == TeachKind.Window) return@forEach
                if (pkg == null) {
                    out += RouteStep(null, teachLine(step), step.kind)
                    return@forEach
                }
                val name = label(pkg).trim().ifEmpty { pkg }
                val previous = lastApp
                when {
                    previous == null && viaLauncher ->
                        out += RouteStep(pkg, "Launch $name", null)
                    viaLauncher && pkg == previous ->
                        out += RouteStep(pkg, "Return to $name", null)
                    previous != null && pkg != previous ->
                        out += RouteStep(pkg, (if (pkg in apps) "Return to " else "Switch to ") + name, null)
                }
                lastApp = pkg
                viaLauncher = false
                apps.getOrPut(pkg) { RouteApp(pkg, name, pkg in browserPackages) }
                // Window switching is not an operation in itself: it is the result of a previous step, or has been expressed by a composition step.
                if (step.kind != TeachKind.Window) out += RouteStep(pkg, teachLine(step), step.kind)
            }
            return TeachRoute(out, apps.values.toList(), folded)
        }

        private fun failOpen(
            steps: List<TeachStep>,
            browserPackages: Set<String>,
            label: (String) -> String,
        ): TeachRoute {
            val apps = LinkedHashMap<String, RouteApp>()
            steps.forEach { step ->
                val pkg = step.packageName ?: return@forEach
                apps.getOrPut(pkg) { RouteApp(pkg, label(pkg).trim().ifEmpty { pkg }, pkg in browserPackages) }
            }
            return TeachRoute(
                steps = steps.map { RouteStep(it.packageName, teachLine(it), it.kind) },
                apps = apps.values.toList(),
                folded = emptyList(),
            )
        }

        /**
         * It is only used to show people "what has been omitted" and to give a comparison to the model. Technical description without package name and window.
         */
        private fun foldLine(step: TeachStep): String {
            val target = step.nodeName ?: step.viewId
            return when (step.kind) {
                TeachKind.Window -> step.window?.let { "Switch to \"$it\"" } ?: "Switched screens"
                TeachKind.Click -> target?.let { "Tapped \"$it\"" } ?: "Tapped once"
                TeachKind.LongClick -> target?.let { "Long-pressed \"$it\"" } ?: "Long-pressed once"
                TeachKind.Type -> target?.let { "Entered text in \"$it\"" } ?: "Entered text"
                TeachKind.Scroll -> "Scrolled"
            }
        }
    }
}
