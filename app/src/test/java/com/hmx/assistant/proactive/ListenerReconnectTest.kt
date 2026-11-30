package com.hmx.assistant.proactive

import com.hmx.assistant.proactive.ListenerReconnect.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class ListenerReconnectTest {
    private fun next(
        watching: Boolean = true, locked: Boolean = false, connected: Boolean = false, authorized: Boolean = true, sdk: Int = 36,
    ) = ListenerReconnect.next(watching, locked, connected, authorized, sdk)

    // Authorized, should be connected, please re-bind or not connected: let the system register again
    @Test fun authorizedButStillNotConnectedReregisters() = assertEquals(Step.Reregister, next())

    @Test fun connectedIsLeftAlone() = assertEquals(Step.None, next(connected = true))

    // While waiting for a while, the screen was locked: it should not have been locked in the first place.
    @Test fun lockedIsLeftAlone() = assertEquals(Step.None, next(locked = true))

    // The function is turned off or completely exited
    @Test fun notWatchingIsLeftAlone() = assertEquals(Step.None, next(watching = false))

    // Notification that the right to use is gone: it is up to the user to authorize it, and it cannot be solved by re-registering.
    @Test fun unauthorizedIsLeftAlone() = assertEquals(Step.None, next(authorized = false))

    @Test fun onlyWhereTheSystemCanUnbindByName() {
        assertEquals(Step.None, next(sdk = 33))
        assertEquals(Step.Reregister, next(sdk = 34))
    }

    @Test fun theVersionMatchesThePlatformConstant() =
        assertEquals(android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE, ListenerReconnect.SDK_BY_NAME)
}
