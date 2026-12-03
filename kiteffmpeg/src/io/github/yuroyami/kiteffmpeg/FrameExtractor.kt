package io.github.yuroyami.kiteffmpeg

import kotlin.coroutines.cancellation.CancellationException

/**
 * Extracts frames of one stream at many times, with one demuxer cursor and one decoder (#261).
 *
 * [MediaSource.extractFrame] opens a decoder, decodes from the keyframe before its target, and
 * frees the decoder again, for every frame. A strip of a hundred thumbnails of a 4K HEVC file
 * therefore opened a hundred frame-threaded decoders. An extractor opens its decoder once, and
 * each [extract] answers the same frame that [MediaSource.extractFrame] answers for the same time.
 *
 * Open one with [openFrameExtractor]. It holds the source's one packet reader until [close], so
 * no other reader or decode flow can run on that source meanwhile.
 *
 * ```kotlin
 * MediaSource.open("film.mkv").use { source ->
 *     source.openFrameExtractor().use { extractor ->
 *         val thumbnails = (0 until 100).map { extractor.extract(it * 6_000_000L) }
 *     }
 * }
 * ```
 */
public class FrameExtractor internal constructor(
    /** The stream this extractor decodes. */
    public val stream: StreamInfo,
) : AutoCloseable {

    /**
     * The first frame of [stream] whose time reaches [atMicros], as [MediaSource.extractFrame]
     * answers it.
     *
     * A target a little ahead of the last frame this extractor answered is reached by decoding on,
     * without a seek. Any other target seeks to the keyframe before it. On the way to a target, the
     * decoder skips the video frames that no other frame predicts from and that show before the
     * target, so it decodes fewer frames than [MediaSource.extractFrame] does.
     *
     * @param atMicros where to read, relative to the start of the content
     * @return an owned frame: hold it as long as you like, then close it
     * @throws FFmpegException when the seek or the decode fails, or when no frame reaches
     *   [atMicros]. A stream that cannot seek by time goes back to its first byte, as
     *   [MediaSource.extractFrame] does.
     */
    @Throws(FFmpegException::class, CancellationException::class)
    public suspend fun extract(atMicros: Long): Frame =
        throw FFmpegException(FFmpegError.Unsupported(FFmpegError.AVERROR_PATCHWELCOME, "frame extractors are not wired yet"))

    /** Frees the decoder and the packet reader. A second call does nothing. */
    override fun close(): Unit = Unit
}

/**
 * Opens a [FrameExtractor] for [stream], by default the primary video stream.
 *
 * @throws FFmpegException when the source has no such stream or its decoder cannot open
 * @throws IllegalStateException when a packet reader or a decode flow is open on this source
 */
@Throws(FFmpegException::class)
public fun MediaSource.openFrameExtractor(stream: StreamInfo? = null): FrameExtractor =
    throw FFmpegException(FFmpegError.Unsupported(FFmpegError.AVERROR_PATCHWELCOME, "frame extractors are not wired yet"))
