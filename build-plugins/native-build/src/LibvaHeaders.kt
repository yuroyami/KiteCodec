package io.github.yuroyami.kiteffmpeg.buildtools

import java.io.File

/**
 * The libva headers that FFmpeg's VAAPI code and the loader in `native/vaapi-shim` compile against
 * (#217). No tree links libva: the Linux bake builds the loader into [VaapiShim.ARCHIVE] and hands
 * it to configure as `libva` and `libva-drm` through two pkg-config files.
 */
object LibvaHeaders {
    /** The release tarball of libva; its SHA-256 read on 2026-12-04. */
    val SOURCE = PinnedTarball(
        name = "libva",
        version = "2.24.1",
        url = "https://github.com/intel/libva/releases/download/2.24.1/libva-2.24.1.tar.bz2",
        sha256 = "eec6050b52876f229bd35e9df17cd31a06785e18e6f7990c445b584628483d67",
    )

    /** Where the bake copies libva's MIT licence, in each Linux tree's `lib/kiteffmpeg`. */
    const val LICENSE_FILE: String = "COPYING.libva"

    /**
     * Unpacks the headers of [tarball] into `[into]/include/va`, the layout `make install` gives,
     * and copies libva's licence to `[into]/[LICENSE_FILE]`. Returns the VA-API version that
     * `va_version.h` declares, which is what libva's own pkg-config files call their version.
     */
    fun stage(tarball: File, into: File): String {
        val source = into.resolve("source")
        VendoredTarball.extract(tarball, source)
        val headers = into.resolve("include/va").apply { mkdirs() }
        source.resolve("va").listFiles { file -> file.isFile && file.name.endsWith(".h") }.orEmpty()
            .forEach { it.copyTo(headers.resolve(it.name), overwrite = true) }
        source.resolve("va/drm/va_drm.h").copyTo(headers.resolve("va_drm.h"), overwrite = true)
        source.resolve("COPYING").copyTo(into.resolve(LICENSE_FILE), overwrite = true)
        val version = vaApiVersion(headers.resolve("va_version.h").readText())
        source.deleteRecursively()
        return version
    }

    /** `major.minor.micro` from the three `VA_*_VERSION` defines of `va_version.h`. */
    internal fun vaApiVersion(text: String): String = listOf("MAJOR", "MINOR", "MICRO").joinToString(".") { part ->
        Regex("""#define\s+VA_${part}_VERSION\s+(\d+)""").find(text)?.groupValues?.get(1)
            ?: throw BuildFailure("va_version.h defines no VA_${part}_VERSION")
    }
}
