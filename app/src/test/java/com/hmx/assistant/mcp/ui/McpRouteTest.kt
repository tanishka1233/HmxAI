package com.hmx.assistant.mcp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** MCP Return within the server page: only go back to the previous level each time before the list leaves this page; customize the server to return to the level where it came in. */
class McpRouteTest {
    @Test
    fun backGoesUpOneLevelAtATime() {
        assertNull(McpRoute.List.up(McpRoute.List))
        assertEquals(McpRoute.List, McpRoute.Catalog.up(McpRoute.List))
        assertEquals(McpRoute.Catalog, McpRoute.Connect.up(McpRoute.List))
        assertEquals(McpRoute.List, McpRoute.Manage.up(McpRoute.List))
    }

    @Test
    fun customServerReturnsToWhereItWasOpened() {
        assertEquals(McpRoute.Catalog, McpRoute.Custom.up(McpRoute.Catalog))
        assertEquals(McpRoute.List, McpRoute.Custom.up(McpRoute.List))
        // When creating/editing from the service management page, editing is not empty, the caller passes Manage
        assertEquals(McpRoute.Manage, McpRoute.Custom.up(McpRoute.Manage))
    }
}
