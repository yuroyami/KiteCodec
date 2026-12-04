package io.github.yuroyami.kiteffmpeg

import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * A transcode of a Dolby Vision profile 8.4 stream keeps its HLG base layer and drops the Dolby
 * Vision record, because the encoder writes no RPU (#274). The clip is the profile 5 fixture with
 * its record rewritten to profile 8 and base layer compatibility 4. Its picture declares no colour,
 * so the HLG of the output comes from the record.
 */
internal class DolbyVisionHlgTranscodeContractTest {
    private val paths = mutableListOf<String>()

    @AfterTest
    fun cleanup() {
        paths.forEach(::deleteContractPath)
        paths.clear()
    }

    /** The fixture with its dvcC record rewritten to profile 8 and compatibility [compatibility]. */
    private fun profile8Clip(compatibility: Int): String {
        val bytes = DolbyVisionFixtures.CLIP.copyOf()
        val box = (0..bytes.size - 4).single {
            bytes[it] == 'd'.code.toByte() && bytes[it + 1] == 'v'.code.toByte() &&
                (bytes[it + 2] == 'c'.code.toByte() || bytes[it + 2] == 'v'.code.toByte()) && bytes[it + 3] == 'C'.code.toByte()
        }
        // After the type: version major and minor, then 7 bits of profile, 6 of level and 3 flags,
        // then 4 bits of base layer compatibility.
        val record = box + 4
        val fields = ((bytes[record + 2].toInt() and 0xFF) shl 8) or (bytes[record + 3].toInt() and 0xFF)
        val rewritten = (8 shl 9) or (fields and 0x1FF)
        bytes[record + 2] = (rewritten shr 8).toByte()
        bytes[record + 3] = rewritten.toByte()
        bytes[record + 4] = ((compatibility shl 4) or (bytes[record + 4].toInt() and 0x0F)).toByte()
        return materializeContractMedia(bytes, sha256Hex(bytes)).also(paths::add)
    }

    private suspend fun transcode(input: String): StreamInfo {
        val output = contractOutputPath("mkv").also(paths::add)
        Transcoder.transcode(
            input = input,
            output = output,
            spec = VideoEncoderSpec(
                CodecId.Mpeg4,
                width = DolbyVisionFixtures.WIDTH,
                height = DolbyVisionFixtures.HEIGHT,
                frameRate = Rational(24, 1),
            ),
        )
        return MediaSource.open(output).use { it.primaryVideo!! }
    }

    @Test
    fun theRewrittenRecordReadsAsProfile84() = runTest {
        MediaSource.open(profile8Clip(compatibility = 4)).use { source ->
            val config = assertNotNull(source.primaryVideo?.video?.dolbyVision)
            assertEquals(8, config.profile)
            assertEquals(4, config.baseLayerCompatibility)
        }
    }

    @Test
    fun aProfile84TranscodeKeepsTheHlgBaseLayerAndDropsTheRecord() = runTest {
        val video = assertNotNull(transcode(profile8Clip(compatibility = 4)).video)
        assertNull(video.dolbyVision, "the Dolby Vision record of the output")
        assertEquals(ColorTransfer.AribStdB67, video.color.transfer, "the transfer of the output")
        assertEquals(ColorPrimaries.Bt2020, video.color.primaries, "the primaries of the output")
    }

    @Test
    fun anotherBaseLayerGetsNoHlg() = runTest {
        val video = assertNotNull(transcode(profile8Clip(compatibility = 1)).video)
        assertNull(video.dolbyVision, "the Dolby Vision record of the output")
        assertEquals(ColorTransfer.Unspecified, video.color.withoutGuesses().transfer, "the transfer of the output")
    }
}
