package io.github.yuroyami.kiteffmpeg

/**
 * The static HDR metadata a stream carries beside its colour tags. A tone mapper uses it to learn
 * how bright the content and the display it was graded on actually were, instead of assuming.
 */
public class HdrMetadata(
    /** The display the content was graded on, or null when the stream did not say. */
    public val masteringDisplay: MasteringDisplay? = null,
    /** The brightest pixel and brightest frame of the content, or null when the stream did not say. */
    public val contentLight: ContentLightLevel? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HdrMetadata) return false
        return masteringDisplay == other.masteringDisplay &&
            contentLight == other.contentLight
    }

    override fun hashCode(): Int {
        var result = masteringDisplay.hashCode()
        result = 31 * result + contentLight.hashCode()
        return result
    }

    override fun toString(): String =
        "HdrMetadata(masteringDisplay=$masteringDisplay, contentLight=$contentLight)"

    /** Returns a copy of this value with the given properties replaced. */
    public fun copy(
        masteringDisplay: MasteringDisplay? = this.masteringDisplay,
        contentLight: ContentLightLevel? = this.contentLight,
    ): HdrMetadata = HdrMetadata(masteringDisplay, contentLight)
}

/**
 * The mastering display an HDR stream was graded on, as SMPTE ST 2086 describes it. Either half may
 * be missing, because a stream may declare one without the other.
 */
public data class MasteringDisplay(
    /** The display's primaries and white point, or null when the stream did not say. */
    val primaries: DisplayPrimaries?,
    /** The display's luminance range, or null when the stream did not say. */
    val luminance: LuminanceRange?,
)

/** Red, green and blue primaries and a white point, as CIE 1931 xy chromaticity coordinates. */
public data class DisplayPrimaries(
    val redX: Rational,
    val redY: Rational,
    val greenX: Rational,
    val greenY: Rational,
    val blueX: Rational,
    val blueY: Rational,
    val whiteX: Rational,
    val whiteY: Rational,
)

/** A luminance range in candelas per square metre. */
public data class LuminanceRange(val min: Rational, val max: Rational)

/**
 * Content light level, as CTA-861.3 describes it: [maxCll] is the brightest single pixel and
 * [maxFall] the brightest frame average, both in candelas per square metre.
 */
public data class ContentLightLevel(val maxCll: Int, val maxFall: Int)
