package io.github.yuroyami.kiteffmpeg

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An encoder that only some builds link is named with those builds when it is missing (#219):
 * libvpx on the desktop, and the MediaCodec encoders of VP8, VP9 and AV1 on Android.
 */
class EncoderPlatformsTest {

    @Test
    fun libvpxNamesTheDesktopBuilds() {
        val hint = encoderElsewhere(EncoderId.LibVpxVp9.name)
        assertTrue("'libvpx-vp9'" in hint && "desktop builds" in hint, hint)
        assertTrue("macOS, Linux and Windows" in hint, hint)
    }

    @Test
    fun theMediaCodecEncodersNameTheAndroidBuilds() {
        assertEquals(
            listOf("vp8_mediacodec", "vp9_mediacodec", "av1_mediacodec"),
            listOf(EncoderId.Vp8MediaCodec, EncoderId.Vp9MediaCodec, EncoderId.Av1MediaCodec).map { it.name },
        )
        listOf(EncoderId.Vp8MediaCodec, EncoderId.Vp9MediaCodec, EncoderId.Av1MediaCodec).forEach { encoder ->
            assertTrue("Android builds" in encoderElsewhere(encoder.name), encoderElsewhere(encoder.name))
        }
    }

    @Test
    fun anEncoderThatEveryBuildOrNoBuildLinksAddsNothing() {
        assertEquals("", encoderElsewhere(EncoderId.Aac.name))
        assertEquals("", encoderElsewhere(EncoderId.Libx264.name))
        // No build links SVT-AV1, so its hint would point nowhere.
        assertEquals("", encoderElsewhere(EncoderId.LibSvtAv1.name))
    }

    @Test
    fun aFormatWithoutAnEncoderNamesTheBuildsOfEachEncoderForIt() {
        val vp9 = formatEncodersElsewhere(CodecId.Vp9)
        assertTrue("'libvpx-vp9' is in the desktop builds" in vp9 && "'vp9_mediacodec' is in the Android builds" in vp9, vp9)
        val av1 = formatEncodersElsewhere(CodecId.Av1)
        assertTrue(av1.startsWith(" The encoder 'av1_mediacodec' is in the Android builds only, on a device that has that hardware encoder."), av1)
        listOf("av1_nvenc", "av1_vaapi", "av1_amf", "av1_mf").forEach { assertTrue("'$it' is in" in av1, av1) }
        assertEquals("", formatEncodersElsewhere(CodecId.H264))
    }

    @Test
    fun theLinuxAndWindowsHardwareEncodersNameTheirBuildsAndTheirDriver() {
        listOf("h264", "hevc", "av1").forEach { codec ->
            assertTrue("Linux and Windows builds only" in encoderElsewhere("${codec}_nvenc") && "NVIDIA" in encoderElsewhere("${codec}_nvenc"))
            assertTrue("Linux builds only" in encoderElsewhere("${codec}_vaapi") && "VA-API" in encoderElsewhere("${codec}_vaapi"))
            assertTrue("Windows builds only" in encoderElsewhere("${codec}_amf") && "AMD" in encoderElsewhere("${codec}_amf"))
            assertTrue("Media Foundation" in encoderElsewhere("${codec}_mf"), encoderElsewhere("${codec}_mf"))
        }
    }
}
