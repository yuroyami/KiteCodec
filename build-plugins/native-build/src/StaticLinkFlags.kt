package io.github.yuroyami.kiteffmpeg.buildtools

/**
 * What a final native link needs when KiteFFmpeg is built against a VENDORED STATIC FFmpeg
 * (`native-libs/<license>/<target>/`).
 *
 * `ffmpeg.def` names only the six libav* libraries. That is enough for a shared/system FFmpeg,
 * whose dylibs resolve their own dependencies at load time, but a static `libavcodec.a` resolves
 * nothing: every symbol it draws from outside itself must be named at the consumer's link.
 *
 * Since the portable profiles (owner decision 2026-08-22) every target's needs are platform
 * services plus the cross-built third-party archives, all mandatory: dav1d, and libopus and LAME
 * since #220, and libvpx in the five desktop trees since #219. libvpx needs only the C library,
 * maths and threads, which each desktop link already names:
 *  - Apple (macOS, iOS and tvOS): SDK zlib plus the media frameworks the VideoToolbox/AudioToolbox
 *    codecs reference.
 *  - Linux: zlib, maths, dynamic loader, pthreads (all from the konan sysroot / OS).
 *  - Windows (mingw): zlib, iconv (both from the msys2 sysroot) plus the sockets/media/COM APIs
 *    FFmpeg's network and mpegts code reaches for.
 *  - Android: nothing (MediaCodec is a platform service; zlib is a platform library named by
 *    the def file's linker opts).
 *
 * Consumers never see this class: since FFmpeg was embedded the published klibs EMBED the archives and the
 * def file carries the platform flags, so the per-target lists here and in `ffmpeg.def` are two
 * renderings of one truth. KEEP THEM IN AGREEMENT.
 */
object StaticLinkFlags {

    private val APPLE_TARGETS = setOf(
        TargetTriple.MacosArm64, TargetTriple.MacosX64,
        TargetTriple.IosArm64, TargetTriple.IosSimulatorArm64, TargetTriple.IosX64,
        TargetTriple.TvosArm64, TargetTriple.TvosSimulatorArm64,
    )

    /**
     * Archive FILENAMES to bundle into the vendored tree's `lib/`, so it is self-contained.
     * OS/SDK-provided libraries (zlib, iconv) are deliberately excluded: they must come from the
     * platform, not from a copy. These are dav1d (MANDATORY since 2026-08-22), libopus and LAME
     * (since #220), and on the desktop libvpx (since #219).
     */
    fun thirdPartyArchives(target: TargetTriple, license: FFmpegLicense): List<String> = bundledArchives(target)

    /** The archives that every tree bundles, in link order: libavcodec draws from each, and none from another. */
    val BUNDLED_ARCHIVES: List<String> = listOf("libdav1d.a", "libopus.a", "libmp3lame.a")

    /** The video encoder archives that only the five desktop trees bundle (#219), after [BUNDLED_ARCHIVES]. */
    val DESKTOP_ARCHIVES: List<String> = BuildFFmpegTask.DESKTOP_VIDEO_DEPS.map { BuildFFmpegTask.BUNDLED_ARCHIVES.getValue(it) }

    /** The desktop video encoder archives that [libDir] holds, or none for a target that is not a desktop one. */
    fun desktopArchivesIn(target: TargetTriple, libDir: java.io.File): List<String> =
        (desktopArchives(target)).filter { libDir.resolve(it).isFile }

    /** The libva loader of the two Linux trees (#217), last: libavutil and libavcodec draw from it. */
    val LINUX_ARCHIVES: List<String> = listOf(VaapiShim.ARCHIVE)

    private fun desktopArchives(target: TargetTriple): List<String> =
        (if (target.isDesktop) DESKTOP_ARCHIVES else emptyList()) + if (VaapiShim.usedBy(target)) LINUX_ARCHIVES else emptyList()

    /** The archives that the tree of [target] bundles, in link order. */
    fun bundledArchives(target: TargetTriple): List<String> = BUNDLED_ARCHIVES + desktopArchives(target)

    /** The `-l` flag of each bundled archive that [libDir] holds, in link order. */
    fun bundledLinkFlags(libDir: java.io.File): List<String> =
        (BUNDLED_ARCHIVES + DESKTOP_ARCHIVES + LINUX_ARCHIVES).filter { libDir.resolve(it).isFile }.map(::linkFlag)

    private fun linkFlag(archive: String): String = "-l" + archive.removePrefix("lib").removeSuffix(".a")

    /**
     * Extra `-L` search paths for a LOCAL vendored build. Since the portable profiles no target
     * resolves anything from a host package manager, so this is always empty. The signature stays
     * because a future profile that reintroduces a host dependency changes this ONE function.
     */
    fun hostFallbackSearchFlags(
        target: TargetTriple,
        hostPrefix: String,
        isStaticVendored: Boolean,
    ): List<String> = emptyList()

    /** The `-l` flags the final link needs: the bundled archives first (always carried), then platform basics. */
    fun forTarget(
        target: TargetTriple,
        license: FFmpegLicense,
        isStaticVendored: Boolean,
    ): List<String> {
        if (!isStaticVendored) return emptyList()
        // The bundled archives first: libavcodec draws from them, and GNU ld resolves static
        // archives left to right.
        return bundledArchives(target).map(::linkFlag) + when {
            target in APPLE_TARGETS -> listOf(
                "-lz",
                // Every Apple profile enables VideoToolbox (decode everywhere, encode outside the
                // simulators) and AudioToolbox, so the static archives carry undefined references
                // into the media frameworks. A shared build resolved these through its own dylib
                // dependencies; a static one must name them.
                "-framework", "CoreFoundation",
                "-framework", "CoreMedia",
                "-framework", "CoreVideo",
                "-framework", "VideoToolbox",
                "-framework", "AudioToolbox",
            )
            // iconv backs FFmpeg's subtitle charset conversion and msys2's sysroot has it, so the
            // mingw recipe enables it by name and the link must name it, along with the Windows
            // sockets, media and time APIs FFmpeg's network and mpegts code reaches for.
            target == TargetTriple.MingwX64 -> listOf(
                "-lz", "-liconv",
                "-lws2_32", "-lbcrypt", "-lsecur32", "-lmfplat", "-lole32", "-lstrmiids", "-lmfuuid", "-luuid",
            )
            target == TargetTriple.LinuxX64 || target == TargetTriple.LinuxArm64 -> listOf(
                "-lz", "-lm", "-ldl", "-lpthread",
            )
            // Android: the def file already names zlib; MediaCodec is a platform service.
            else -> emptyList()
        }
    }
}
