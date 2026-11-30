package com.hmx.assistant.core.safety.gate

/** A lock screen cycle occurred during the waiting period: the prepared screen writing actions are arranged according to the old screen, and the current screen is reread before deciding what to do. */
class ScreenRecoveryRequired : Exception()
