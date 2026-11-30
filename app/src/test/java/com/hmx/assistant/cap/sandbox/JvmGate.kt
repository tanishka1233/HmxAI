package com.hmx.assistant.cap.sandbox

import com.hmx.assistant.core.workspace.NioFdSys
import com.hmx.assistant.core.workspace.WorkspaceFileGate

/** JVM The pass in the test (according to the approximate path; on the mobile phone it is AndroidFdSys.gate). */
internal val JVM_GATE = WorkspaceFileGate(NioFdSys)
