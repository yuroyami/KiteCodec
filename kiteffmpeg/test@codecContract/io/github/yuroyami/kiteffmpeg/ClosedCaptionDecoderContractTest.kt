package io.github.yuroyami.kiteffmpeg

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The closed captions video frames carry, turned into timed text with no container stream behind
 * them (#179), buffered and in real time (#180). Each frame carries one field 1 caption pair, as an
 * A/53 SEI at 30 frames a second does: a pop-on HELLO on CC1, shown at its end of caption and taken
 * off a second later.
 */
@OptIn(KiteFFmpegLowLevelApi::class)
internal class ClosedCaptionDecoderContractTest {

    /** A CEA-608 byte with its odd parity bit set. */
    private fun odd(byte: Int): Byte = (if (onesIn7(byte) % 2 == 0) byte or 0x80 else byte).toByte()

    /** One frame's captions: a single field 1 pair. */
    private fun pair(a: Int, b: Int): ByteArray = byteArrayOf(0xFC.toByte(), odd(a), odd(b))

    /** The frames of the clip: resume loading, the letters, end of caption, nulls, then the erase. */
    private val frames: List<ByteArray> = buildList {
        add(pair(0x14, 0x20)); add(pair(0x14, 0x20))
        add(pair('H'.code, 'E'.code)); add(pair('L'.code, 'L'.code)); add(pair('O'.code, 0))
        add(pair(0x14, 0x2F)); add(pair(0x14, 0x2F))
        while (size < 29) add(pair(0, 0))
        add(pair(0x14, 0x2C)); add(pair(0x14, 0x2C))
    }

    private fun timeOf(frame: Int): Long = frame * 1_000_000L / 30

    private fun ClosedCaptionDecoder.captions(from: Long = 0): List<Subtitle> = buildList {
        frames.forEachIndexed { index, bytes -> decode(bytes, from + timeOf(index))?.let(::add) }
        drain()?.let(::add)
    }

    @Test
    fun theCaptionsFramesCarryBecomeTextAtTheirTimes() {
        val shown = ClosedCaptionDecoder.open().use { it.captions() }.filter { it.texts.isNotEmpty() }
        assertEquals(1, shown.size, "$shown")
        val caption = shown.single()
        assertEquals(timeOf(5), caption.startMicros, "the caption starts at its end of caption")
        assertEquals(timeOf(29), caption.endMicros, "the caption ends at its erase")
        assertTrue(caption.texts.single().endsWith("HELLO"), "the caption text: ${caption.texts}")
    }

    @Test
    fun theTimesAreTheCallersOwn() {
        val shown = ClosedCaptionDecoder.open().use { it.captions(from = 3_600_000_000L) }.first { it.texts.isNotEmpty() }
        assertEquals(3_600_000_000L + timeOf(5), shown.startMicros)
    }

    @Test
    fun inRealTimeEachAnswerIsTheScreenFromTheFrameThatChangedIt() {
        val answers = ClosedCaptionDecoder.open(realTime = true).use { decoder ->
            val given = ArrayList<Pair<Int, Subtitle>>()
            frames.forEachIndexed { index, bytes -> decoder.decode(bytes, timeOf(index))?.let { given += index to it } }
            assertNull(decoder.drain(), "the last answer already holds")
            given
        }
        assertEquals(listOf(5, 29), answers.map { it.first }, "answered at ${answers.map { it.first }}")
        val (shown, cleared) = answers.map { it.second }
        assertEquals(timeOf(5), shown.startMicros, "the caption shows from its end of caption")
        assertNull(shown.endMicros, "an answer in real time holds until the next")
        assertTrue(shown.texts.single().endsWith("HELLO"), "${shown.texts}")
        assertEquals(timeOf(29), cleared.startMicros, "the screen clears at its erase")
        assertNull(cleared.endMicros)
        assertTrue(cleared.texts.single().endsWith(",,"), "the erase leaves an empty screen: ${cleared.texts}")
    }

    /**
     * CC2 shares field 1 with CC1, and its codes name channel 2 in bit 0x08 of their first byte.
     * FFmpeg's decoder took them as CC1's, so CC2's erase blanked CC1's caption and its text joined
     * CC1's screen (#263). They now leave CC1's screen alone.
     */
    @Test
    fun theCodesAndTextOfCc2LeaveCc1sScreenAlone() {
        val cc2 = buildList {
            // CC2's erase displayed memory, then a CC2 pop-on caption of its own.
            add(pair(0x1C, 0x2C)); add(pair(0x1C, 0x2C))
            add(pair(0x1C, 0x20)); add(pair(0x1C, 0x20))
            add(pair('C'.code, 'D'.code))
            add(pair(0x1C, 0x2F)); add(pair(0x1C, 0x2F))
        }
        val answers = ClosedCaptionDecoder.open(realTime = true).use { decoder ->
            val given = ArrayList<Subtitle>()
            (frames.take(7) + cc2).forEachIndexed { index, bytes -> decoder.decode(bytes, timeOf(index))?.let { given += it } }
            given
        }
        assertTrue(answers.isNotEmpty() && answers.first().texts.single().endsWith("HELLO"), "CC1 shows HELLO: ${answers.map { it.texts }}")
        assertEquals(1, answers.size, "CC2 changed CC1's screen: ${answers.map { it.texts }}")
    }

    /** The CC2 half of the sequence above: an erase, then a pop-on caption of its own. */
    private val cc2Caption: List<ByteArray> = buildList {
        add(pair(0x1C, 0x2C)); add(pair(0x1C, 0x2C))
        add(pair(0x1C, 0x20)); add(pair(0x1C, 0x20))
        add(pair('C'.code, 'D'.code))
        add(pair(0x1C, 0x2F)); add(pair(0x1C, 0x2F))
    }

    /** One frame's captions: a single field 2 pair, cc_type 1. */
    private fun field2Pair(a: Int, b: Int): ByteArray = byteArrayOf(0xFD.toByte(), odd(a), odd(b))

    /** A pop-on caption in field 2: CC3 when [misc] is 0x15, CC4 when it is 0x1D. */
    private fun field2Caption(misc: Int, text: String): List<ByteArray> = buildList {
        add(field2Pair(misc, 0x20)); add(field2Pair(misc, 0x20))
        add(field2Pair(text[0].code, text[1].code))
        add(field2Pair(misc, 0x2F)); add(field2Pair(misc, 0x2F))
    }

    /** Every text a real-time decoder for [channel] answers with for [given], one frame each. */
    private fun textsOf(channel: CaptionChannel, given: List<ByteArray>): List<String> =
        ClosedCaptionDecoder.open(channel, realTime = true).use { decoder ->
            given.mapIndexedNotNull { index, bytes -> decoder.decode(bytes, timeOf(index)) }.flatMap { it.texts }
        }

    @Test
    fun aCc2DecoderShowsCc2sCaptionAndNotCc1s() {
        val texts = textsOf(CaptionChannel.CC2, frames.take(7) + cc2Caption)
        assertTrue(texts.any { it.endsWith("CD") }, "CC2 shows CD: $texts")
        assertTrue(texts.none { "HELLO" in it }, "CC2 showed CC1's caption: $texts")
    }

    @Test
    fun aCc1DecoderOpenedByChannelReadsWhatTheOldOpenReads() {
        val byChannel = textsOf(CaptionChannel.CC1, frames.take(7) + cc2Caption)
        val old = ClosedCaptionDecoder.open(realTime = true).use { decoder ->
            (frames.take(7) + cc2Caption).mapIndexedNotNull { index, bytes -> decoder.decode(bytes, timeOf(index)) }.flatMap { it.texts }
        }
        assertEquals(old, byChannel)
        assertTrue(byChannel.single().endsWith("HELLO"), "$byChannel")
    }

    @Test
    fun field2CaptionsShowOnCc3AndNeverOnCc1() {
        val given = field2Caption(0x15, "EF")
        assertTrue(textsOf(CaptionChannel.CC3, given).any { it.endsWith("EF") }, "CC3 shows EF: ${textsOf(CaptionChannel.CC3, given)}")
        assertEquals(emptyList(), textsOf(CaptionChannel.CC1, given), "CC1 read field 2")
    }

    @Test
    fun cc4KeepsOnlyItsOwnHalfOfField2() {
        val given = field2Caption(0x15, "EF") + field2Caption(0x1D, "GH")
        val cc4 = textsOf(CaptionChannel.CC4, given)
        val cc3 = textsOf(CaptionChannel.CC3, given)
        assertTrue(cc4.any { it.endsWith("GH") }, "CC4 shows GH: $cc4")
        assertTrue(cc4.none { "EF" in it }, "CC4 showed CC3's caption: $cc4")
        assertTrue(cc3.any { it.endsWith("EF") }, "CC3 shows EF: $cc3")
        assertTrue(cc3.none { "GH" in it }, "CC3 showed CC4's caption: $cc3")
    }

    @Test
    fun cc3TextGoesOnAfterAnXdsPacketWithoutANewControlCode() {
        // An XDS packet between EF and GH: its start, one data pair and the 0x0f end with its checksum.
        val given = listOf(
            field2Pair(0x15, 0x20), field2Pair(0x15, 0x20), field2Pair('E'.code, 'F'.code),
            field2Pair(0x01, 0x03), field2Pair('X'.code, 'Y'.code), field2Pair(0x0F, 0x1D),
            field2Pair('G'.code, 'H'.code), field2Pair(0x15, 0x2F), field2Pair(0x15, 0x2F),
        )
        val texts = textsOf(CaptionChannel.CC3, given)
        assertTrue(texts.any { it.endsWith("EFGH") }, "CC3 shows EFGH: $texts")
        assertTrue(texts.none { "XY" in it }, "CC3 showed the XDS data: $texts")
    }

    @Test
    fun aField1PairBelow0x10IsNotXds() {
        val given = listOf(
            pair(0x14, 0x20), pair(0x14, 0x20), pair('A'.code, 'B'.code), pair(0x05, 0x01),
            pair('C'.code, 'D'.code), pair(0x14, 0x2F), pair(0x14, 0x2F),
        )
        val texts = textsOf(CaptionChannel.CC1, given)
        assertTrue(texts.any { it.endsWith("ABCD") }, "CC1 shows ABCD: $texts")
    }

    @Test
    fun framesWithoutCaptionTextGiveNothing() {
        ClosedCaptionDecoder.open().use { decoder ->
            repeat(60) { assertNull(decoder.decode(pair(0, 0), timeOf(it))) }
            assertNull(decoder.decode(ByteArray(0), timeOf(60)))
            assertNull(decoder.drain())
        }
    }

    @Test
    fun damagedBytesCostTheirOwnCaptionAndNothingMore() {
        ClosedCaptionDecoder.open().use { decoder ->
            // Bytes that are no caption pair at all, and a pair whose valid flag is clear.
            decoder.decode(byteArrayOf(1, 2), 0)
            decoder.decode(byteArrayOf(0xF8.toByte(), 0x7F, 0x7F), 0)
            decoder.flush()
            val shown = decoder.captions(from = 1_000_000L).firstOrNull { it.texts.isNotEmpty() }
            assertNotNull(shown, "a caption after the damage was lost")
            assertTrue(shown.texts.single().endsWith("HELLO"), "${shown.texts}")
        }
    }
}

/** The ones among the low seven bits, the bits a CEA-608 byte carries before its parity bit. */
private fun onesIn7(value: Int): Int = (0 until 7).count { (value shr it) and 1 == 1 }
