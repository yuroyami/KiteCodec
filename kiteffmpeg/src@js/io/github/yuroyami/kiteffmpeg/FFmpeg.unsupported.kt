package io.github.yuroyami.kiteffmpeg

public actual object FFmpeg {
    public actual val buildConfiguration: String = "unavailable (placeholder backend)"

    public actual val versions: Versions = versionsFrom(placeholderUnavailableIdentity)

    public actual val identity: FFmpegIdentity = placeholderUnavailableIdentity

    public actual fun hasEncoder(name: String): Boolean = false

    public actual fun hasDecoder(name: String): Boolean = false

    public actual fun hasFilter(name: String): Boolean = false

    public actual fun components(kind: FFmpegComponent): List<String> = emptyList()

    public actual fun codecOf(encoder: EncoderId): CodecId? = null

    public actual fun codecOf(decoder: DecoderId): CodecId? = null

    public actual fun encodersFor(codec: CodecId): List<EncoderId> = emptyList()

    public actual fun decodersFor(codec: CodecId): List<DecoderId> = emptyList()

    // No FFmpeg, so there is never a line to deliver.
    public actual fun setLogSink(level: FFmpegLogLevel, sink: FFmpegLogSink?) {
    }

    // No FFmpeg, so the listener never hears a line and closing it has nothing to remove.
    public actual fun addLogListener(level: FFmpegLogLevel, listener: FFmpegLogSink): AutoCloseable = AutoCloseable {}

    public actual fun nativeObjectCounts(): NativeObjectCounts =
        throw FFmpegException(FFmpegError.Unsupported(FFmpegError.AVERROR_PATCHWELCOME, "native object counts are not wired yet"))

    public actual var recordAllocationSites: Boolean
        get() = false
        set(_) = throw FFmpegException(FFmpegError.Unsupported(FFmpegError.AVERROR_PATCHWELCOME, "allocation sites are not wired yet"))

    public actual suspend fun createAsyncRuntime(): AsyncMediaRuntime =
        placeholderBackendUnavailable("Creating an asynchronous runtime")
}
