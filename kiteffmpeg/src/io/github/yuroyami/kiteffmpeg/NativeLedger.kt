package io.github.yuroyami.kiteffmpeg

import kotlinx.atomicfu.atomic

/**
 * The counts behind [FFmpeg.nativeObjectCounts], which every backend's safety net reports to
 * (#242). An owning frame or packet reports [opened] once, and then either [closed] or [leaked].
 */
internal object NativeLedger {
    private val liveFrames = atomic(0L)
    private val livePackets = atomic(0L)
    private val leakedFrames = atomic(0L)
    private val leakedPackets = atomic(0L)
    private val recording = atomic(false)

    var recordSites: Boolean
        get() = recording.value
        set(value) {
            recording.value = value
        }

    /** Counts one new owner of [kind], "Frame" or "Packet", and answers where it was made when sites are recorded. */
    fun opened(kind: String): String? {
        live(kind).incrementAndGet()
        return if (recording.value) Throwable("made here").stackTraceToString() else null
    }

    fun closed(kind: String) {
        live(kind).decrementAndGet()
    }

    /** Counts an owner the safety net freed, and logs the one warning for it. */
    fun leaked(kind: String, site: String?) {
        live(kind).decrementAndGet()
        (if (kind == PACKET) leakedPackets else leakedFrames).incrementAndGet()
        val where = if (site == null) "" else " It was made at:\n$site"
        FFmpegLog.warn(
            "kiteffmpeg",
            "A $kind was collected without close(); its native memory was freed late. Close every $kind you receive.$where",
        )
    }

    fun counts(): NativeObjectCounts =
        NativeObjectCounts(liveFrames.value, livePackets.value, leakedFrames.value, leakedPackets.value)

    private fun live(kind: String) = if (kind == PACKET) livePackets else liveFrames

    const val FRAME: String = "Frame"
    const val PACKET: String = "Packet"
}
