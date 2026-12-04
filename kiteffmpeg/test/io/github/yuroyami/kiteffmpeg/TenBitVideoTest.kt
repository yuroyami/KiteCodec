package io.github.yuroyami.kiteffmpeg

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The 10-bit HEVC encode of #274: the Main10 profile, the decoder route and Dolby Vision 8.4. */
class TenBitVideoTest {
    private fun spec(codec: CodecId, format: PixelFormat, options: Map<String, String> = emptyMap()) =
        VideoEncoderSpec(codec, width = 320, height = 240, pixelFormat = format, frameRate = Rational(25, 1), options = options)

    private fun stream(codec: CodecId, format: PixelFormat, dolbyVision: DolbyVisionConfig? = null) = StreamInfo(
        index = 0,
        type = MediaType.Video,
        codec = codec,
        timeBase = Rational(1, 25),
        durationMicros = 1_000_000,
        bitrateBps = 0,
        video = VideoStreamInfo(
            width = 320,
            height = 240,
            pixelFormat = format,
            frameRate = Rational(25, 1),
            sampleAspectRatio = Rational(1, 1),
            dolbyVision = dolbyVision,
        ),
    )

    private fun dolbyVision(profile: Int, compatibility: Int) = DolbyVisionConfig(
        versionMajor = 1,
        versionMinor = 0,
        profile = profile,
        level = 1,
        hasRpu = true,
        hasEnhancementLayer = false,
        hasBaseLayer = true,
        baseLayerCompatibility = compatibility,
    )

    @Test
    fun aP010HevcSpecAsksForMain10() {
        assertEquals("profile" to "2", impliedProfileOption(spec(CodecId.Hevc, PixelFormat.P010le)))
    }

    @Test
    fun otherSpecsAndANamedProfileAskForNothing() {
        assertNull(impliedProfileOption(spec(CodecId.Hevc, PixelFormat.Yuv420p)))
        assertNull(impliedProfileOption(spec(CodecId.H264, PixelFormat.P010le)))
        assertNull(impliedProfileOption(spec(CodecId.Hevc, PixelFormat.P010le, mapOf("profile" to "1"))))
    }

    @Test
    fun moreThanEightBitsIsReadFromTheFormatName() {
        listOf("yuv420p10le", "p010le", "yuv422p12be", "gray10le", "yuv420p9le", "p016le").forEach {
            assertTrue(holdsMoreThanEightBits(PixelFormat(it)), it)
        }
        listOf("yuv420p", "nv12", "yuvj420p", "rgb24", "rgba").forEach {
            assertFalse(holdsMoreThanEightBits(PixelFormat(it)), it)
        }
    }

    @Test
    fun aTenBitSourceDecodesInSoftwareOnAndroid() {
        assertNull(mediaCodecDecoderForTranscode(stream(CodecId.Hevc, PixelFormat.Yuv420p10le)))
        assertNull(mediaCodecDecoderForTranscode(stream(CodecId.Hevc, PixelFormat.P010le)))
        assertEquals(DecoderId("hevc_mediacodec"), mediaCodecDecoderForTranscode(stream(CodecId.Hevc, PixelFormat.Yuv420p)))
        assertEquals(DecoderId("h264_mediacodec"), mediaCodecDecoderForTranscode(stream(CodecId.H264, PixelFormat.Nv12)))
    }

    @Test
    fun aProfile84BaseLayerFillsItsSilencesWithHlg() {
        val filled = withDolbyVisionBaseLayer(ColorInfo.Unspecified, dolbyVision(profile = 8, compatibility = 4))
        assertEquals(ColorTransfer.AribStdB67, filled.transfer)
        assertEquals(ColorPrimaries.Bt2020, filled.primaries)
        assertEquals(ColorMatrix.Bt2020Ncl, filled.matrix)
        assertTrue(filled.transferSpecified && filled.primariesSpecified && filled.matrixSpecified)
    }

    @Test
    fun aDeclaredFieldAndOtherProfilesStayAsTheyAre() {
        val declared = ColorInfo(transfer = ColorTransfer.SmpteSt2084, transferSpecified = true)
        val kept = withDolbyVisionBaseLayer(declared, dolbyVision(profile = 8, compatibility = 4))
        assertEquals(ColorTransfer.SmpteSt2084, kept.transfer)
        assertEquals(ColorPrimaries.Bt2020, kept.primaries)
        assertSame(ColorInfo.Unspecified, withDolbyVisionBaseLayer(ColorInfo.Unspecified, dolbyVision(profile = 8, compatibility = 1)))
        assertSame(ColorInfo.Unspecified, withDolbyVisionBaseLayer(ColorInfo.Unspecified, dolbyVision(profile = 5, compatibility = 0)))
        assertSame(ColorInfo.Unspecified, withDolbyVisionBaseLayer(ColorInfo.Unspecified, null))
    }

    @Test
    fun aTranscodeOfAProfile84StreamWritesItsHlgBaseLayer() {
        val source = stream(CodecId.Hevc, PixelFormat.Yuv420p10le, dolbyVision(profile = 8, compatibility = 4))
        val inherited = spec(CodecId.Hevc, PixelFormat.P010le).inheriting(null, source)
        assertEquals(ColorTransfer.AribStdB67, inherited.color?.transfer)
        assertEquals(ColorPrimaries.Bt2020, inherited.color?.primaries)
    }
}
