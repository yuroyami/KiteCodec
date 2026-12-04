@file:OptIn(KiteFFmpegLowLevelApi::class)

package io.github.yuroyami.kiteffmpeg

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * NVDEC and VAAPI on a machine that cannot open them (#217). The Linux JNI library loads with no
 * libva and no NVIDIA driver, a decoder opened with either fails typed, and a hardware decode
 * falls back to software. CI sets KITEFFMPEG_EXPECT_NO_GPU=1 on its Linux runners, which have no
 * GPU, so there both refusals are required. Elsewhere a machine with a device may open one.
 */
class LinuxHardwareFallbackTest {

    private val noGpu = System.getenv("KITEFFMPEG_EXPECT_NO_GPU") == "1"
    private val linux = "linux" in System.getProperty("os.name").orEmpty().lowercase()

    @Test
    fun cudaAndVaapiFailTypedWhereTheyCannotOpen() {
        val built = "--enable-vaapi" in FFmpeg.buildConfiguration
        val path = materializeContractMedia(ContractMedia.bytes, ContractMedia.sha256)
        MediaSource.open(path).use { source ->
            val stream = source.primaryVideo ?: error("the contract clip has no video stream")
            listOf(HardwareAccel.Cuda, HardwareAccel.Vaapi).forEach { accel ->
                val outcome = runCatching { source.openDecoder(stream, hardware = accel).close() }
                val error = outcome.exceptionOrNull()
                println("${accel.name}: ${error?.let { "refused with ${(it as? FFmpegException)?.error}" } ?: "opened"}")
                when {
                    !built -> assertIs<FFmpegError.Unsupported>((error as? FFmpegException)?.error, "${accel.name} on a build without it")
                    noGpu -> assertIs<FFmpegException>(error, "${accel.name} opened on a machine without a GPU")
                    error != null -> assertIs<FFmpegException>(error, "${accel.name} failed untyped")
                }
            }
        }
    }

    @Test
    fun aHardwareTranscodeWithoutADeviceDecodesEveryFrameInSoftware() {
        if (!linux) return println("Linux hardware fallback check degraded: this JVM runs on ${System.getProperty("os.name")}")
        val input = materializeContractMedia(ContractMedia.bytes, ContractMedia.sha256)
        val counts = listOf(VideoDecoding.Software, VideoDecoding.Hardware).map { decoding ->
            val output = contractOutputPath("mkv")
            try {
                runBlocking {
                    Transcoder.transcode(
                        input = input,
                        output = output,
                        spec = VideoEncoderSpec(CodecId.Mpeg4, width = 160, height = 120, frameRate = Rational(25, 1)),
                        videoDecoding = decoding,
                    )
                }
                runBlocking {
                    MediaSource.open(output).use { source ->
                        source.decodedFrames(checkNotNull(source.primaryVideo)).toList().onEach { it.close() }.size
                    }
                }
            } finally {
                deleteContractPath(output)
            }
        }
        assertTrue(counts[0] > 0, "the software transcode wrote no frame")
        assertEquals(counts[0], counts[1], "frames of the software and the hardware transcode")
    }
}
