package com.hmx.assistant.core.screen.map

/**
 * Finalizing the long picture: Press the screen/edge fragment grown in this run (the product of [ScreenMapBuilder.apply] to the screen id and merge it into the saved picture.
 * Every App read the old image → [ScreenGraph.mergedWith] merge → write back; read and write failures are thrown upward, and the caller guarded (design D4: failure does not affect the task).
 */
object ScreenMapGrower {
    fun grow(store: ScreenMapStore, fragments: Map<String, ScreenGraph>) {
        for ((app, fragment) in fragments) {
            if (fragment.nodes.isEmpty()) continue
            val existing = store.load(app) ?: ScreenGraph(app, emptyMap())
            store.save(app, existing.mergedWith(fragment))
        }
    }
}
