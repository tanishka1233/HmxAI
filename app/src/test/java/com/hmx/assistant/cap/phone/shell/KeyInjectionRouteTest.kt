package com.hmx.assistant.cap.phone.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Routing for key injection: Directed injection is performed when parsing to uid of the task at the top of the virtual screen (directly cast to that window, not affected by the global input focus.
 * Otherwise, the return key will be cast to App on the main screen focus and virtual screen (cannot be received); if it cannot be parsed, it will return to non-directional injection.
 *
 * What was fixed was "back does not take effect on the virtual screen": injectKey never parsed the target uid before, and always used non-directional injection.
 */
class KeyInjectionRouteTest {
    @Test fun resolvesUidOnAndroid13Plus() {
        assertEquals(10086, ShellService.resolveTargetUid(sdkInt = 33, packageName = "com.foo", userId = 0) { _, _ -> 10086 })
    }

    @Test fun belowAndroid13HasNoTargetedRoute() {
        assertNull(ShellService.resolveTargetUid(sdkInt = 32, packageName = "com.foo", userId = 0) { _, _ -> 10086 })
    }

    @Test fun nullPackageHasNoTargetedRoute() {
        assertNull(ShellService.resolveTargetUid(sdkInt = 33, packageName = null, userId = 0) { _, _ -> 10086 })
    }

    @Test fun missingPackageHasNoTargetedRoute() {
        assertNull(ShellService.resolveTargetUid(sdkInt = 33, packageName = "com.foo", userId = 0) { _, _ -> -1 })
    }
}
