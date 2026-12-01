package io.github.yuroyami.kiteffmpeg

import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A public video graph is built for the colour its input frames carry (#281), as a transcode's
 * graph already is (#214). A same-size `scale=320:240` over BT.709 full-range frames keeps their
 * tags and their pixels when the graph knows the colour. Without it, the scale takes FFmpeg's
 * default for an unknown input and changes the pixels, as before.
 */
class FilterGraphInputColourContractTest {

    private val paths = mutableListOf<String>()

    @AfterTest
    fun cleanup() {
        paths.forEach(::deleteContractPath)
        paths.clear()
    }

    /** One second of BT.709 full-range `yuv420p`, or null without ffmpeg. */
    private fun clip(): String? {
        val out = contractOutputPath("mkv").also(paths::add)
        val made = MediaOracle.generate(
            listOf(
                "-f", "lavfi", "-i", "testsrc2=size=320x240:rate=10:duration=1",
                "-vf", "scale=out_color_matrix=bt709:out_range=pc",
                "-c:v", "ffv1", "-pix_fmt", "yuv420p", "-colorspace", "bt709", "-color_range", "pc",
            ),
            out,
        )
        return out.takeIf { made }
    }

    /** What came out of [build]'s graph for each frame: whether it kept the BT.709 full-range tags and the pixels. */
    private fun scaled(build: (StreamInfo, ColorInfo) -> FilterGraph): List<Pair<Boolean, Boolean>>? {
        val input = clip() ?: return null
        val kept = mutableListOf<Pair<Boolean, Boolean>>()
        MediaSource.open(input).use { source ->
            val video = checkNotNull(source.primaryVideo)
            var graph: FilterGraph? = null
            try {
                runBlocking {
                    source.decodedFrames(video).collect { frame ->
                        val before = frame.copyPlanesToByteArray()
                        val built = graph ?: build(video, frame.info.color).also { graph = it }
                        built.feedInput(0, frame) { out ->
                            val color = out.info.color
                            val tags = color.matrix == ColorMatrix.Bt709 && color.fullRange && color.rangeSpecified
                            kept += tags to before.contentEquals(out.copyPlanesToByteArray())
                        }
                    }
                }
                graph?.flushInput(0) { }
            } finally {
                graph?.close()
            }
        }
        assertTrue(kept.isNotEmpty(), "the graph gave no frame")
        return kept
    }

    private fun single(video: StreamInfo, color: ColorInfo?): FilterGraph {
        val shape = checkNotNull(video.video)
        return if (color == null) {
            FilterGraph.buildVideo("scale=320:240", shape.width, shape.height, PixelFormat.Yuv420p, video.timeBase, Rational(10, 1))
        } else {
            FilterGraph.buildVideo(
                "scale=320:240", shape.width, shape.height, PixelFormat.Yuv420p, video.timeBase, Rational(10, 1),
                inputColor = color,
            )
        }
    }

    private fun multi(video: StreamInfo, color: ColorInfo): FilterGraph {
        val shape = checkNotNull(video.video)
        val input = VideoInput(shape.width, shape.height, PixelFormat.Yuv420p, video.timeBase, Rational(10, 1), color = color)
        return FilterGraph.buildVideoMulti("[in0]scale=320:240[out]", listOf(input))
    }

    @Test
    fun aGraphThatKnowsTheColourKeepsTheTagsAndThePixels() {
        val kept = scaled { video, color -> single(video, color) } ?: return println("graph input colour degraded: no ffmpeg")
        assertEquals(List(kept.size) { true to true }, kept, "each frame: (kept the tags, kept the pixels)")
    }

    @Test
    fun aGraphWithoutTheColourBehavesAsBefore() {
        val kept = scaled { video, _ -> single(video, null) } ?: return println("graph input colour degraded: no ffmpeg")
        assertFalse(kept.any { it.second }, "a graph without the colour kept the pixels, so the old behaviour moved: $kept")
    }

    @Test
    fun aMultiInputGraphReadsTheColourOfEachInput() {
        val kept = scaled { video, color -> multi(video, color) } ?: return println("graph input colour degraded: no ffmpeg")
        assertEquals(List(kept.size) { true to true }, kept, "each frame: (kept the tags, kept the pixels)")
    }

    @Test
    fun aMultiInputGraphWithoutTheColourBehavesAsBefore() {
        val kept = scaled { video, _ -> multi(video, ColorInfo()) } ?: return println("graph input colour degraded: no ffmpeg")
        assertFalse(kept.any { it.second }, "a graph without the colour kept the pixels, so the old behaviour moved: $kept")
    }

    @Test
    fun aGuessedColourDeclaresNothing() {
        // The same colour, guessed rather than declared: the graph reads it as unknown, as before.
        val kept = scaled { video, color -> single(video, color.copy(matrixSpecified = false, rangeSpecified = false)) }
            ?: return println("graph input colour degraded: no ffmpeg")
        assertFalse(kept.any { it.second }, "a guessed colour was read as declared: $kept")
    }
}
