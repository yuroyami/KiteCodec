package io.github.yuroyami.kiteffmpeg

import ffmpeg.KC_PACKET_NO_SIDE_DATA
import kotlinx.cinterop.ExperimentalForeignApi
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The JVM and web backends compare the C answer for "no side data" with [NO_SIDE_DATA], so it must be
 * the header's KC_PACKET_NO_SIDE_DATA, and never an errno, which differs on the web (#260).
 */
@OptIn(ExperimentalForeignApi::class)
class PacketSideDataSentinelTest {
    @Test
    fun theSharedConstantIsTheHeadersSentinel() {
        assertEquals(KC_PACKET_NO_SIDE_DATA, NO_SIDE_DATA)
    }
}
