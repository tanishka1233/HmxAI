package com.hmx.assistant.task

import com.hmx.assistant.core.agent.FailKind
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.settings.Provider

/**
 * When the task fails due to the model, and the main model has not passed the test in its home ([untested], see [com.hmx.assistant.settings.ProviderStore.untestedMainProvider]):
 * Add a new line after the reason to point to that company's "retest" ([hint] Give this sentence with the name of the service provider). All other endings are returned as is.
 */
internal object RetestHint {
    fun apply(end: TaskState, untested: Provider?, hint: (String) -> String): TaskState =
        if (end is TaskState.Failed && end.kind == FailKind.Model && untested != null) {
            end.copy(reason = end.reason + "\n" + hint(untested.name))
        } else end
}
