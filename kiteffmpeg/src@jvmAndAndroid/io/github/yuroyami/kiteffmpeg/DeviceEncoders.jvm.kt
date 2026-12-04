package io.github.yuroyami.kiteffmpeg

/** What the device's own encoders list, where FFmpeg cannot ask before it opens one (#274). */
internal expect object DeviceEncoders {
    /**
     * Refuses [spec] with [FFmpegError.EncoderProfileUnsupported] when the device encoder behind
     * [encoder] does not list what the spec needs. Only Android checks anything.
     */
    fun requireProfile(encoder: String, spec: VideoEncoderSpec)
}
