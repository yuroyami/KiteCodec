package io.github.yuroyami.kiteffmpeg.buildtools

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * LAME's libtool names the static library `libmp3lame.lib` for Windows, because it takes the konan
 * `clang` for Microsoft's `cl` by its name. The archive inside is an ordinary `ar` archive, so the
 * build takes it under either name.
 */
class BuildLameTaskTest {

    private val install: File = Files.createTempDirectory("lame-install-test").toFile()

    @AfterTest
    fun cleanUp() {
        install.deleteRecursively()
    }

    private fun archive(name: String) = install.resolve("lib/$name").apply {
        parentFile.mkdirs()
        writeText("!<arch>\n")
    }

    @Test
    fun theInstalledArchiveIsTheUnixName() {
        val expected = archive("libmp3lame.a")
        assertEquals(expected, BuildLameTask.installedArchive(install))
    }

    @Test
    fun theWindowsNameThatLibtoolGivesIsTakenToo() {
        val expected = archive("libmp3lame.lib")
        assertEquals(expected, BuildLameTask.installedArchive(install))
    }

    @Test
    fun anInstallWithoutTheLibraryHasNoArchive() {
        assertNull(BuildLameTask.installedArchive(install))
    }
}
