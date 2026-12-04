package io.github.yuroyami.kiteffmpeg

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * The demuxers, by [MediaSource.formatName], whose packets after a cancel and a seek equal the
 * packets after a plain seek on the same source. ReadCancelContractTest checks each one (#284).
 * Every other demuxer makes [MediaSource.cancelRead] act as [MediaSource.interrupt].
 */
internal val demuxersRecoveringFromCancel: Set<String> = setOf(
    "mov,mp4,m4a,3gp,3g2,mj2",
    "matroska,webm",
    "mpegts",
    "hls",
    "ogg",
    "wav",
    "mp3",
    "flac",
)

/**
 * The demuxers of a live input, whose length is unknown, that recover in the same way (#299).
 * AsyncRuntimeContract checks a live HLS playlist, with a cut in the wait for the next playlist and
 * a cut in a segment read.
 */
internal val liveDemuxersRecoveringFromCancel: Set<String> = setOf("hls")

/**
 * True when a source of [formatName] reads again after a cancel and a seek. An input of a known
 * length recovers with a demuxer of [demuxersRecoveringFromCancel], and a live input with one of
 * [liveDemuxersRecoveringFromCancel].
 */
internal fun recoversFromCancel(formatName: String, seekable: Boolean, durationMicros: Long?): Boolean =
    seekable && formatName in (if (durationMicros != null) demuxersRecoveringFromCancel else liveDemuxersRecoveringFromCancel)

/** The state of the C read cell: 0 ready, 1 cut, 2 stop. */
internal fun readStateOf(cell: Int): ReadState = when (cell) {
    0 -> ReadState.Ready
    1 -> ReadState.NeedsSeek
    else -> ReadState.Stopped
}

/**
 * The byte sources a nested opener has open, so that a cancel reaches the one a read waits on.
 * Safe from any thread.
 */
internal class OpenByteSources {
    private val lock = SynchronizedObject()
    private val open = ArrayList<MediaByteSource>()

    fun add(source: MediaByteSource): Unit = synchronized(lock) { open += source }

    fun remove(source: MediaByteSource) {
        synchronized(lock) { open.remove(source) }
    }

    /** Calls [MediaByteSource.cancelRead] on each open source. A throw from one does not stop the rest. */
    fun cancelReads() {
        val now = synchronized(lock) { open.toList() }
        now.forEach { source -> source.cancelReadQuietly() }
    }
}

/** Calls [MediaByteSource.cancelRead] and keeps what it threw from the caller, who only asked to cut. */
internal fun MediaByteSource.cancelReadQuietly() {
    try {
        cancelRead()
    } catch (ignored: Throwable) {
        // The read it cut reports its own failure, if it has one.
    }
}
