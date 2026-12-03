package io.github.yuroyami.kiteffmpeg

/**
 * How many frames and packets hold native memory now, and how many were collected without
 * `close()`, as [FFmpeg.nativeObjectCounts] answers them (#242).
 *
 * Only a frame or packet that owns its native memory counts: one from a decoder, a reader, a
 * filter graph or a factory such as [Frame.ofVideo]. A view onto another frame's memory does not.
 * A leaked object was freed by the safety net of its backend, which also logs one warning for it.
 */
public class NativeObjectCounts internal constructor(
    /** Frames that hold native memory and are not closed or collected yet. */
    public val liveFrames: Long,
    /** Packets that hold native memory and are not closed or collected yet. */
    public val livePackets: Long,
    /** Frames that were collected without `close()` since the process or the page started. */
    public val leakedFrames: Long,
    /** Packets that were collected without `close()` since the process or the page started. */
    public val leakedPackets: Long,
) {
    override fun equals(other: Any?): Boolean =
        other is NativeObjectCounts && liveFrames == other.liveFrames && livePackets == other.livePackets &&
            leakedFrames == other.leakedFrames && leakedPackets == other.leakedPackets

    override fun hashCode(): Int =
        ((liveFrames.hashCode() * 31 + livePackets.hashCode()) * 31 + leakedFrames.hashCode()) * 31 + leakedPackets.hashCode()

    override fun toString(): String =
        "NativeObjectCounts(liveFrames=$liveFrames, livePackets=$livePackets, leakedFrames=$leakedFrames, leakedPackets=$leakedPackets)"
}
