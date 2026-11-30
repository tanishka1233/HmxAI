package com.hmx.assistant.task

import androidx.test.platform.app.InstrumentationRegistry

/** For real machine testing: the task environment in the App process being tested (changing model sources, evaluating hooks, and watching the screen). */
internal val testTasks: TaskEnvironment
    get() = TaskEnvironment.of(InstrumentationRegistry.getInstrumentation().targetContext)
