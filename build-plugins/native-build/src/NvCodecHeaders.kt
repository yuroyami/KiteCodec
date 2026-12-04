package io.github.yuroyami.kiteffmpeg.buildtools

import java.io.File

/**
 * FFmpeg's copy of the NVIDIA Video Codec SDK headers (`nv-codec-headers`), for NVDEC on Linux and
 * NVENC on Linux and Windows (#217, #218). They are headers only: FFmpeg loads `libcuda`,
 * `libnvcuvid` and the NVENC library at run time, so no tree links an NVIDIA library. The bake
 * unpacks [SOURCE] into its scratch and hands it to configure through `ffnvcodec.pc`.
 */
object NvCodecHeaders {
    /** The release tarball of FFmpeg's nv-codec-headers repository; its SHA-256 read on 2026-12-04. */
    val SOURCE = PinnedTarball(
        name = "nv-codec-headers",
        version = "13.1.15.0",
        url = "https://github.com/FFmpeg/nv-codec-headers/releases/download/n13.1.15.0/nv-codec-headers-13.1.15.0.tar.gz",
        sha256 = "52532ceade3d5c1af62624986f13cf01b63c910576b08c0c278756c5e4b41ad0",
    )

    /** Where the bake copies the MIT notices of the headers, in each tree's `lib/kiteffmpeg`. */
    const val LICENSE_FILE: String = "COPYING.nv-codec-headers"

    /** Names the [notice] rule in the bake stamps, so a change to the rule bakes again. */
    const val NOTICE_RULE: String = "nv-codec-headers notice: every distinct header notice"

    /** The targets whose bake reads the headers: NVDEC and NVENC on Linux, NVENC on Windows. */
    fun usedBy(target: TargetTriple): Boolean =
        target == TargetTriple.LinuxX64 || target == TargetTriple.LinuxArm64 || target == TargetTriple.MingwX64

    /**
     * Unpacks [tarball] into [into] as an install: `include/ffnvcodec/` and `lib/pkgconfig/ffnvcodec.pc`
     * with a prefix relative to the file, plus [LICENSE_FILE].
     */
    fun stage(tarball: File, into: File) {
        val source = into.resolve("source")
        VendoredTarball.extract(tarball, source)
        source.resolve("include/ffnvcodec").copyRecursively(into.resolve("include/ffnvcodec"), overwrite = true)
        val pc = into.resolve("lib/pkgconfig/ffnvcodec.pc").apply { parentFile.mkdirs() }
        pc.writeText(source.resolve("ffnvcodec.pc.in").readText().replace("@@PREFIX@@", "\${pcfiledir}/../.."))
        val headers = source.resolve("include/ffnvcodec").listFiles { file -> file.name.endsWith(".h") }.orEmpty().sortedBy { it.name }
        into.resolve(LICENSE_FILE).writeText(notice(headers.map { it.readText() }))
        source.deleteRecursively()
    }

    /** The MIT notices that open the [headers] of the release, each different one once, as plain text. */
    internal fun notice(headers: List<String>): String {
        val notices = headers.map { header ->
            val comment = header.substringAfter("/*").substringBefore("*/")
            comment.lines().joinToString("\n") { it.trim().removePrefix("*").removePrefix(" ").trimEnd() }.trim()
        }.distinct()
        return "nv-codec-headers ${SOURCE.version} (${SOURCE.url})\n\n" + notices.joinToString("\n\n---\n\n") + "\n"
    }
}
