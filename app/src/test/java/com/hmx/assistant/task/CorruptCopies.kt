package com.hmx.assistant.task

import java.io.File

/** When the ledger cannot be read `AtomicFiles.quarantine(CopyCorrupt)`, the on-site documents left behind will be the new ones at the end. */
internal fun File.corruptCopies(): List<File> =
    parentFile?.listFiles { f -> f.name.startsWith("$name.corrupt-") }.orEmpty().sortedBy { it.name }
