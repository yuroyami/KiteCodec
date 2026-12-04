package io.github.yuroyami.kiteffmpeg

import ffmpeg.ffkmp_frame_alloc
import ffmpeg.ffkmp_frame_free
import ffmpeg.ffkmp_frame_hw_upload
import ffmpeg.ffkmp_frame_hw_videotoolbox
import ffmpeg.ffkmp_graph_build_video_hw
import ffmpeg.kc_filter_ctx
import ffmpeg.kc_filter_graph
import kotlinx.cinterop.Arena
import kotlinx.cinterop.allocPointerTo
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value

/**
 * The VideoToolbox frames of a device transcode on Kotlin/Native (#273). [pool] is one hardware
 * frame that keeps a frame pool of the stream's size alive. An upload of another size makes a new
 * pool first.
 */
@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
internal class NativeDeviceFrames private constructor(
    override val softwareFormat: PixelFormat,
    private var pool: Frame,
) : DeviceFrames {

    override fun upload(frame: Frame): Frame {
        val info = frame.info
        val target = poolFor(info.width, info.height)
        return target.withNative { like ->
            frame.withNative { source ->
                val uploaded = ffkmp_frame_alloc()
                    ?: throw FFmpegException(FFmpegError.Internal("av_frame_alloc returned NULL"))
                val rc = ffkmp_frame_hw_upload(like, source, uploaded)
                if (rc < 0) {
                    ffkmp_frame_free(uploaded)
                    throw FFmpegException(avError(rc))
                }
                Frame(uploaded, ownsPointer = true, streamIndex = frame.streamIndex, streamType = frame.streamType, streamTimeBase = frame.streamTimeBase)
            }
        }
    }

    override fun graph(description: String, like: Frame, timeBase: Rational, frameRate: Rational): FilterGraph {
        requireCompatibleFFmpeg()
        val arena = Arena()
        try {
            val graphVar = arena.allocPointerTo<kc_filter_graph>()
            val srcVar = arena.allocPointerTo<kc_filter_ctx>()
            val sinkVar = arena.allocPointerTo<kc_filter_ctx>()
            val rc = like.withNative { frame ->
                ffkmp_graph_build_video_hw(
                    graphVar.ptr, srcVar.ptr, sinkVar.ptr, description, frame,
                    timeBase.num, timeBase.den, frameRate.num, frameRate.den,
                )
            }
            if (rc < 0) throw FFmpegException(avError(rc))
            return FilterGraph(NativeFilterBackend(graphVar.value!!, listOf(srcVar.value!!), sinkVar.value!!, MediaType.Video))
        } finally {
            arena.clear()
        }
    }

    private fun poolFor(width: Int, height: Int): Frame {
        val info = pool.info
        if (info.width != width || info.height != height) {
            val next = newPool(softwareFormat, width, height)
            pool.close()
            pool = next
        }
        return pool
    }

    override fun close(): Unit = pool.close()

    companion object {
        /**
         * The frames of a device transcode, or null when this system opens no VideoToolbox frame
         * pool. Only Apple platforms try.
         */
        @OptIn(kotlin.experimental.ExperimentalNativeApi::class)
        fun openOrNull(softwareFormat: PixelFormat, width: Int, height: Int): NativeDeviceFrames? {
            when (kotlin.native.Platform.osFamily) {
                kotlin.native.OsFamily.MACOSX, kotlin.native.OsFamily.IOS, kotlin.native.OsFamily.TVOS -> Unit
                else -> return null
            }
            val pool = try {
                newPool(softwareFormat, width, height)
            } catch (_: FFmpegException) {
                return null
            }
            return NativeDeviceFrames(softwareFormat, pool)
        }

        private fun newPool(softwareFormat: PixelFormat, width: Int, height: Int): Frame {
            val frame = ffkmp_frame_alloc()
                ?: throw FFmpegException(FFmpegError.Internal("av_frame_alloc returned NULL"))
            val rc = ffkmp_frame_hw_videotoolbox(frame, pixelFormatToAv(softwareFormat), width, height)
            if (rc < 0) {
                ffkmp_frame_free(frame)
                throw FFmpegException(avError(rc))
            }
            return Frame(frame, ownsPointer = true, streamIndex = -1, streamType = MediaType.Video, streamTimeBase = Rational(1, 1))
        }
    }
}
