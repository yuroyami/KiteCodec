package io.github.yuroyami.kiteffmpeg

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The `scale` filter converts PQ and HLG video to BT.709 SDR by itself (#222), so no build needs
 * the `tonemap` filter for it. The swscale of FFmpeg 9.1 maps colour through a 3D table when the
 * transfer or the primaries change. Its default intent is relative colorimetric, and its SDR
 * reference white is 203 nits (BT.2408). So a grey of L nits must come out as BT.1886 at
 * `(L / 203)^(1 / 2.4)`, clipped at white. The test computes that value for each grey and
 * compares the output with it, within [TOLERANCE] 8-bit codes.
 */
class HdrToSdrScaleContractTest {

    /** A 10-bit limited-range grey: luma [code], both chroma planes at the middle. */
    private fun grey(code: Int): Frame {
        val luma = SIZE * SIZE
        val chroma = SIZE / 2 * (SIZE / 2)
        val bytes = ByteArray((luma + 2 * chroma) * 2)
        fun put(index: Int, value: Int) {
            bytes[index * 2] = value.toByte()
            bytes[index * 2 + 1] = (value shr 8).toByte()
        }
        for (i in 0 until luma) put(i, code)
        for (i in luma until luma + 2 * chroma) put(i, 512)
        return Frame.ofVideo(bytes, SIZE, SIZE, PixelFormat.Yuv420p10le, ptsMicros = 0L)
    }

    /**
     * The 8-bit luma in the middle of what `scale` makes of a grey at [code] with the [transfer] of
     * FFmpeg, under the swscale [intent], or under its default when [intent] is null.
     */
    private fun scaled(code: Int, transfer: String, intent: String? = null): Int = runBlocking {
        val description = "scale=in_color_matrix=bt2020:out_color_matrix=bt709:in_range=tv:out_range=tv:" +
            "in_primaries=bt2020:out_primaries=bt709:in_transfer=$transfer:out_transfer=bt709" +
            (intent?.let { ":intent=$it" } ?: "") + ",format=yuv420p"
        FilterGraph.buildVideo(
            description = description,
            width = SIZE,
            height = SIZE,
            pixelFormat = PixelFormat.Yuv420p10le,
            timeBase = Rational(1, 1_000_000),
            frameRate = Rational(25, 1),
        ).use { graph ->
            val frames = graph.process(flowOf(grey(code))).toList()
            assertEquals(1, frames.size, "$description gave ${frames.size} frames")
            frames.single().use { frame ->
                assertEquals(PixelFormat.Yuv420p, frame.info.pixelFormat)
                frame.copyPlanesToByteArray()[SIZE / 2 * SIZE + SIZE / 2].toInt() and 0xFF
            }
        }
    }

    /** The limited-range 10-bit code of the signal [signal], which runs from 0 to 1. */
    private fun code(signal: Double): Int = (64 + 876 * signal).roundToInt()

    /** The signal that [code] carries, from 0 to 1. */
    private fun signal(code: Int): Double = (code - 64) / 876.0

    /** The 8-bit BT.709 luma of a grey of [nits] on the SDR display that swscale assumes. */
    private fun sdrCode(nits: Double): Int {
        val relative = min(1.0, max(0.0, nits / SDR_WHITE_NITS))
        return (16 + 219 * relative.pow(1 / 2.4)).roundToInt()
    }

    private fun assertWithinTolerance(label: String, expected: Int, actual: Int) {
        assertTrue(abs(expected - actual) <= TOLERANCE, "$label: expected luma $expected, scale gave $actual")
    }

    @Test
    fun scaleMapsPqGreysToBt709() {
        val nitsLevels = listOf(0.0, 1.0, 10.0, 50.0, 100.0, 203.0, 1000.0, 4000.0)
        val report = nitsLevels.map { nits ->
            val code = code(pqSignal(nits))
            val expected = sdrCode(pqNits(signal(code)))
            val actual = scaled(code, "smpte2084")
            Triple(nits, expected, actual)
        }
        println("PQ to SDR (nits, expected, actual): $report")
        report.forEach { (nits, expected, actual) -> assertWithinTolerance("PQ $nits nits", expected, actual) }
    }

    @Test
    fun scaleMapsHlgGreysToBt709() {
        val signals = listOf(0.0, 0.25, 0.5, 0.6, 0.75, 0.9, 1.0)
        val report = signals.map { value ->
            val code = code(value)
            val expected = sdrCode(hlgNits(signal(code)))
            val actual = scaled(code, "arib-std-b67")
            Triple(value, expected, actual)
        }
        println("HLG to SDR (signal, expected, actual): $report")
        report.forEach { (value, expected, actual) -> assertWithinTolerance("HLG signal $value", expected, actual) }
    }

    /**
     * The default intent clips every grey above 203 nits to white. The perceptual intent of swscale
     * is the tone mapping that the `tonemap` filter would add: it keeps highlights apart below white
     * and darkens the greys under them, in order.
     */
    @Test
    fun thePerceptualIntentKeepsPqHighlightsApart() {
        val nitsLevels = listOf(10.0, 100.0, 203.0, 1000.0, 4000.0, 10_000.0)
        val lumas = nitsLevels.map { scaled(code(pqSignal(it)), "smpte2084", intent = "perceptual") }
        println("PQ to SDR, perceptual (nits to luma): ${nitsLevels.zip(lumas)}")
        assertEquals(lumas.sorted(), lumas, "the perceptual intent keeps the order of the greys: $lumas")
        assertTrue(lumas.zipWithNext().all { (lower, higher) -> higher - lower >= 2 }, "two greys merged: $lumas")
        assertTrue(lumas.last() <= 235, "the brightest grey went past white: $lumas")
    }

    private companion object {
        const val SIZE = 64

        /** Most 8-bit codes that the output may differ from the computed value by. */
        const val TOLERANCE = 2

        /** The SDR reference white of swscale, in nits, as BT.2408 sets it. */
        const val SDR_WHITE_NITS = 203.0

        /** The HLG reference display peak, in nits, that swscale assumes without mastering data. */
        const val HLG_PEAK_NITS = 1000.0

        // SMPTE ST 2084 constants.
        const val M1 = 2610.0 / 16384
        const val M2 = 2523.0 / 4096 * 128
        const val C1 = 3424.0 / 4096
        const val C2 = 2413.0 / 4096 * 32
        const val C3 = 2392.0 / 4096 * 32

        // ARIB STD-B67 constants.
        const val HLG_A = 0.17883277
        const val HLG_B = 1 - 4 * HLG_A
        const val HLG_C = 0.55991073

        /** The PQ signal of [nits]. */
        fun pqSignal(nits: Double): Double {
            val y = (nits / 10_000).pow(M1)
            return ((C1 + C2 * y) / (1 + C3 * y)).pow(M2)
        }

        /** The nits of the PQ [signal]. */
        fun pqNits(signal: Double): Double {
            val e = max(signal, 0.0).pow(1 / M2)
            return 10_000 * (max(e - C1, 0.0) / (C2 - C3 * e)).pow(1 / M1)
        }

        /** The nits of the HLG [signal] for a grey, on a 1000-nit display with a system gamma of 1.2. */
        fun hlgNits(signal: Double): Double {
            val scene = if (signal <= 0.5) signal * signal / 3 else (exp((signal - HLG_C) / HLG_A) + HLG_B) / 12
            return if (scene <= 0) 0.0 else HLG_PEAK_NITS * exp(1.2 * ln(scene))
        }
    }
}
