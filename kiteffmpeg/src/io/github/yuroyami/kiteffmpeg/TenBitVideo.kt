package io.github.yuroyami.kiteffmpeg

/**
 * The profile option that a 10-bit HEVC spec needs, Main10 (#274), as a key and a value, or null.
 * A P010 spec gets it unless its options name a profile. The value is FFmpeg's
 * `AV_PROFILE_HEVC_MAIN_10`, which the MediaCodec and VideoToolbox encoders both read.
 */
internal fun impliedProfileOption(spec: VideoEncoderSpec): Pair<String, String>? =
    if (spec.codec == CodecId.Hevc && spec.pixelFormat == PixelFormat.P010le && PROFILE_KEY !in spec.options) {
        PROFILE_KEY to AV_PROFILE_HEVC_MAIN_10.toString()
    } else null

private const val PROFILE_KEY = "profile"
private const val AV_PROFILE_HEVC_MAIN_10 = 2

/** Whether [format] holds more than 8 bits a sample, such as yuv420p10le or p010le. */
internal fun holdsMoreThanEightBits(format: PixelFormat): Boolean = HIGH_BIT_DEPTH.containsMatchIn(format.name)

private val HIGH_BIT_DEPTH = Regex("(9|10|12|14|16)(le|be)$")

/**
 * The MediaCodec decoder that [VideoDecoding.Hardware] opens for [stream] on Android, or null for
 * the software decoder. A source of more than 8 bits decodes in software (#274): FFmpeg's
 * MediaCodec decoders give 10-bit pictures only on request, and that path waits for a phone check.
 */
internal fun mediaCodecDecoderForTranscode(stream: StreamInfo): DecoderId? {
    val format = stream.video?.pixelFormat
    if (format != null && holdsMoreThanEightBits(format)) return null
    return mediaCodecDecoderFor(stream.codec)
}

/**
 * [declared] with the colour of a Dolby Vision profile 8.4 base layer, HLG in BT.2020, filled into
 * its silences (#274). A transcode keeps that base layer and drops the Dolby Vision record, because
 * the encoder writes no RPU. Any other stream, or a field the source declared, is left as it is.
 */
internal fun withDolbyVisionBaseLayer(declared: ColorInfo, config: DolbyVisionConfig?): ColorInfo {
    if (config == null || config.profile != 8 || config.baseLayerCompatibility != DV_HLG_COMPATIBLE) return declared
    var color = declared
    if (color.transfer == ColorTransfer.Unspecified) {
        color = color.copy(transfer = ColorTransfer.AribStdB67, transferSpecified = true)
    }
    if (color.primaries == ColorPrimaries.Unspecified) {
        color = color.copy(primaries = ColorPrimaries.Bt2020, primariesSpecified = true)
    }
    if (color.matrix == ColorMatrix.Unspecified) {
        color = color.copy(matrix = ColorMatrix.Bt2020Ncl, matrixSpecified = true)
    }
    return color
}

/** `dv_bl_signal_compatibility_id` 4: the base layer is HLG. */
private const val DV_HLG_COMPATIBLE = 4
