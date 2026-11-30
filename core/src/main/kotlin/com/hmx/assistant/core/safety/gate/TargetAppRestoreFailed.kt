package com.hmx.assistant.core.safety.gate

/** The target App cannot be restored to the screen of MAX, leave the reason to the model. */
class TargetAppRestoreFailed(val packageName: String, message: String) : Exception(message) {
    internal companion object { const val CODE = "target_app_restore_failed" }
}
