package com.hmx.assistant.core.learn.memory

import kotlinx.serialization.Serializable

/** A step on the timeline of a task: when, what was done (a sentence to show to others), and the original text read at that step (taken separately as needed). */
@Serializable
data class TaskMemoryStep(
    val atMs: Long,
    val label: String,
    val detail: String,
)

/**
 * Cross-session summary of a task: goal, one-sentence conclusion, moved App (package name) and website (domain name), and steps on the timeline.
 * Automatically write and encrypt disk at the end of the task; retrieval is divided into three levels: first index (compact entries of goal / conclusion / apps / sites,
 * Then the timeline (steps of label), the original text of the last step (detail). App The purpose of saving package names is to stabilize filtering and tracing by App.
 */
@Serializable
data class TaskMemory(
    val id: String,
    val goal: String,
    val conclusion: String,
    val apps: List<String>,
    val sites: List<String>,
    val createdAt: Long,
    val steps: List<TaskMemoryStep>,
)
