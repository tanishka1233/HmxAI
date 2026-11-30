package com.hmx.assistant.core.screen.uistate

/**
 * Recognize the "return" control from the interactive elements on the screen and inject back with a fallback function on failure.
 *
 * Recognition order (the earlier, the more credible): the name accurately hits the returned word → the name contains the returned word → an icon-type control without a name in the upper left corner.
 * If it is not recognized, return null and let the caller decide whether to harden it - don't do it blindly here.
 */
object BackAffordance {
    private val EXACT = setOf(
        "返回", "后退", "回退", "返回键", "向上导航",
        "back", "navigate up", "previous",
        "←", "↩", "‹", "＜",
    )
    // Does not contain "back": its substring will accidentally damage feedback/backup/background
    private val CONTAINS = listOf("返回", "后退", "回退", "向上导航", "previous", "navigate up")
    private val ICON_ROLES = setOf("ImageButton", "AppCompatImageButton", "ImageView", "Image")
    // Return the resource id end segment of the control (remove the package name and /id/ prefix)
    private val RESOURCE_SEGMENTS = setOf("back", "navigate_up", "arrow_back", "btn_back", "toolbar_back", "action_bar_up")

    fun find(elements: List<UiElement>, screenWidth: Int, screenHeight: Int): UiElement? {
        if (screenWidth <= 0 || screenHeight <= 0) return null
        val clickable = elements.filter { it.clickable }
        clickable.firstOrNull { isExact(it.name) }?.let { return it }
        clickable.firstOrNull { isBackResource(it.resourceId) }?.let { return it }
        clickable.firstOrNull { isBackLike(it.name) }?.let { return it }
        return clickable.firstOrNull { it.name.isBlank() && isTopLeftIcon(it, screenWidth, screenHeight) }
    }

    private fun isExact(name: String): Boolean {
        val n = name.trim().lowercase()
        return n.isNotEmpty() && n in EXACT
    }

    private fun isBackLike(name: String): Boolean {
        val n = name.trim().lowercase()
        return n.isNotEmpty() && CONTAINS.any { n.contains(it) }
    }

    private fun isBackResource(id: String?): Boolean {
        if (id == null) return false
        return id.substringAfterLast('/').lowercase() in RESOURCE_SEGMENTS
    }

    private fun isTopLeftIcon(e: UiElement, screenWidth: Int, screenHeight: Int): Boolean =
        e.role in ICON_ROLES &&
            e.centerX <= screenWidth * TOP_LEFT_X &&
            e.centerY <= screenHeight * TOP_LEFT_Y

    private const val TOP_LEFT_X = 0.2
    private const val TOP_LEFT_Y = 0.15
}
