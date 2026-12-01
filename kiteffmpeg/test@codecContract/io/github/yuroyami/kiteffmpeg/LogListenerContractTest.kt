package io.github.yuroyami.kiteffmpeg

import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.update
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A listener of [FFmpeg.addLogListener] hears its own level beside the sink of [FFmpeg.setLogSink] (#280). */
class LogListenerContractTest {

    private val registrations = mutableListOf<AutoCloseable>()

    @AfterTest
    fun cleanup() {
        registrations.forEach { it.close() }
        registrations.clear()
        FFmpeg.setLogSink(sink = null)
    }

    /** Every line one receiver heard, safe to fill from FFmpeg's threads. */
    private class Heard : FFmpegLogSink {
        private val lines = atomic(emptyList<FFmpegLogLine>())
        val value: List<FFmpegLogLine> get() = lines.value
        override fun log(level: FFmpegLogLevel, component: String, message: String) {
            lines.update { it + FFmpegLogLine(level, component, message) }
        }
        fun heardMoov(): Boolean = value.any { "moov atom not found" in it.message }
    }

    private fun listen(level: FFmpegLogLevel, listener: FFmpegLogSink): AutoCloseable =
        FFmpeg.addLogListener(level, listener).also { registrations += it }

    /** An MP4 with its `ftyp` box and the start of an `mdat` box but no `moov`, which the demuxer refuses. */
    private fun truncatedMp4(): ByteArray {
        val ftyp = box("ftyp", "isom".encodeToByteArray() + byteArrayOf(0, 0, 2, 0) + "isommp41".encodeToByteArray())
        val mdat = box("mdat", ByteArray(8))
        return ftyp + mdat
    }

    private fun box(type: String, body: ByteArray): ByteArray {
        val size = 8 + body.size
        return byteArrayOf((size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte()) +
            type.encodeToByteArray() + body
    }

    private class BytesSource(private val bytes: ByteArray) : MediaByteSource {
        private var position = 0
        override val size: Long get() = bytes.size.toLong()
        override val seekable: Boolean = true

        override fun read(into: ByteArray, offset: Int, length: Int): Int {
            if (position >= bytes.size) return -1
            val count = minOf(length, bytes.size - position)
            bytes.copyInto(into, offset, position, position + count)
            position += count
            return count
        }

        override fun seek(position: Long) {
            this.position = position.toInt()
        }

        override fun close(): Unit = Unit
    }

    /** Opens the truncated MP4, which FFmpeg refuses with an error line and a few more verbose lines. */
    private fun openTheTruncatedMp4() {
        assertFailsWith<FFmpegException> { MediaSource.open(BytesSource(truncatedMp4())).close() }
    }

    @Test
    fun twoListenersAtDifferentLevelsEachHearOnlyTheirOwnLines() {
        val errors = Heard()
        val debug = Heard()
        listen(FFmpegLogLevel.Error, errors)
        listen(FFmpegLogLevel.Debug, debug)
        openTheTruncatedMp4()
        assertTrue(errors.heardMoov(), "the error listener heard ${errors.value}")
        assertTrue(debug.heardMoov(), "the debug listener heard ${debug.value}")
        assertTrue(errors.value.all { it.level.code <= FFmpegLogLevel.Error.code }, "the error listener heard ${errors.value}")
        assertTrue(
            debug.value.any { it.level.code > FFmpegLogLevel.Error.code },
            "the debug listener heard nothing above an error: ${debug.value}",
        )
        assertTrue(debug.value.all { it.level.code <= FFmpegLogLevel.Debug.code }, "the debug listener heard ${debug.value}")
    }

    @Test
    fun aListenerHearsMoreThanTheSinkAsks() {
        val sink = Heard()
        val listener = Heard()
        FFmpeg.setLogSink(FFmpegLogLevel.Fatal, sink)
        listen(FFmpegLogLevel.Warning, listener)
        openTheTruncatedMp4()
        assertTrue(listener.heardMoov(), "the listener heard ${listener.value}")
        assertTrue(sink.value.none { it.level.code > FFmpegLogLevel.Fatal.code }, "the fatal sink heard ${sink.value}")
    }

    @Test
    fun aNullSinkDoesNotSilenceAListener() {
        val listener = Heard()
        listen(FFmpegLogLevel.Warning, listener)
        FFmpeg.setLogSink(sink = null)
        openTheTruncatedMp4()
        assertTrue(listener.heardMoov(), "the listener heard ${listener.value}")
    }

    @Test
    fun replacingTheSinkKeepsTheListener() {
        val first = Heard()
        val second = Heard()
        val listener = Heard()
        FFmpeg.setLogSink(FFmpegLogLevel.Warning, first)
        listen(FFmpegLogLevel.Warning, listener)
        FFmpeg.setLogSink(FFmpegLogLevel.Warning, second)
        openTheTruncatedMp4()
        assertTrue(listener.heardMoov(), "the listener heard ${listener.value}")
        assertTrue(second.heardMoov(), "the new sink heard ${second.value}")
        assertTrue(!first.heardMoov(), "the replaced sink still heard ${first.value}")
    }

    @Test
    fun closeRemovesTheListenerAndASecondCloseIsHarmless() {
        val listener = Heard()
        val registration = listen(FFmpegLogLevel.Warning, listener)
        registration.close()
        registration.close()
        openTheTruncatedMp4()
        assertEquals(emptyList(), listener.value)
    }

    @Test
    fun aListenerCanCloseItselfFromItsOwnCallback() {
        val calls = atomic(0)
        val registration = atomic<AutoCloseable?>(null)
        registration.value = listen(FFmpegLogLevel.Debug) { _, _, _ ->
            calls.incrementAndGet()
            registration.value?.close()
        }
        openTheTruncatedMp4()
        val afterFirst = calls.value
        assertTrue(afterFirst >= 1, "the listener heard nothing")
        openTheTruncatedMp4()
        assertEquals(afterFirst, calls.value, "the listener kept hearing after it closed itself")
    }

    @Test
    fun aThrowingReceiverDoesNotStarveTheOthers() {
        val listener = Heard()
        val after = Heard()
        FFmpeg.setLogSink(FFmpegLogLevel.Warning) { _, _, _ -> error("a sink that throws") }
        listen(FFmpegLogLevel.Warning) { _, _, _ -> error("a listener that throws") }
        listen(FFmpegLogLevel.Warning, listener)
        listen(FFmpegLogLevel.Warning, after)
        openTheTruncatedMp4()
        assertTrue(listener.heardMoov(), "the listener heard ${listener.value}")
        assertTrue(after.heardMoov(), "the last listener heard ${after.value}")
    }

    @Test
    fun aFailedOpenStillCarriesItsReasonWithAListener() {
        listen(FFmpegLogLevel.Fatal, Heard())
        val failure = assertFailsWith<FFmpegException> { MediaSource.open(BytesSource(truncatedMp4())).close() }
        assertTrue(failure.logged.any { "moov atom not found" in it.message }, "the exception carried ${failure.logged}")
    }

    @Test
    fun kiteFFmpegsOwnWarningsReachAWarningListenerAndNotAnErrorOne() {
        val warning = Heard()
        val errors = Heard()
        listen(FFmpegLogLevel.Warning, warning)
        listen(FFmpegLogLevel.Error, errors)
        FFmpegLog.warn("kiteffmpeg", "a warning of the library's own")
        assertEquals(listOf(FFmpegLogLine(FFmpegLogLevel.Warning, "kiteffmpeg", "a warning of the library's own")), warning.value)
        assertEquals(emptyList(), errors.value)
    }
}
