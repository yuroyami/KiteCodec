package io.github.yuroyami.kiteffmpeg

/** How [Transcoder] decodes the video it encodes again (#273). */
public enum class VideoDecoding {
    /** Every picture decodes on the CPU. */
    Software,

    /**
     * The platform's hardware decoder, where the running build carries one for the stream:
     * VideoToolbox on Apple platforms, MediaCodec on Android, Direct3D 11 on Windows, and on Linux
     * NVDEC first and VA-API second. A stream that no hardware decoder takes decodes in software. Each
     * picture is copied into main memory before the filter and the encoder, unless VideoToolbox
     * also encodes it and the filter works on the device ([VideoFramePath.Device]). An AV1 stream opens
     * FFmpeg's native `av1` decoder with the device and moves to `libdav1d` when no hardware
     * picture comes, and the transcode logs which of the two runs.
     */
    Hardware,
}
