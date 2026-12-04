package io.github.yuroyami.kiteffmpeg

import io.github.yuroyami.kiteffmpeg.dsl.DemuxFlag
import io.github.yuroyami.kiteffmpeg.dsl.DemuxOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** FFmpeg.options lists the options of a component from FFmpeg's own tables at run time (#44). */
internal class ComponentOptionsContractTest {

    private fun options(kind: FFmpegComponent, name: String): List<FFmpegOption> =
        assertNotNull(FFmpeg.options(kind, name), "the build has no $kind $name")

    private fun List<FFmpegOption>.named(name: String): FFmpegOption =
        assertNotNull(firstOrNull { it.name == name }, "no option $name in ${map { it.name }}")

    @Test
    fun aDemuxerListsEveryOptionTheTypedDemuxOptionsSet() {
        val mov = options(FFmpegComponent.Demuxers, "mov")
        val typed = DemuxOptions(
            probeSizeBytes = 1,
            analyzeDurationMicros = 1,
            fpsProbeFrames = 1,
            flags = DemuxFlag.entries.toSet(),
            formatWhitelist = setOf("mov"),
            protocolWhitelist = setOf("file"),
        ).compile().map { it.first }
        assertEquals(listOf("probesize", "analyzeduration", "fpsprobesize", "fflags", "format_whitelist", "protocol_whitelist"), typed)
        for (name in typed) assertFalse(mov.named(name).isPrivate, "$name belongs to the format context")
        val fflags = mov.named("fflags")
        assertEquals(FFmpegOptionType.Flags, fflags.type)
        val flagNames = fflags.constants.map { it.name }
        for (flag in DemuxFlag.entries) assertTrue(flag.ff in flagNames, "fflags has no ${flag.ff} in $flagNames")
    }

    @Test
    fun theComponentsOwnOptionsComeFirstWithTheirTypeAndDefault() {
        val mov = options(FFmpegComponent.Demuxers, "mov")
        assertTrue(mov.first().isPrivate, "the first option is ${mov.first()}")
        val editList = mov.named("ignore_editlist")
        assertTrue(editList.isPrivate)
        assertEquals(FFmpegOptionType.Boolean, editList.type)
        assertEquals("false", editList.defaultValue)
        val probe = mov.named("probesize")
        assertEquals(FFmpegOptionType.Int64, probe.type)
        assertEquals("5000000", probe.defaultValue)
        assertEquals(32.0, probe.min)
        assertEquals(Long.MAX_VALUE.toDouble(), probe.max)
        assertEquals("set probing size", probe.help)
        assertNull(mov.named("format_whitelist").defaultValue, "a string option without a default")
        assertEquals(mov, options(FFmpegComponent.Demuxers, "mov,mp4,m4a,3gp,3g2,mj2"), "the listed name and one of its names")
    }

    @Test
    fun aCodecKeepsTheContextOptionsOfItsDirectionAndMediaType() {
        val decoder = options(FFmpegComponent.Decoders, "h264").map { it.name }
        val encoder = options(FFmpegComponent.Encoders, "aac").map { it.name }
        assertTrue("threads" in decoder && "is_avc" in decoder, "h264 decoder: $decoder")
        assertFalse("b" in decoder, "a bit rate is a writing option")
        assertFalse("ar" in decoder, "a sample rate is an audio option")
        assertTrue("b" in encoder && "ar" in encoder && "aac_coder" in encoder, "aac encoder: $encoder")
        assertFalse("g" in encoder, "a picture group is a video option")
    }

    @Test
    fun aProtocolListsItsOwnOptionsAndABitstreamFilterMayListNone() {
        val file = options(FFmpegComponent.InputProtocols, "file")
        assertTrue(file.isNotEmpty() && file.all { it.isPrivate }, "file protocol: $file")
        assertEquals("true", file.named("truncate").defaultValue)
        assertEquals(emptyList(), options(FFmpegComponent.BitstreamFilters, "null"))
        val aresample = options(FFmpegComponent.Filters, "aresample")
        assertTrue(aresample.named("sample_rate").isPrivate)
        assertFalse(aresample.named("enable").isPrivate)
    }

    @Test
    fun aComponentTheBuildDoesNotCarryAnswersNull() {
        for (kind in FFmpegComponent.entries) assertNull(FFmpeg.options(kind, "no_such_component"), "$kind")
    }
}
