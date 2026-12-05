package io.github.yuroyami.kiteffmpeg.buildtools

import kotlin.test.Test
import kotlin.test.assertEquals

class KonanWarmupTargetTest {
    @Test
    fun theIntelMacWarmsUpWithTheArm64MacTarget() {
        // Kotlin/Native 2.5.0 refuses macos_x64: "Target macos_x64 is not available for output kind 'PROGRAM'".
        assertEquals("macos_arm64", konanWarmupTarget("macos_x64"))
    }

    @Test
    fun everyOtherTargetWarmsUpWithItself() {
        for (target in listOf("macos_arm64", "ios_x64", "linux_x64", "linux_arm64", "mingw_x64", "android_arm64")) {
            assertEquals(target, konanWarmupTarget(target))
        }
    }
}
