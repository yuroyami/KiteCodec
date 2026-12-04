package io.github.yuroyami.kiteffmpeg.buildtools

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The patches under native/patches/ffmpeg against the vendored FFmpeg source: every patch applies
 * in order with the bake's own command, and the hdr-static-info buffer of 0018 has the layout that
 * AOSP reads (#274). Without vendor/ffmpeg or a C compiler, the tests say so and pass.
 */
class FFmpegPatchesTest {
    private val repoRoot: File = File(System.getProperty("kiteffmpeg.repo.root") ?: "..").canonicalFile
    private val vendor: File get() = repoRoot.resolve("vendor/ffmpeg")
    private val patches: List<File>
        get() = BuildFFmpegTask.orderedPatches(repoRoot.resolve("native/patches/ffmpeg").listFiles().orEmpty().toSet())

    private fun run(dir: File, command: List<String>): Pair<Int, String> {
        val process = ProcessBuilder(command).directory(dir).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        return process.waitFor() to output
    }

    /** A scratch copy of the files that the patches touch, with every patch applied in order. */
    private fun patchedCopy(): File? {
        if (!vendor.resolve("libavcodec").isDirectory) {
            println("FFmpeg patches check degraded: no vendor/ffmpeg")
            return null
        }
        val copy = Files.createTempDirectory("kiteffmpeg-patches").toFile()
        val touched = patches.flatMap { patch ->
            patch.readLines().filter { it.startsWith("+++ b/") }.map { it.removePrefix("+++ b/").substringBefore('\t').trim() }
        }.toSet()
        touched.map(vendor::resolve).filter(File::isFile).forEach { source ->
            source.copyTo(copy.resolve(source.relativeTo(vendor).path))
        }
        patches.forEach { patch ->
            val (exit, output) = run(copy, BuildFFmpegTask.patchCommand(patch))
            assertEquals(0, exit, "${patch.name} does not apply to vendor/ffmpeg:\n$output")
        }
        return copy
    }

    @Test
    fun everyPatchAppliesInOrderToTheVendoredSource() {
        val copy = patchedCopy() ?: return
        try {
            assertTrue(patches.any { it.name.startsWith("0019-") }, "the patch list ends before 0019")
            assertTrue(copy.resolve("libavcodec/mediacodec_hdr.h").isFile, "0018 adds libavcodec/mediacodec_hdr.h")
        } finally {
            copy.deleteRecursively()
        }
    }

    @Test
    fun theHdrStaticInfoBufferHasTheLayoutAospReads() {
        val copy = patchedCopy() ?: return
        try {
            val include = repoRoot.resolve("native-libs/lgpl").listFiles().orEmpty()
                .map { it.resolve("include") }
                .firstOrNull { it.resolve("libavutil/avconfig.h").isFile }
            val cc = listOf("/usr/bin/cc", "/usr/bin/clang", "/usr/bin/gcc").firstOrNull { File(it).canExecute() }
            if (include == null || cc == null) {
                println("hdr-static-info check degraded: no FFmpeg headers in native-libs/lgpl or no C compiler")
                return
            }
            copy.resolve("probe.c").writeText(PROBE)
            val (built, buildOutput) = run(
                copy,
                listOf(cc, "-std=c11", "-I", include.path, "-I", copy.path, "-o", "probe", "probe.c"),
            )
            assertEquals(0, built, "the probe does not compile:\n$buildOutput")
            val (exit, output) = run(copy, listOf(copy.resolve("probe").path))
            assertEquals(0, exit, output)
            assertEquals(EXPECTED, output.trim().lines())
        } finally {
            copy.deleteRecursively()
        }
    }

    private companion object {
        /** Writes the buffer of three cases, one line of hex each, or "none" when nothing is written. */
        val PROBE = """
            #include <stdio.h>
            #include "libavcodec/mediacodec_hdr.h"

            static void print(const AVMasteringDisplayMetadata *mdm, const AVContentLightMetadata *cll)
            {
                uint8_t out[FF_MEDIACODEC_HDR_STATIC_INFO_SIZE];
                int i;
                if (!ff_mediacodec_hdr_static_info(out, mdm, cll)) {
                    printf("none\n");
                    return;
                }
                for (i = 0; i < FF_MEDIACODEC_HDR_STATIC_INFO_SIZE; i++) printf("%02x", out[i]);
                printf("\n");
            }

            int main(void)
            {
                AVMasteringDisplayMetadata mdm = { 0 };
                AVContentLightMetadata cll = { 0 };
                mdm.display_primaries[0][0] = (AVRational){ 35400, 50000 };
                mdm.display_primaries[0][1] = (AVRational){ 14600, 50000 };
                mdm.display_primaries[1][0] = (AVRational){ 8500, 50000 };
                mdm.display_primaries[1][1] = (AVRational){ 39850, 50000 };
                mdm.display_primaries[2][0] = (AVRational){ 6550, 50000 };
                mdm.display_primaries[2][1] = (AVRational){ 2300, 50000 };
                mdm.white_point[0] = (AVRational){ 15635, 50000 };
                mdm.white_point[1] = (AVRational){ 16450, 50000 };
                mdm.max_luminance = (AVRational){ 10000000, 10000 };
                mdm.min_luminance = (AVRational){ 50, 10000 };
                mdm.has_primaries = 1;
                mdm.has_luminance = 1;
                cll.MaxCLL = 1000;
                cll.MaxFALL = 400;
                print(&mdm, &cll);
                print(NULL, &cll);
                print(NULL, NULL);
                return 0;
            }
        """.trimIndent()

        /**
         * BT.2020 primaries and the D65 white point in units of 0.00002, 1000 and 0.005 cd/m2, and a
         * content light of 1000 and 400 cd/m2, little-endian after the descriptor ID 0. Worked out by
         * hand from the layout of AOSP's ColorUtils::getHDRStaticInfoFromFormat.
         */
        val EXPECTED = listOf(
            "00" + "488a" + "0839" + "3421" + "aa9b" + "9619" + "fc08" + "133d" + "4240" + "e803" + "3200" + "e803" + "9001",
            "00" + "0000".repeat(10) + "e803" + "9001",
            "none",
        )
    }
}
