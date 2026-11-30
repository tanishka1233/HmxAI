package com.hmx.assistant.export

import com.hmx.assistant.core.export.ExportWarning
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Text preview returns the content directly; HTML preview hands over the ownership of this temporary directory to the caller. */
sealed interface ExportPreview {
    val warnings: List<ExportWarning>

    data class Text(
        val formatId: String,
        val text: String,
        override val warnings: List<ExportWarning>,
        val truncated: Boolean = false,
    ) : ExportPreview

    data class Html(
        val directory: File,
        val entry: String,
        override val warnings: List<ExportWarning>,
    ) : ExportPreview {
        private val released = AtomicBoolean(false)

        /** Called when closing the preview or leaving the panel; repeated releases will not accidentally delete directories for subsequent previews. */
        fun release() {
            if (released.compareAndSet(false, true)) directory.deleteRecursively()
        }
    }
}
