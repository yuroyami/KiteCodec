package io.github.yuroyami.kiteffmpeg

import android.media.MediaCodecList

/** Android asks MediaCodecList, because FFmpeg opens a MediaCodec encoder without checking it (#274). */
internal actual object DeviceEncoders {
    actual fun requireProfile(encoder: String, spec: VideoEncoderSpec) {
        if (!needsMain10Check(encoder, spec)) return
        val listed = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder }
            .map { info ->
                ListedEncoder(info.name, info.supportedTypes.toList()) { type ->
                    val capabilities = info.getCapabilitiesForType(type)
                    ListedCapabilities(
                        profiles = capabilities.profileLevels.map { it.profile }.toIntArray(),
                        colorFormats = capabilities.colorFormats,
                    )
                }
            }
        main10Refusal(listed, spec.options[CODEC_NAME_OPTION])?.let { throw FFmpegException(it) }
    }
}

/** One encoder as MediaCodecList lists it, apart from Android's types so that a test can fake it. */
internal class ListedEncoder(
    val name: String,
    val types: List<String>,
    val capabilities: (type: String) -> ListedCapabilities,
)

/** The profiles and the input colour formats that an encoder lists for one type. */
internal class ListedCapabilities(val profiles: IntArray, val colorFormats: IntArray)

/** `MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10`. */
internal const val HEVC_PROFILE_MAIN10: Int = 0x2

/** `MediaCodecInfo.CodecCapabilities.COLOR_FormatYUVP010`, API 33. */
internal const val COLOR_FORMAT_YUV_P010: Int = 0x36

/** The `hevc_mediacodec` option that picks the device encoder by name. */
private const val CODEC_NAME_OPTION = "codec_name"

private const val HEVC_TYPE = "video/hevc"

/** Whether [spec] on [encoder] is a 10-bit HEVC encode that MediaCodecList must allow first. */
internal fun needsMain10Check(encoder: String, spec: VideoEncoderSpec): Boolean =
    encoder == "hevc_mediacodec" && spec.pixelFormat == PixelFormat.P010le

/**
 * The refusal of a 10-bit HEVC encode, or null when the encoder that FFmpeg opens lists the Main10
 * profile and P010 input. That encoder is [requestedName] when the spec names one. Otherwise it is
 * the first HEVC encoder of [encoders], the one that MediaCodec.createEncoderByType picks.
 */
internal fun main10Refusal(encoders: List<ListedEncoder>, requestedName: String?): FFmpegError.EncoderProfileUnsupported? {
    val chosen = if (requestedName != null) {
        encoders.firstOrNull { it.name == requestedName }
    } else {
        encoders.firstOrNull { encoder -> encoder.types.any { it.equals(HEVC_TYPE, ignoreCase = true) } }
    }
    val type = chosen?.types?.firstOrNull { it.equals(HEVC_TYPE, ignoreCase = true) }
    if (chosen == null || type == null) {
        val name = requestedName ?: "hevc_mediacodec"
        return FFmpegError.EncoderProfileUnsupported(
            name,
            "main10",
            "This device has no HEVC encoder named $name, so it cannot encode the 10-bit spec.",
        )
    }
    val capabilities = chosen.capabilities(type)
    val missing = buildList {
        if (HEVC_PROFILE_MAIN10 !in capabilities.profiles) add("Main10 profile")
        if (COLOR_FORMAT_YUV_P010 !in capabilities.colorFormats) add("P010 input")
    }
    if (missing.isEmpty()) return null
    return FFmpegError.EncoderProfileUnsupported(
        chosen.name,
        "main10",
        "The HEVC encoder ${chosen.name} lists no ${missing.joinToString(" and no ")}, so it cannot " +
            "encode the 10-bit spec. Encode at 8 bits, with PixelFormat.Yuv420p, instead.",
    )
}
