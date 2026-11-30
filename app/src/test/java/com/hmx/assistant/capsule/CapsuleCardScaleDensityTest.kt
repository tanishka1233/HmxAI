package com.hmx.assistant.capsule

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [Density] structure for locking scaling: card scaling is achieved by swapping LocalDensity, dp and sp must be enlarged proportionally.
 * Which component plays a role and how large it plays is subject to the actual measurement here (the conversion formula of Compose has no public commitment).
 */
class CapsuleCardScaleDensityTest {
    private val base = Density(2.75f, 1.3f)

    private fun dpRatio(zoomed: Density): Float = with(zoomed) { 100.dp.toPx() } / with(base) { 100.dp.toPx() }
    private fun spRatio(zoomed: Density): Float = with(zoomed) { 100.sp.toPx() } / with(base) { 100.sp.toPx() }

    @Test fun zoomScalesDpAndSpByTheSameFactor() {
        val zoomed = base.zoomed(1.3f)
        assertEquals(1.3f, dpRatio(zoomed), 0.001f)
        assertEquals(dpRatio(zoomed), spRatio(zoomed), 0.001f)
    }
}
