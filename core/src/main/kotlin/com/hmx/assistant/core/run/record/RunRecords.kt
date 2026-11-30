package com.hmx.assistant.core.run.record

/**
 * Read the saved running records (read-only): summary (run.json) and event (events.jsonl). The record has been desensitized and truncated when placed on the disk, and is read as it is.
 * When the record has been cleared, the number is unknown or cannot be read, it returns null / empty table and does not throw an exception. It is realized by pressing the record on one side of app.
 */
interface RunRecords {
    suspend fun summary(runId: String): RunSummary?
    suspend fun events(runId: String): List<RunEvent>
}
