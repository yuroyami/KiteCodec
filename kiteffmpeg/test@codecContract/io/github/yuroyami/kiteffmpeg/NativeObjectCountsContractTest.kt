package io.github.yuroyami.kiteffmpeg

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * [FFmpeg.nativeObjectCounts] and [FFmpeg.recordAllocationSites] (#242). Ten frames and ten
 * packets are made, five of each closed and five dropped. The live counts rise by ten each and
 * fall back once the collector finds the dropped ones, the leak counts rise by five each, and each
 * warning names the function that made the dropped object.
 */
@OptIn(KiteFFmpegLowLevelApi::class)
class NativeObjectCountsContractTest {
    private val paths = mutableListOf<String>()

    @AfterTest
    fun cleanup() {
        FFmpeg.recordAllocationSites = false
        paths.forEach(::deleteContractPath)
        paths.clear()
    }

    /** A Matroska file of ten small mpeg4 pictures, written by the library itself. */
    private fun clip(): String {
        val path = contractOutputPath("mkv").also(paths::add)
        MediaSink.open(path).use { sink ->
            val video = sink.addVideoEncoder(VideoEncoderSpec(CodecId.Mpeg4, width = 32, height = 32, frameRate = Rational(25, 1)))
            repeat(10) { video.encode(Frame.ofVideo(ByteArray(32 * 32 * 3 / 2), 32, 32, PixelFormat.Yuv420p, it * 40_000L)) }
            video.finish()
        }
        return path
    }

    /** Lets the collector find whatever earlier tests dropped, so the counts start still. */
    private fun settle() {
        var last = FFmpeg.nativeObjectCounts()
        repeat(50) {
            collectGarbageOnce()
            val now = FFmpeg.nativeObjectCounts()
            if (now == last) return
            last = now
        }
    }

    /** Makes ten frames and ten packets, closes the even ones and drops the odd ones. */
    private fun makeAndDropHalf(source: MediaSource) {
        source.openPacketReader(listOf(checkNotNull(source.primaryVideo))).use { reader ->
            repeat(10) { index ->
                val frame = Frame.ofVideo(ByteArray(16 * 16 * 3 / 2), 16, 16, PixelFormat.Yuv420p, index.toLong())
                val packet = checkNotNull(reader.read()) { "the clip holds ten packets" }
                if (index % 2 == 0) {
                    frame.close()
                    packet.close()
                }
            }
        }
    }

    @Test
    fun droppedFramesAndPacketsAreCountedAndNameWhereTheyWereMade() {
        val lines = mutableListOf<String>()
        val guard = SynchronizedObject()
        val listener = FFmpeg.addLogListener(FFmpegLogLevel.Warning) { _, component, message ->
            if (component == "kiteffmpeg" && "collected without close()" in message) synchronized(guard) { lines += message }
        }
        try {
            MediaSource.open(clip()).use { source ->
                settle()
                val before = FFmpeg.nativeObjectCounts()
                FFmpeg.recordAllocationSites = true
                makeAndDropHalf(source)
                FFmpeg.recordAllocationSites = false
                val made = FFmpeg.nativeObjectCounts()
                assertEquals(before.liveFrames + 5, made.liveFrames, "five dropped frames are live: $made")
                assertEquals(before.livePackets + 5, made.livePackets, "five dropped packets are live: $made")

                val deadline = TimeSource.Monotonic.markNow() + 20.seconds
                var now = made
                while ((now.leakedFrames < before.leakedFrames + 5 || now.leakedPackets < before.leakedPackets + 5) &&
                    deadline.hasNotPassedNow()
                ) {
                    collectGarbageOnce()
                    now = FFmpeg.nativeObjectCounts()
                }
                assertEquals(before.leakedFrames + 5, now.leakedFrames, "five frames leaked: $now")
                assertEquals(before.leakedPackets + 5, now.leakedPackets, "five packets leaked: $now")
                assertEquals(before.liveFrames, now.liveFrames, "the live frames came back: $now")
                assertEquals(before.livePackets, now.livePackets, "the live packets came back: $now")
            }
            val named = synchronized(guard) { lines.filter { "It was made at" in it && "makeAndDropHalf" in it } }
            assertTrue(named.count { it.startsWith("A Frame") } >= 5, "each dropped frame names its maker: $lines")
            assertTrue(named.count { it.startsWith("A Packet") } >= 5, "each dropped packet names its maker: $lines")
        } finally {
            listener.close()
        }
    }
}
