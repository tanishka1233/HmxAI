package com.hmx.assistant.core.run

import java.util.Locale

/**
 * The entire command sent by the owner in the channel. Only recognize several ways of writing the entire sentence that are completely consistent (remove leading and trailing blanks, regardless of case),
 * Ordinary messages with these words in the sentence are treated as new tasks as usual, so that tasks such as "stop playing music" are not regarded as instructions.
 * "Cancel" alone does not count: it is always the answer to the MAX option.
 */
object ChannelCommands {
    private val STOP = setOf("停止", "停止任务", "取消任务", "全部停止", "/停止", "stop", "/stop", "/cancel")

    fun isStop(text: String): Boolean = text.trim().lowercase(Locale.ROOT) in STOP
}
