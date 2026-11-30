package com.hmx.assistant.core.learn.memory

import kotlinx.serialization.Serializable

@Suppress("EnumEntryName")
enum class MemoryKind { fact, preference, procedure }

/** Only practices will be in pending (pending user approval). */
@Suppress("EnumEntryName")
enum class MemoryStatus { active, pending }

/**
 * [type]: `user_said` (with the user’s original words [quote]), `manual` (handwritten by the user in the settings), or `inferred` - the user asked MAX to record, but the content is MAX
 * It was summarized by myself (it contains specific values that the user has not said); at this time [quote] is the sentence that the user made the request, not the source of the content. Only users open it
 * This is the only way to "let MAX summarize it himself" (see [MemoryStore.inferenceAllowed]); when handing over tasks and interfaces, it is marked that they are not said by the user.
 */
@Serializable
data class MemorySource(
    val type: String,
    val quote: String? = null,
    val conversationId: String? = null,
    val atMs: Long,
    val channel: String? = null,
)

/** [replaces]: Only one version of the old content that was updated this time remains (the interface "Original:..."). */
@Serializable
data class MemoryItem(
    val id: String,
    val kind: MemoryKind,
    val content: String,
    val keywords: List<String>,
    val source: MemorySource,
    val status: MemoryStatus,
    val pinned: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    val lastUsedAt: Long? = null,
    val useCount: Int = 0,
    val replaces: String? = null,
)
