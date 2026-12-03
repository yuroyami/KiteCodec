package io.github.yuroyami.kiteffmpeg

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.max
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * `encode` and `finish` on both encoders (#198). One caller feeds the video and the audio encoder
 * of one sink in time order, and the muxer then interleaves them. Two drives one after the other
 * wrote all of the video before the audio, because the muxer holds packets for only 10 s.
 */
@OptIn(KiteFFmpegLowLevelApi::class)
class PerFrameEncodeContractTest {
    private val paths = mutableListOf<String>()

    private fun path(extension: String): String = contractOutputPath(extension).also(paths::add)

    @AfterTest
    fun cleanup() {
        paths.forEach(::deleteContractPath)
        paths.clear()
    }

    private val videoSpec = VideoEncoderSpec(CodecId.Mpeg4, width = 64, height = 64, frameRate = Rational(FPS, 1))
    private val audioSpec = AudioEncoderSpec(codec = CodecId("aac"), sampleRate = RATE, channels = 2)

    private fun videoFrame(index: Int): Frame =
        Frame.ofVideo(ByteArray(64 * 64 * 3 / 2) { (index + it).toByte() }, 64, 64, PixelFormat.Yuv420p, ptsMicros = index * 1_000_000L / FPS)

    private fun audioFrame(startSample: Long, size: Int, rate: Int = RATE, channels: Int = 2): Frame =
        Frame.ofAudio(ByteArray(size * channels * 4), size, rate, channels, SampleFormat.FltP, ptsMicros = startSample * 1_000_000L / rate)

    /** Packet times in file order, as (stream index, microseconds). */
    private fun packetOrder(path: String): List<Pair<Int, Long>> = MediaSource.open(path).use { source ->
        source.openPacketReader(source.streams).use { reader ->
            buildList {
                while (true) {
                    val packet = reader.read() ?: break
                    packet.use { add(it.streamIndex to (it.ptsMicros ?: it.dtsMicros ?: 0L)) }
                }
            }
        }
    }

    @Test
    fun framesFedInTimeOrderInterleaveInTheFile() {
        val path = path("mkv")
        MediaSink.open(path).use { sink ->
            val video = sink.addVideoEncoder(videoSpec)
            val audio = sink.addAudioEncoder(audioSpec)
            val videoFrames = SECONDS * FPS
            var nextVideo = 0
            var nextSample = 0L
            while (nextVideo < videoFrames || nextSample < SECONDS * RATE) {
                val videoMicros = if (nextVideo < videoFrames) nextVideo * 1_000_000L / FPS else Long.MAX_VALUE
                val audioMicros = if (nextSample < SECONDS * RATE) nextSample * 1_000_000L / RATE else Long.MAX_VALUE
                if (videoMicros <= audioMicros) {
                    video.encode(videoFrame(nextVideo++))
                } else {
                    audio.encode(audioFrame(nextSample, audio.frameSize))
                    nextSample += audio.frameSize
                }
            }
            video.finish()
            audio.finish()
        }

        val order = packetOrder(path)
        val streams = order.map { it.first }.distinct()
        assertEquals(2, streams.size, "both streams reach the file")
        val latest = mutableMapOf<Int, Long>()
        var worstLead = 0L
        for ((stream, micros) in order) {
            latest[stream] = max(latest[stream] ?: Long.MIN_VALUE, micros)
            if (latest.size == 2) worstLead = max(worstLead, abs(latest.values.first() - latest.values.last()))
        }
        assertTrue(worstLead <= 1_000_000L, "one stream ran ${worstLead / 1000} ms ahead of the other in file order")
        val firstOfEach = streams.map { stream -> order.indexOfFirst { it.first == stream } }
        assertTrue(firstOfEach.max() < 40, "each stream starts near the head of the file: $firstOfEach")
    }

    @Test
    fun aDriveIsRefusedOnceEncodeFedTheEncoder() {
        MediaSink.open(path("mkv")).use { sink ->
            val video = sink.addVideoEncoder(videoSpec)
            video.encode(videoFrame(0))
            val second = videoFrame(1)
            assertFailsWith<IllegalStateException> { runBlocking { video.drive(flowOf(second)) } }
            second.close()
            video.finish()
        }
    }

    @Test
    fun anEncodeAfterFinishIsRefusedAndClosesItsFrame() {
        MediaSink.open(path("mkv")).use { sink ->
            val video = sink.addVideoEncoder(videoSpec)
            video.encode(videoFrame(0))
            video.finish()
            video.finish()
            val late = videoFrame(1)
            assertFailsWith<IllegalStateException> { video.encode(late) }
            assertFailsWith<IllegalStateException> { late.info }
        }
    }

    @Test
    fun finishEncodesTheSamplesAConverterHeldBack() {
        // PCM takes any chunk size, so a 44.1 kHz frame is resampled to 48 kHz on the way in, and
        // the resampler holds the tail of the input until finish.
        val path = path("wav")
        val inputRate = 44_100
        val chunk = 441
        val chunks = 100
        MediaSink.open(path).use { sink ->
            val audio = sink.addAudioEncoder(AudioEncoderSpec(codec = CodecId("pcm_s16le"), sampleRate = RATE, channels = 2))
            for (index in 0 until chunks) audio.encode(audioFrame(index.toLong() * chunk, chunk, rate = inputRate))
            audio.finish()
        }
        val written = MediaSource.open(path).use { source ->
            val stream = checkNotNull(source.primaryAudio)
            runBlocking { source.decodedFrames(stream).collectSamples() }
        }
        val expected = chunks * chunk * RATE / inputRate
        assertTrue(abs(written - expected) <= 2, "wrote $written samples of $expected")
    }

    private suspend fun kotlinx.coroutines.flow.Flow<Frame>.collectSamples(): Int {
        var total = 0
        collect { frame -> frame.use { total += it.info.sampleCount } }
        return total
    }

    private companion object {
        const val FPS = 25
        const val RATE = 48_000
        const val SECONDS = 30
    }
}
