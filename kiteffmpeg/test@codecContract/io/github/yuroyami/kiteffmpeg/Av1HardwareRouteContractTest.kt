@file:OptIn(KiteFFmpegLowLevelApi::class)

package io.github.yuroyami.kiteffmpeg

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The AV1 hardware route (#288). Looked up by codec id, AV1 answers libdav1d, which has no
 * hwaccel, so a hardware request used to decode in software with no sign of it. The route opens
 * FFmpeg's native `av1` decoder with the device and falls back to libdav1d, with every picture,
 * when no hardware picture comes.
 *
 * A 4:4:4 stream forces the fallback on every machine: FFmpeg's native AV1 decoder offers no
 * hardware format for it. A 4:2:0 stream takes the hardware path on an Apple chip with AV1
 * decode and falls back on any other, an M2 among them. Both run where the build carries an
 * accelerator, VideoToolbox or Direct3D 11, and the host has an AV1 encoder for the clips.
 */
class Av1HardwareRouteContractTest {
    private val paths = mutableListOf<String>()

    @AfterTest
    fun cleanup() {
        paths.forEach(::deleteContractPath)
        paths.clear()
    }

    /** The accelerator this build carries, or null where it carries none. */
    private fun accel(): HardwareAccel? = when {
        "--enable-videotoolbox" in FFmpeg.buildConfiguration -> HardwareAccel.VideoToolbox
        "--enable-d3d11va" in FFmpeg.buildConfiguration -> HardwareAccel.D3d11va
        else -> null
    }

    /** Twelve AV1 pictures of moving test pattern in [pixelFormat], or null without a host encoder. */
    private fun av1Clip(pixelFormat: String): String? {
        val out = contractOutputPath("mkv").also(paths::add)
        val made = MediaOracle.generate(
            listOf(
                "-f", "lavfi", "-i", "testsrc2=size=128x96:rate=24:duration=0.5",
                "-c:v", "libaom-av1", "-cpu-used", "8", "-g", "6", "-pix_fmt", pixelFormat,
            ),
            out,
        )
        return out.takeIf { made }
    }

    private class Decoded(val route: Int, val hardware: List<Boolean>, val pictures: List<Pair<Long?, ByteArray>>)

    /** Every picture of the first video stream, through a decoder opened with [hardware]. */
    private fun decode(file: String, hardware: HardwareAccel?): Decoded = MediaSource.open(file).use { source ->
        val stream = checkNotNull(source.primaryVideo)
        source.openDecoder(stream, hardware = hardware).use { decoder ->
            val flags = mutableListOf<Boolean>()
            val pictures = mutableListOf<Pair<Long?, ByteArray>>()
            fun drain() {
                while (true) {
                    val frame = decoder.receive() ?: return
                    frame.use {
                        flags += it.info.isHardware
                        val bytes = if (it.info.isHardware) ByteArray(0) else it.copyPlanesToByteArray()
                        pictures += it.info.pts to bytes
                    }
                }
            }
            source.openPacketReader(listOf(stream)).use { reader ->
                while (true) {
                    val packet = reader.read() ?: break
                    packet.use { while (!decoder.send(it)) drain() }
                    drain()
                }
            }
            decoder.send(null)
            drain()
            Decoded(decoder.hardwareRoute, flags, pictures)
        }
    }

    private fun assertSameAsDav1d(routed: Decoded, plain: Decoded) {
        assertTrue(routed.hardware.none { it }, "a picture of the fallback is a hardware frame")
        assertEquals(plain.pictures.map { it.first }, routed.pictures.map { it.first }, "the times of the fallback")
        plain.pictures.indices.forEach { index ->
            assertContentEquals(plain.pictures[index].second, routed.pictures[index].second, "picture $index")
        }
    }

    @Test
    fun aStreamWithNoHardwareFormatFallsBackToDav1dWithEveryPicture() {
        val accel = accel() ?: return println("AV1 route degraded: this build carries no accelerator")
        val clip = av1Clip("yuv444p") ?: return println("AV1 route degraded: no host AV1 encoder")
        val plain = decode(clip, hardware = null)
        assertEquals(12, plain.pictures.size, "pictures of a plain dav1d decode")
        val routed = decode(clip, accel)
        assertEquals(HardwareRouteState.SOFTWARE, routed.route, "the route of a 4:4:4 stream through ${accel.name}")
        assertSameAsDav1d(routed, plain)
    }

    @Test
    fun aMainProfileStreamDecodesInHardwareOrFallsBackWithEveryPicture() {
        val accel = accel() ?: return println("AV1 route degraded: this build carries no accelerator")
        val clip = av1Clip("yuv420p") ?: return println("AV1 route degraded: no host AV1 encoder")
        val plain = decode(clip, hardware = null)
        val routed = decode(clip, accel)
        if (routed.route == HardwareRouteState.HARDWARE) {
            println("AV1 route: this machine decodes AV1 in hardware through ${accel.name}")
            assertEquals(plain.pictures.map { it.first }, routed.pictures.map { it.first }, "the times of the hardware decode")
            assertTrue(routed.hardware.all { it }, "a picture of the hardware path is a software frame")
        } else {
            println("AV1 route: this machine has no AV1 decode through ${accel.name}; the route fell back")
            assertEquals(HardwareRouteState.SOFTWARE, routed.route, "the route of a 4:2:0 stream through ${accel.name}")
            assertSameAsDav1d(routed, plain)
        }
    }

    @Test
    fun aHardwareTranscodeOfAnAv1StreamTheHardwareRefusesLogsTheFallback() {
        val accel = accel() ?: return println("AV1 route degraded: this build carries no accelerator")
        val clip = av1Clip("yuv444p") ?: return println("AV1 route degraded: no host AV1 encoder")
        val lines = mutableListOf<String>()
        val output = contractOutputPath("mkv").also(paths::add)
        FFmpeg.addLogListener(FFmpegLogLevel.Warning) { _, component, message ->
            if (component == "kiteffmpeg") lines += message
        }.use {
            runBlocking {
                Transcoder.transcode(
                    input = clip,
                    output = output,
                    spec = VideoEncoderSpec(CodecId.Mpeg4, width = 128, height = 96, frameRate = Rational(24, 1)),
                    videoDecoding = VideoDecoding.Hardware,
                )
            }
        }
        val fallback = lines.filter { "libdav1d" in it }
        assertEquals(1, fallback.size, "fallback lines of the transcode: $lines")
        assertTrue("through ${accel.name}" in fallback.single(), fallback.single())
        val pictures = MediaSource.open(output).use { source ->
            runBlocking { source.decodedFrames(checkNotNull(source.primaryVideo)).toList().onEach { it.close() }.size }
        }
        assertEquals(12, pictures, "pictures of the transcode")
    }
}
