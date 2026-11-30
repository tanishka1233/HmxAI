package com.hmx.assistant.selfcheck

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hmx.assistant.about.Diagnostics
import com.hmx.assistant.cap.phone.PhoneServices
import com.hmx.assistant.cap.phone.a11y.DeviceSupport
import com.hmx.assistant.core.selfcheck.CheckStatus
import com.hmx.assistant.core.selfcheck.SelfCheckReport
import com.hmx.assistant.core.selfcheck.SelfCheckRunner
import com.hmx.assistant.core.selfcheck.SelfCheckState
import com.hmx.assistant.settings.SystemStatusMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real machine: Run the compatibility self-test completely, which is the same [AndroidSelfCheck] as when you click "Start Self-Test" in the settings.
 * To have the built-in assistant running, accessibility at MAX is on; reporting is at logcat(tab MaxSelfCheck). By default, it only requires running to completion and each item to have a conclusion;
 * With `-e selfcheck.strict true` it is also required that nothing fails.
 */
@RunWith(AndroidJUnit4::class)
class SelfCheckDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val strict = InstrumentationRegistry.getArguments().getString("selfcheck.strict") == "true"

    @Test
    fun wholeSelfCheckCompletes() = runBlocking<Unit> {
        // Like other real-device tests, the shared assistant connection is first occupied to facilitate barrier-free reconnection (the system will be forced to stop when starting the test App)
        DeviceSupport.shell()
        DeviceSupport.service()
        val monitor = SystemStatusMonitor(context, PhoneServices.of(context).shellControl)
        val runner = SelfCheckRunner(AndroidSelfCheck(context) { monitor.refresh(); monitor.status.value })
        val s = withContext(Dispatchers.Default) { runner.run() }
        val report = SelfCheckReport.render(s, Diagnostics::sanitize)
        report.lines().forEach { Log.i(TAG, it) }

        assertEquals(SelfCheckState.Phase.Done, s.phase)
        assertTrue(report, s.results.all { it.status.final })
        assertTrue(report, s.elapsedMs < SelfCheckRunner.TOTAL_BUDGET_MS + 30_000)
        if (strict) assertTrue(report, s.results.none { it.status == CheckStatus.Fail })
    }

    private companion object {
        const val TAG = "MaxSelfCheck"
    }
}
