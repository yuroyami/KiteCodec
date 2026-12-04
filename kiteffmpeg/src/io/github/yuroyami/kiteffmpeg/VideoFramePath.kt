package io.github.yuroyami.kiteffmpeg

/** Where [Transcoder] keeps the decoded pictures between the decoder and the video encoder (#273). */
public enum class VideoFramePath {
    /** Each picture is in main memory when the filter and the encoder read it. */
    Memory,

    /**
     * Each picture stays in the memory of the video hardware from the decoder to the encoder. Only
     * VideoToolbox does this, when it both decodes and encodes the video.
     */
    Device,
}
