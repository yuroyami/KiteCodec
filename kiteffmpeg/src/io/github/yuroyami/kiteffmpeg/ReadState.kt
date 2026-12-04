package io.github.yuroyami.kiteffmpeg

/**
 * Whether the reads of a [MediaSource] or an [AsyncMediaSource] can go on (#284). Read it from
 * [MediaSource.readState] or [AsyncMediaSource.readState].
 */
public enum class ReadState {

    /** Reads work. */
    Ready,

    /**
     * A read was cancelled with `cancelRead` on a source that recovers from it. Every read fails
     * with [FFmpegError.ReadCancelled] until a seek succeeds, and the state is [Ready] again.
     */
    NeedsSeek,

    /**
     * The source was interrupted, or a read of a source that does not recover was cancelled. Every
     * read fails with [FFmpegError.Interrupted], and the state never changes again. Close the source.
     */
    Stopped,
}
