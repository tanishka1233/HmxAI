package com.hmx.assistant.core.screen.map

/** Screen image access port. Failure to read and write is equivalent to "no picture". The caller only counts and does not affect the task (design D8). */
interface ScreenMapStore {
    fun load(app: String): ScreenGraph?
    fun save(app: String, graph: ScreenGraph)
    fun apps(): List<String>
}
