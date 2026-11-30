package com.hmx.assistant.core.safety.gate

/** Types of irreversible operations (common to confirmation cards, judgment results, and reports). */
@Suppress("EnumEntryName")
enum class IrrevAction { send, pay, delete, order, submit, other }

/**
 * "What determines whether it is irreversible" declared by the tool: Tap The clicked element or coordinate; FileControl The file control of the point (the same judgment as the click, but it will not be the point obtained by looking at the picture);
 * Enter Enter after typing; Key key press; Swipe horizontal slide (slide to delete); Interact key combination, dragging, and drop-down selection on the web page.
 */
enum class GateTarget { Tap, FileControl, Enter, Key, Swipe, Interact }
