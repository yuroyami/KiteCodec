package io.github.yuroyami.kiteffmpeg

/** The hardware decoder that [VideoDecoding.Hardware] tries for one video stream (#273). */
internal sealed interface HardwareVideoRoute {
    /** A device context behind the ordinary decoder: VideoToolbox or Direct3D 11. */
    class Accel(val accel: HardwareAccel) : HardwareVideoRoute

    /** A decoder that is the hardware path under its own name: Android's MediaCodec. */
    class Named(val decoder: DecoderId) : HardwareVideoRoute
}

/** The MediaCodec decoder the Android builds carry for [codec], or null when there is none. */
internal fun mediaCodecDecoderFor(codec: CodecId): DecoderId? =
    if (codec.name in MEDIA_CODEC_DECODED) DecoderId("${codec.name}_mediacodec") else null

private val MEDIA_CODEC_DECODED = setOf("h264", "hevc", "av1", "vp9", "vp8")

/** Logs why a hardware decoder did not open, before the software decoder opens instead. */
internal fun warnHardwareFallback(stream: StreamInfo, refused: Throwable) {
    FFmpegLog.warn(
        "kiteffmpeg",
        "The hardware decoder did not open for video stream ${stream.index} (${stream.codec.name}): " +
            "${refused.message}. The transcode decodes it in software.",
    )
}

/** Hands [frame] on in main memory: a hardware frame is downloaded and closed, any other passes as is. */
internal inline fun inMemory(frame: Frame, use: (Frame) -> Unit) {
    if (!frame.info.isHardware) return use(frame)
    val downloaded = try {
        frame.downloadFromHardware()
    } finally {
        frame.close()
    }
    use(downloaded)
}
