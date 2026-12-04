package io.github.yuroyami.kiteffmpeg

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A packet copies a range of its payload into an array that the caller owns (#286). */
@OptIn(KiteFFmpegLowLevelApi::class)
internal class PacketCopyIntoContractTest {

    /** The first packet of the WebVTT fixture, whose payload is the text of its first cue. */
    private fun <R> firstPacket(block: (Packet) -> R): R {
        val source = MediaSource.open(SyncBytes(PacketSideDataFixtures.WEBVTT_MKV))
        try {
            val reader = source.openPacketReader(source.streams)
            try {
                val packet = reader.read() ?: error("the fixture has no packet")
                return packet.use(block)
            } finally {
                reader.close()
            }
        } finally {
            source.close()
        }
    }

    @Test
    fun aMiddleRangeLandsAtAnOffsetOfALargerArray(): Unit = firstPacket { packet ->
        val all = packet.copyBytes()
        assertTrue(all.size >= 8, "the first cue has ${all.size} bytes")
        val length = all.size - 6
        val destination = ByteArray(all.size + 8) { FILL }
        assertEquals(length, packet.copyInto(destination, destinationOffset = 5, offset = 3, length = length))
        assertContentEquals(all.copyOfRange(3, 3 + length), destination.copyOfRange(5, 5 + length))
        assertTrue(destination.copyOfRange(0, 5).all { it == FILL }, "a byte before the range changed")
        assertTrue(destination.copyOfRange(5 + length, destination.size).all { it == FILL }, "a byte after the range changed")
    }

    @Test
    fun theDefaultsCopyThePacketFromTheOffsetToItsEnd(): Unit = firstPacket { packet ->
        val all = packet.copyBytes()
        val whole = ByteArray(all.size)
        assertEquals(all.size, packet.copyInto(whole))
        assertContentEquals(all, whole)
        val tail = ByteArray(all.size)
        assertEquals(all.size - 4, packet.copyInto(tail, offset = 4))
        assertContentEquals(all.copyOfRange(4, all.size), tail.copyOfRange(0, all.size - 4))
        assertEquals(0, packet.copyInto(ByteArray(0), offset = all.size), "an empty range at the end")
    }

    @Test
    fun aRangeOutsideThePacketOrTheArrayIsRefusedBeforeAnyByteMoves(): Unit = firstPacket { packet ->
        val size = packet.sizeBytes
        val destination = ByteArray(size + 4) { FILL }
        val refused = listOf(
            "a negative offset" to { packet.copyInto(destination, offset = -1, length = 1) },
            "an offset past the packet" to { packet.copyInto(destination, offset = size + 1) },
            "a negative length" to { packet.copyInto(destination, length = -1) },
            "a range past the end of the packet" to { packet.copyInto(destination, offset = 1, length = size) },
            "a range whose end overflows an Int" to { packet.copyInto(destination, offset = 1, length = Int.MAX_VALUE) },
            "a negative destination offset" to { packet.copyInto(destination, destinationOffset = -1, length = 1) },
            "a range past the end of the array" to { packet.copyInto(destination, destinationOffset = 5) },
            "an array shorter than the packet" to { packet.copyInto(ByteArray(size - 1)) },
        )
        for ((case, copy) in refused) {
            assertFailsWith<IndexOutOfBoundsException>(case) { copy() }
            assertTrue(destination.all { it == FILL }, "$case: a byte moved before the refusal")
        }
    }

    @Test
    fun aClosedPacketRefuses(): Unit = firstPacket { packet ->
        val closed = packet.copy()
        closed.close()
        assertFailsWith<IllegalStateException> { closed.copyInto(ByteArray(packet.sizeBytes)) }
    }

    private companion object {
        const val FILL: Byte = 0x5A
    }
}
