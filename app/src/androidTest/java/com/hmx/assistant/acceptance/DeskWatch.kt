package com.hmx.assistant.acceptance

import com.hmx.assistant.chat.ui.ChatUi
import com.hmx.assistant.chat.ui.ExchangeStatus
import com.hmx.assistant.core.agent.DeskTurn
import com.hmx.assistant.core.frontdesk.DeskTaskView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * During the real machine acceptance, look at the front desk of the chat page (read only, no changes): when will each round of front desk (a sentence sent by the user, or a report from the front desk) appear?
 * When the first word came out, when the first task was sent, when it was finished, what was said, which ones were sent, and the small tool labels on the top;
 * The task board (the one where you see the cards and the "In Progress" bar) records a line for each change. Times are all [clock] milliseconds.
 */
internal class DeskWatch(private val ui: StateFlow<ChatUi>, private val note: (String) -> Unit, private val clock: () -> Long) {
    /** The round at the front desk: [goal] The empty one is the report from the front desk. */
    class Turn(val runId: String, val goal: String, val seenAt: Long) {
        @Volatile var firstWordAt: Long? = null
        @Volatile var firstTaskAt: Long? = null
        @Volatile var doneAt: Long? = null
        @Volatile var reply: String = ""
        @Volatile var tasks: List<String> = emptyList()
        @Volatile var tool: String? = null
        @Volatile var status: String = "working"
        val isReport get() = goal.isEmpty()

        fun describe(sentAt: Long? = null): String {
            val base = sentAt ?: seenAt
            fun ms(t: Long?) = t?.let { (it - base).toString() } ?: "-"
            return "firstWordMs=${ms(firstWordAt)} firstTaskMs=${ms(firstTaskAt)} doneMs=${ms(doneAt)} status=$status " +
                "tasks=${tasks.joinToString(",")} tool=${tool ?: "-"} reply=${reply.replace('\n', ' ').take(300)}"
        }
    }

    private val turns = LinkedHashMap<String, Turn>()
    private var board: List<DeskTaskView> = emptyList()
    private var job: Job? = null

    fun start(scope: CoroutineScope = CoroutineScope(Dispatchers.Default)) {
        job = scope.launch { ui.collect(::observe) }
    }

    fun stop() {
        job?.cancel()
    }

    /** The rounds written down at this moment are arranged in order of appearance. */
    fun turns(): List<Turn> = synchronized(turns) { turns.values.toList() }

    /** Task board at the moment. */
    fun board(): List<DeskTaskView> = synchronized(turns) { board }

    /** The round that comes after [after] and the user says [text]. */
    fun turnFor(text: String, after: Set<String>): Turn? = turns().firstOrNull { it.runId !in after && it.goal == text }

    private fun observe(state: ChatUi) = synchronized(turns) {
        val now = clock()
        for (ex in state.exchanges) {
            val runId = ex.runId?.takeIf { it.startsWith(DeskTurn.RUN_PREFIX) } ?: continue
            val turn = turns.getOrPut(runId) { Turn(runId, ex.goal, now).also { note("desk turn ${if (it.isReport) "report" else "user"} $runId goal=${ex.goal.take(80)}") } }
            val reply = ex.deskReply.orEmpty()
            if (reply.isNotBlank() && turn.firstWordAt == null) turn.firstWordAt = now
            if (ex.deskTasks.isNotEmpty() && turn.firstTaskAt == null) turn.firstTaskAt = now
            turn.reply = reply
            turn.tasks = ex.deskTasks
            turn.tool = ex.deskTool
            val status = when (val s = ex.status) {
                ExchangeStatus.Working -> "working"
                is ExchangeStatus.Done -> "done"
                is ExchangeStatus.Failed -> "failed(${s.reason})"
                else -> s::class.simpleName.orEmpty()
            }
            if (status != turn.status) {
                turn.status = status
                if (status != "working" && turn.doneAt == null) {
                    turn.doneAt = now
                    note("desk turn $runId ended: ${turn.describe()}")
                }
            }
        }
        if (state.deskTasks != board) {
            board = state.deskTasks
            note("board " + board.joinToString(" ; ") { "${it.taskId} ${it.state}${it.position?.let { p -> "#$p" } ?: ""} ${it.title.take(40)} | ${it.line.orEmpty().take(60)}" })
        }
    }
}
