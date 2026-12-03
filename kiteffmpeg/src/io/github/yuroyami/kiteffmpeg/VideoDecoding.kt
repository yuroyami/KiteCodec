package io.github.yuroyami.kiteffmpeg

/** How [Transcoder] decodes the video it encodes again (#273). */
public enum class VideoDecoding {
    /** Every picture decodes on the CPU. */
    Software,

    /**
     * The platform's hardware decoder, where the running build carries one for the stream:
     * VideoToolbox on Apple platforms, MediaCodec on Android and Direct3D 11 on Windows. A stream
     * that no hardware decoder takes decodes in software, and so does Linux, which has none. Each
     * picture is copied into main memory before the filter and the encoder.
     */
    Hardware,
}
