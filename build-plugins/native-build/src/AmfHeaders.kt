package io.github.yuroyami.kiteffmpeg.buildtools

import java.io.File

/**
 * AMD's AMF headers, for the AMF encoders of the Windows tree (#218). They are headers only:
 * FFmpeg opens `amfrt64.dll` at run time, so the tree links no AMD library. The bake unpacks
 * [SOURCE] into its scratch and puts its `include` folder on the compiler's include path, where
 * configure looks for `AMF/core/Version.h`.
 */
object AmfHeaders {
    /** The headers-only release tarball of AMD's AMF repository; its SHA-256 read on 2026-12-04. */
    val SOURCE = PinnedTarball(
        name = "amf-headers",
        version = "1.5.3",
        url = "https://github.com/GPUOpen-LibrariesAndSDKs/AMF/releases/download/v1.5.3/AMF-headers-v1.5.3.tar.gz",
        sha256 = "0f521ad98041f8001147cded4a660127f18b1c27a801a5cd691bda1fa48381be",
    )

    /** Where the bake copies the MIT notices of the headers, in the Windows tree's `lib/kiteffmpeg`. */
    const val LICENSE_FILE: String = "COPYING.amf-headers"

    /** Names the [notice] rule in the bake stamps, so a change to the rule bakes again. */
    const val NOTICE_RULE: String = "amf-headers notice: every distinct header notice without blank lines"

    /** The targets whose bake reads the headers: only Windows, because AMF on Linux needs AMD's own runtime. */
    fun usedBy(target: TargetTriple): Boolean = target == TargetTriple.MingwX64

    /** Unpacks [tarball] into `[into]/include/AMF` and writes [LICENSE_FILE] beside it. */
    fun stage(tarball: File, into: File) {
        val source = into.resolve("source")
        VendoredTarball.extract(tarball, source)
        source.resolve("AMF").copyRecursively(into.resolve("include/AMF"), overwrite = true)
        val headers = into.resolve("include/AMF").walkTopDown().filter { it.isFile && it.name.endsWith(".h") }.sortedBy { it.path }
        into.resolve(LICENSE_FILE).writeText(notice(headers.map { it.readText() }.toList()))
        source.deleteRecursively()
    }

    /**
     * The `//` notices that open the [headers], each different one once, as plain text. The notices
     * differ only in their copyright years and their blank lines, so the blank lines are dropped first.
     */
    internal fun notice(headers: List<String>): String {
        val notices = headers.map { header ->
            header.lineSequence().takeWhile { it.startsWith("//") }
                .map { it.removePrefix("//").trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
        }.filter { it.isNotEmpty() }.distinct()
        return "AMF headers ${SOURCE.version} (${SOURCE.url})\n\n" + notices.joinToString("\n\n---\n\n") + "\n"
    }
}
