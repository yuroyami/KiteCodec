package io.github.yuroyami.kiteffmpeg

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Two graphs of #222. The `rotate` filter turns a picture by any angle. The text recipe of
 * docs/recipes.md lays a picture that the app rendered with an alpha channel over the video with
 * `overlay`, which is how text and subtitles reach a picture without a text filter in the build.
 */
class RotateAndTextOverlayContractTest {
    private val micros = Rational(1, 1_000_000)

    /** A yuv420p picture whose luma at (x, y) is [luma] (x, y), with neutral chroma. */
    private fun picture(width: Int, height: Int, luma: (Int, Int) -> Int): Frame {
        val chroma = width / 2 * (height / 2)
        val bytes = ByteArray(width * height + 2 * chroma) { 128.toByte() }
        for (y in 0 until height) for (x in 0 until width) bytes[y * width + x] = luma(x, y).toByte()
        return Frame.ofVideo(bytes, width, height, PixelFormat.Yuv420p, ptsMicros = 0L)
    }

    /** The size and the planes of the one frame that the single-input graph [description] makes of [input]. */
    private class Filtered(val width: Int, val height: Int, val bytes: ByteArray) {
        fun luma(x: Int, y: Int): Int = bytes[y * width + x].toInt() and 0xFF
    }

    private fun filtered(description: String, input: Frame, width: Int, height: Int): Filtered = runBlocking {
        FilterGraph.buildVideo(description, width, height, PixelFormat.Yuv420p, micros, Rational(25, 1)).use { graph ->
            val frames = graph.process(flowOf(input)).toList()
            assertEquals(1, frames.size, "$description gave ${frames.size} frames")
            frames.single().use { Filtered(it.info.width, it.info.height, it.copyPlanesToByteArray()) }
        }
    }

    private fun assertLuma(label: String, expected: Int, actual: Int, tolerance: Int = 4) {
        assertTrue(abs(expected - actual) <= tolerance, "$label: expected luma $expected, got $actual")
    }

    @Test
    fun rotateTurnsAPictureAQuarterTurnClockwise() {
        // Bright on the left, dark on the right. A quarter turn clockwise puts the left edge at the top.
        val input = picture(64, 32) { x, _ -> if (x < 32) 235 else 16 }
        val out = filtered("rotate=PI/2:ow=ih:oh=iw", input, 64, 32)
        assertEquals(32 to 64, out.width to out.height)
        assertLuma("top half", 235, out.luma(16, 12))
        assertLuma("bottom half", 16, out.luma(16, 52))
    }

    @Test
    fun rotateByAnyAngleFillsTheUncoveredCorners() {
        val input = picture(64, 64) { _, _ -> 235 }
        val out = filtered("rotate=PI/6", input, 64, 64)
        assertEquals(64 to 64, out.width to out.height)
        assertLuma("the middle", 235, out.luma(32, 32))
        assertLuma("the top-left corner, filled black", 16, out.luma(0, 0))
    }

    /**
     * What an app hands the graph for a line of text: an RGBA picture, transparent around the
     * glyphs. Here the "glyph" is an opaque white block, then a half-transparent edge, then nothing.
     */
    private fun renderedText(width: Int, height: Int): Frame {
        val bytes = ByteArray(width * height * 4)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val alpha = when {
                    x < OPAQUE_COLUMNS -> 255
                    x < OPAQUE_COLUMNS + EDGE_COLUMNS -> 128
                    else -> 0
                }
                val at = (y * width + x) * 4
                bytes[at] = 255.toByte()
                bytes[at + 1] = 255.toByte()
                bytes[at + 2] = 255.toByte()
                bytes[at + 3] = alpha.toByte()
            }
        }
        return Frame.ofVideo(bytes, width, height, PixelFormat.Rgba, ptsMicros = 0L)
    }

    @Test
    fun theTextRecipeLaysRenderedTextOverTheVideo() {
        val main = VideoInput(128, 64, PixelFormat.Yuv420p, micros, Rational(25, 1))
        val text = VideoInput(32, 16, PixelFormat.Rgba, micros, Rational(25, 1))
        val lumas = mutableListOf<ByteArray>()
        FilterGraph.buildVideoMulti("[in0][in1]overlay=x=$X:y=$Y,format=yuv420p[out]", listOf(main, text)).use { graph ->
            val keep: (Frame) -> Unit = { frame ->
                assertEquals(PixelFormat.Yuv420p, frame.info.pixelFormat)
                lumas += frame.copyPlanesToByteArray()
            }
            graph.feedInput(0, picture(128, 64) { _, _ -> GREY }, keep)
            graph.feedInput(1, renderedText(32, 16), keep)
            graph.flushInput(0, keep)
            graph.flushInput(1, keep)
        }
        assertEquals(1, lumas.size, "the graph gave ${lumas.size} frames")
        val luma = { x: Int, y: Int -> lumas.single()[y * 128 + x].toInt() and 0xFF }
        assertLuma("the opaque text", 235, luma(X + 4, Y + 8))
        assertLuma("the half-transparent edge", (GREY + 235) / 2, luma(X + OPAQUE_COLUMNS + 4, Y + 8), tolerance = 6)
        assertLuma("the transparent part of the text picture", GREY, luma(X + 24, Y + 8))
        assertLuma("the video outside the text", GREY, luma(100, 50))
    }

    private companion object {
        const val GREY = 126
        const val X = 16
        const val Y = 8
        const val OPAQUE_COLUMNS = 12
        const val EDGE_COLUMNS = 8
    }
}
