package io.github.yuroyami.kiteffmpeg

import kotlin.test.Test
import kotlin.test.assertEquals

/** The Linux accelerators of #217 and the order in which a hardware decode tries them. */
class HardwareDecodeOrderTest {
    @Test
    fun theLinuxAcceleratorsCarryFFmpegsDeviceTypeNames() {
        assertEquals("cuda", HardwareAccel.Cuda.name)
        assertEquals("vaapi", HardwareAccel.Vaapi.name)
    }
}
