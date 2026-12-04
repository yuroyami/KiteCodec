package io.github.yuroyami.kiteffmpeg

/**
 * The VideoToolbox frames of a device transcode on the JVM (#273). [pool] is one hardware frame
 * that keeps a frame pool of the stream's size alive. An upload of another size makes a new pool
 * first.
 */
internal class JvmDeviceFrames private constructor(
    override val softwareFormat: PixelFormat,
    private var pool: Frame,
) : DeviceFrames {

    override fun upload(frame: Frame): Frame {
        val info = frame.info
        val target = poolFor(info.width, info.height)
        return target.locked { like ->
            frame.locked { source ->
                val uploaded = Internals.frameAlloc()
                val rc = Internals.frameHwUpload(like, source, uploaded)
                if (rc < 0) {
                    Internals.frameFree(uploaded)
                    throw FFmpegException(avError(rc))
                }
                Frame(uploaded, ownsToken = true, streamIndex = frame.streamIndex, streamType = frame.streamType, streamTimeBase = frame.streamTimeBase)
            }
        }
    }

    override fun graph(description: String, like: Frame, timeBase: Rational, frameRate: Rational): FilterGraph {
        Internals.requireCompatible()
        val tokens = like.locked { token -> Internals.graphBuildVideoHw(description, token, timeBase, frameRate) }
        return FilterGraph(fromTokens(tokens, 1, MediaType.Video))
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
         * pool. Only macOS tries; Android has no VideoToolbox.
         */
        fun openOrNull(softwareFormat: PixelFormat, width: Int, height: Int): JvmDeviceFrames? {
            if (JniLibrary.isAndroid) return null
            val os = System.getProperty("os.name").orEmpty().lowercase()
            if ("mac" !in os && "darwin" !in os) return null
            val pool = try {
                newPool(softwareFormat, width, height)
            } catch (_: FFmpegException) {
                return null
            }
            return JvmDeviceFrames(softwareFormat, pool)
        }

        private fun newPool(softwareFormat: PixelFormat, width: Int, height: Int): Frame {
            val token = Internals.frameAlloc()
            val rc = Internals.frameHwVideoToolbox(token, pixelFormatToAv(softwareFormat), width, height)
            if (rc < 0) {
                Internals.frameFree(token)
                throw FFmpegException(avError(rc))
            }
            return Frame(token, ownsToken = true, streamIndex = -1, streamType = MediaType.Video, streamTimeBase = Rational(1, 1))
        }
    }
}
