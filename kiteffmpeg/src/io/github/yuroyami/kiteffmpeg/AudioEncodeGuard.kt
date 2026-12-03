package io.github.yuroyami.kiteffmpeg

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector

/**
 * Refuses an audio frame the encoder cannot read, before FFmpeg reads it.
 *
 * Measured on 2026-08-30, before this guard existed: a frame whose channel count or sample format
 * did not match the encoder **segfaulted the process**. FFmpeg reads
 * `nb_samples * channels * bytes_per_sample` using the ENCODER's idea of both, so a narrower or
 * differently-typed frame is read past its end. A sample-rate mismatch did not crash; it was
 * accepted silently and encoded at the wrong rate, which is the quieter half of the same bug.
 *
 * [audioForEncoder] now converts every frame it can, so this refuses only what is left: a sample
 * rate change into an encoder that takes a fixed chunk size, because a converted frame no longer
 * has that size. Frames that declare nothing (rate 0, no channels, [SampleFormat.None]) are passed
 * through rather than guessed at, the same way the video guard skips a frame with no dimensions.
 *
 * ### The frame it refuses stays the caller's
 *
 * It only throws. [audioForEncoder], its one caller, owns the frame and closes it on every failure
 * path, this refusal among them, so closing it here as well would close it twice.
 */
internal fun requireEncodableAudio(
    frame: Frame,
    sampleFormat: SampleFormat,
    sampleRate: Int,
    channels: Int,
) {
    val info = frame.info
    val problems = buildList {
        if (info.sampleRate > 0 && sampleRate > 0 && info.sampleRate != sampleRate) {
            add("sample rate ${info.sampleRate} where the encoder was opened for $sampleRate")
        }
        if (info.channelCount > 0 && channels > 0 && info.channelCount != channels) {
            add("${info.channelCount} channels where the encoder was opened for $channels")
        }
        if (info.sampleFormat != SampleFormat.None &&
            sampleFormat != SampleFormat.None &&
            info.sampleFormat != sampleFormat
        ) {
            add("sample format ${info.sampleFormat.name} where the encoder was opened for ${sampleFormat.name}")
        }
    }
    if (problems.isEmpty()) return
    throw FFmpegException(
        FFmpegError.InvalidArgument(
            0,
            "This audio frame does not match the encoder: " + problems.joinToString("; ") + ". " +
                "The encoder takes fixed-size chunks, so a resampled frame would not fit it. Route " +
                "the audio through FilterGraph.buildAudio with setOutputFrameSize, or open the " +
                "encoder at the rate you actually have.",
        ),
    )
}


/**
 * [input] with every frame converted to what the encoder takes, through a [Resampler].
 *
 * The sample format, the channel count and the channel layout are always converted, because that
 * leaves the sample count, and so the chunk size, unchanged. A frame that names no layout is taken
 * to have the encoder's. The sample rate is converted only when [frameSize] is 0, meaning the codec
 * takes any chunk size; a rate change into a fixed-size encoder such as AAC is refused by
 * [requireEncodableAudio]. A rate change holds some samples back, and they are emitted before the
 * next frame that takes another path, whether that frame needs another converter or none, and
 * when [input] ends, so the encoder gets every sample in the order it came (#128).
 *
 * ### Who closes a frame
 *
 * `drive` consumes every frame it is handed. A frame of [input] is this function's from the moment
 * it is collected until the collector's `emit` is called with it, and it is closed on every failure
 * before that: a refusal, a converter that cannot be built, a conversion that fails, and a
 * collector that fails while it takes the samples an old converter still held (#127). A frame
 * that is converted is closed as soon as its conversion is made. A frame that reaches the
 * collector is the collector's, and `EncoderCore.encode` closes it.
 *
 * This implements [Flow] directly rather than through the `flow` builder, for the reason
 * [bufferFrames] does: the builder's `emit` checks for cancellation before it passes the value on,
 * so a frame could be refused there and reach no one.
 */
internal fun audioForEncoder(
    input: Flow<Frame>,
    sampleFormat: SampleFormat,
    sampleRate: Int,
    channels: Int,
    frameSize: Int,
    channelLayoutMask: Long?,
): Flow<Frame> = object : Flow<Frame> {
    override suspend fun collect(collector: FlowCollector<Frame>) {
        val converter = AudioEncoderInput(sampleFormat, sampleRate, channels, frameSize, channelLayoutMask)
        try {
            input.collect { frame -> deliverAll(converter.accept(frame)) { collector.emit(it) } }
            deliverAll(converter.drain()) { collector.emit(it) }
        } finally {
            converter.close()
        }
    }
}

/**
 * The conversion of [audioForEncoder] one frame at a time, for a caller that pushes frames rather
 * than handing over a flow: `AudioEncoder.encode` and the flow above both use it (#198).
 *
 * Each call answers the frames to encode, in order. The caller owns them and must close every one
 * it does not hand to the encoder; [deliverAll] does that.
 */
internal class AudioEncoderInput(
    private val sampleFormat: SampleFormat,
    private val sampleRate: Int,
    private val channels: Int,
    private val frameSize: Int,
    private val channelLayoutMask: Long?,
) : AutoCloseable {
    private val target = AudioSpec(sampleRate, channels, sampleFormat, channelLayoutMask)
    private var resampler: Resampler? = null

    /**
     * The frames to encode for [frame]: first what an old converter still held, then [frame] or
     * its conversion. Takes [frame] on every path, a failure included.
     */
    fun accept(frame: Frame): List<Frame> {
        val out = ArrayList<Frame>(2)
        var taken = false
        try {
            val info = frame.info
            val declaresNothing = info.sampleRate <= 0 || info.channelCount <= 0 || info.sampleFormat == SampleFormat.None
            val source = AudioSpec(info.sampleRate, info.channelCount, info.sampleFormat, info.channelLayoutMask)
            val sameLayout = info.channelLayoutMask == null || channelLayoutMask == null ||
                info.channelLayoutMask == channelLayoutMask
            val matches = info.sampleRate == sampleRate && info.channelCount == channels &&
                info.sampleFormat == sampleFormat && sameLayout
            if (declaresNothing || matches) {
                // The samples an earlier converter still holds came before this frame, and a
                // converter kept across a direct stretch would date what it converts next from
                // before the stretch.
                retire(out)
                out += frame
                taken = true
                return out
            }
            if (info.sampleRate != sampleRate && frameSize != 0) {
                requireEncodableAudio(frame, sampleFormat, sampleRate, channels)
            }
            val current = resampler?.takeIf { it.input == source } ?: run {
                retire(out)
                Resampler(source, target).also { resampler = it }
            }
            val converted = current.convert(frame)
            frame.close()
            taken = true
            if (converted != null) out += converted
            return out
        } catch (failure: Throwable) {
            if (!taken) frame.close()
            out.forEach { if (it !== frame) it.close() }
            throw failure
        }
    }

    /** The samples the current converter still holds, after which it is closed. */
    fun drain(): List<Frame> {
        val out = ArrayList<Frame>()
        try {
            retire(out)
        } catch (failure: Throwable) {
            out.forEach { it.close() }
            throw failure
        }
        return out
    }

    private fun retire(out: MutableList<Frame>) {
        val done = resampler ?: return
        while (true) out += done.flush() ?: break
        done.close()
        resampler = null
    }

    override fun close() {
        resampler?.close()
        resampler = null
    }
}

/**
 * Hands each of [frames] to [deliver] in order. When [deliver] throws, the frames not yet handed
 * over are closed; the one it was given is its own.
 */
internal inline fun deliverAll(frames: List<Frame>, deliver: (Frame) -> Unit) {
    var next = 0
    try {
        while (next < frames.size) deliver(frames[next++])
    } finally {
        while (next < frames.size) frames[next++].close()
    }
}
