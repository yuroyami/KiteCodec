package io.github.yuroyami.kiteffmpeg

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which transcodes keep their pictures on the device (#273). */
class DeviceVideoPlanTest {
    private fun stream(codec: CodecId, format: PixelFormat) = StreamInfo(
        index = 0,
        type = MediaType.Video,
        codec = codec,
        timeBase = Rational(1, 25),
        durationMicros = 1_000_000,
        bitrateBps = 0,
        video = VideoStreamInfo(width = 320, height = 240, pixelFormat = format, frameRate = Rational(25, 1), sampleAspectRatio = Rational(1, 1)),
    )

    private fun spec(format: PixelFormat) =
        VideoEncoderSpec(CodecId.Hevc, width = 320, height = 240, pixelFormat = format, frameRate = Rational(25, 1))

    @Test
    fun eightBitVideoStaysOnTheDeviceAsNv12() {
        assertEquals(PixelFormat.Nv12, deviceSoftwareFormat(stream(CodecId.H264, PixelFormat.Yuv420p), spec(PixelFormat.Yuv420p)))
        assertEquals(PixelFormat.Nv12, deviceSoftwareFormat(stream(CodecId.Hevc, PixelFormat.Nv12), spec(PixelFormat.Nv12)))
    }

    @Test
    fun tenBitVideoStaysOnTheDeviceOnlyForA10BitSpec() {
        val source = stream(CodecId.Hevc, PixelFormat.Yuv420p10le)
        assertEquals(PixelFormat.P010le, deviceSoftwareFormat(source, spec(PixelFormat.P010le)))
        assertNull(deviceSoftwareFormat(source, spec(PixelFormat.Yuv420p)))
        assertNull(deviceSoftwareFormat(stream(CodecId.H264, PixelFormat.Yuv420p), spec(PixelFormat.P010le)))
    }

    @Test
    fun otherCodecsAndChromaFormatsGoThroughMemory() {
        assertNull(deviceSoftwareFormat(stream(CodecId.Av1, PixelFormat.Yuv420p), spec(PixelFormat.Yuv420p)))
        assertNull(deviceSoftwareFormat(stream(CodecId.Vp9, PixelFormat.Yuv420p), spec(PixelFormat.Yuv420p)))
        assertNull(deviceSoftwareFormat(stream(CodecId.H264, PixelFormat.Yuv422p), spec(PixelFormat.Yuv420p)))
    }

    @Test
    fun onlyAChainOfDeviceFiltersInTheBuildStaysOnTheDevice() {
        val all: (String) -> Boolean = { true }
        assertTrue(filterStaysOnDevice(null, all))
        assertTrue(filterStaysOnDevice("scale_vt=w=1280:h=720", all))
        assertTrue(filterStaysOnDevice("scale_vt=w=1280:h=720,scale_vt@second=w=640:h=360", all))
        assertFalse(filterStaysOnDevice("scale_vt=w=1280:h=720", { false }), "a build without the filter")
        assertFalse(filterStaysOnDevice("scale=1280:720", all))
        assertFalse(filterStaysOnDevice("scale_vt=w=1280:h=720,hflip", all))
        assertFalse(filterStaysOnDevice("transpose_vt=dir=clock", all), "no build carries transpose_vt")
        assertFalse(filterStaysOnDevice("[in]scale_vt=w=1280:h=720[out]", all))
        assertFalse(filterStaysOnDevice("scale_vt=w='iw/2':h=360", all))
    }

    @Test
    fun onlyVideoToolboxEncodersTakeHardwareFrames() {
        assertTrue(encodesWithVideoToolbox("hevc_videotoolbox"))
        assertTrue(encodesWithVideoToolbox("h264_videotoolbox"))
        assertFalse(encodesWithVideoToolbox("hevc_mediacodec"))
        assertFalse(encodesWithVideoToolbox("mpeg4"))
    }

    @Test
    fun aSoftwareDecodeNeverTakesTheDevicePath() {
        val source = stream(CodecId.H264, PixelFormat.Yuv420p)
        assertNull(deviceFramePlan(VideoDecoding.Software, source, spec(PixelFormat.Yuv420p), null))
        assertNull(deviceFramePlan(VideoDecoding.Hardware, null, spec(PixelFormat.Yuv420p), null))
        assertNull(deviceFramePlan(VideoDecoding.Hardware, source, null, null))
    }
}
