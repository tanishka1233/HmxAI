package com.hmx.assistant.chat

import kotlinx.serialization.Serializable

/** A file exported to "Download/MAX" is displayed as a file card in the dialog. [uri] is the content URI of MediaStore, used to open. */
@Serializable
data class SharedFile(val name: String, val size: Long, val savedAs: String, val uri: String, val sha256: String? = null)
