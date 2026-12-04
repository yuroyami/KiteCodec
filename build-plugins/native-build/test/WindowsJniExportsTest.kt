package io.github.yuroyami.kiteffmpeg.buildtools

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What keeps the Windows JNI library to the one export `JNI_OnLoad` (#301). */
class WindowsJniExportsTest {

    private val repoRoot = File(checkNotNull(System.getProperty("kiteffmpeg.repo.root"))).canonicalFile

    @Test
    fun libopusBuildsWithoutDllexportOnWindowsOnly() {
        assertEquals(listOf("-DOPUS_EXPORT="), BuildOpusTask.crossCArgs(TargetTriple.MingwX64))
        (TargetTriple.entries - TargetTriple.MingwX64).forEach {
            assertEquals(emptyList(), BuildOpusTask.crossCArgs(it), "${it.dirName} changes OPUS_EXPORT")
        }
    }

    @Test
    fun theHelperArchiveMarksNothingDllexport() {
        listOf("kitecodec_helpers.h", "kitecodec_abi.h").forEach { name ->
            val header = repoRoot.resolve("native/kitecodec-c/include/$name").readText()
            assertTrue("#define KC_API\n" in header, "$name gives KC_API a value on Windows")
            assertFalse("dllexport" in header.substringAfter("#if defined(_WIN32)"), "$name marks a helper dllexport")
        }
    }

    @Test
    fun theModuleDefinitionFileExportsJniOnLoadOnly() {
        val exports = repoRoot.resolve("native/kitecodec-jni/exports.def").readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith(";") && it != "EXPORTS" }
        assertEquals(listOf("JNI_OnLoad"), exports)
    }
}
