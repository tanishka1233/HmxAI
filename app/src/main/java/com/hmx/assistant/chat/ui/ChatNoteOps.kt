package com.hmx.assistant.chat.ui
import com.hmx.assistant.core.learn.memory.MemoryNote
import com.hmx.assistant.core.learn.skills.SkillNote
import com.hmx.assistant.memory.RunNotes
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Memory and skill prompts after the task: undo, approve, restore, delete. */
internal class ChatNoteOps(private val vm: ChatViewModel, private val session: ChatSession) {
    private val _ui = session._ui
    private val ui get() = vm.ui
    private val scope = vm.scope
    private val learning = vm.learning
    private val memoryItems = vm.memoryItems

    /** Prompt this line of text, the content is taken from the memory at the moment; if the item has been deleted, write "a deleted memory". */
    fun noteText(note: MemoryNote): String = note.text(memoryItems.value.find { it.id == note.memoryId })

    /** Undo this memory change; only remove "Undo" when the token has expired (restarted). */
    fun undoNote(runId: String, note: MemoryNote) {
        val token = note.undoToken ?: return
        scope.launch {
            val ok = learning?.undo(token) ?: false
            editNotes(runId) { ex -> ex.copy(memoryNotes = if (ok) ex.memoryNotes - note else ex.memoryNotes.map { if (it == note) it.copy(undoToken = null) else it }) }
        }
    }

    /** Practice: "Good" approval. */
    fun approveNote(runId: String, note: MemoryNote) {
        val id = note.pendingId ?: return
        scope.launch {
            learning?.approve(id)
            editNotes(runId) { ex -> ex.copy(memoryNotes = ex.memoryNotes - note) }
        }
    }

    /** Method: "Don't": restore a pending update to its previously approved content, or delete a new entry. */
    fun rejectNote(runId: String, note: MemoryNote) {
        scope.launch {
            val id = note.pendingId
            if (id != null) learning?.rejectPending(id, note.undoToken)
            else note.undoToken?.let { learning?.undo(it) }
            editNotes(runId) { ex -> ex.copy(memoryNotes = ex.memoryNotes - note) }
        }
    }

    /** The content when "n memories used" was clicked; deleted ones are not listed. */
    fun usedMemoryTexts(ids: List<String>): List<String> {
        val byId = memoryItems.value.associateBy { it.id }
        return ids.mapNotNull { byId[it]?.content }
    }

    fun viewSkill(note: SkillNote) { note.draftId?.let { learning?.viewSkill(it) } }

    fun restoreSkill(runId: String, note: SkillNote) {
        val name = note.suspended ?: return
        scope.launch {
            learning?.restoreSkill(name)
            editNotes(runId) { ex -> ex.copy(skillNotes = ex.skillNotes - note) }
        }
    }

    fun deleteSkill(runId: String, note: SkillNote) {
        val name = note.suspended ?: return
        scope.launch {
            learning?.deleteSkill(name)
            editNotes(runId) { ex -> ex.copy(skillNotes = ex.skillNotes - note) }
        }
    }

    private suspend fun editNotes(runId: String, change: (Exchange) -> Exchange) {
        var saved: Exchange? = null
        _ui.update { ui ->
            ui.copy(exchanges = ui.exchanges.map { if (it.runId == runId) change(it).also { e -> saved = e } else it })
        }
        val ex = saved ?: return
        val conversation = _ui.value.conversationId ?: return
        learning?.save(RunNotes(conversation, runId, ex.memoryNotes, ex.usedMemory, ex.skillNotes))
    }
}
