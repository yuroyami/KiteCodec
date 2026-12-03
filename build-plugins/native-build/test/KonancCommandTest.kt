package io.github.yuroyami.kiteffmpeg.buildtools

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The sysroot warmup runs the Kotlin/Native compiler jar with `java` rather than through
 * `konanc.bat`, which failed on Windows from the folder the Kotlin Toolchain unpacks it into.
 */
class KonancCommandTest {
    @Test
    fun theWindowsCommandRunsTheCompilerJarWithJavaExe() {
        val home = File("C:/cache/kotlin-native-prebuilt-2.4.21-windows-x86_64.zip.15bdc4.d")
        val command = konancCommand(home.resolve("bin/konanc.bat"), listOf("-target", "mingw_x64"), File("C:/jdk"), 25)
        assertEquals(File("C:/jdk/bin/java.exe").path, command.first())
        assertTrue("-Dkonan.home=${home.absoluteFile.path}" in command, command.toString())
        assertTrue("--enable-native-access=ALL-UNNAMED" in command, command.toString())
        val classpath = command[command.indexOf("-cp") + 1]
        assertEquals(home.absoluteFile.resolve("konan/lib/kotlin-native-compiler-embeddable.jar").path, classpath)
        assertEquals(listOf("org.jetbrains.kotlin.cli.utilities.MainKt", "konanc", "-target", "mingw_x64"), command.takeLast(4))
    }

    @Test
    fun aJavaBefore24GetsNoNativeAccessFlag() {
        val command = konancCommand(File("/kn/bin/konanc"), emptyList(), File("/jdk"), 21)
        assertEquals(File("/jdk/bin/java").path, command.first())
        assertTrue(command.none { it.startsWith("--enable-native-access") }, command.toString())
    }

    private fun jar(vararg entries: String): File {
        val file = File.createTempFile("compiler", ".jar").apply { deleteOnExit() }
        java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { zip.putNextEntry(java.util.zip.ZipEntry(it)); zip.closeEntry() }
        }
        return file
    }

    @Test
    fun aJarWithTheMainClassIsUsable() {
        assertEquals(null, compilerJarProblem(jar("org/jetbrains/kotlin/cli/utilities/MainKt.class")))
    }

    @Test
    fun aJarWithoutTheMainClassIsNamedBroken() {
        val problem = compilerJarProblem(jar("META-INF/MANIFEST.MF"))
        assertTrue(problem != null && "1 entries" in problem && "MainKt.class" in problem, problem)
    }

    @Test
    fun aFileThatIsNoJarIsNamedBroken() {
        val file = File.createTempFile("compiler", ".jar").apply { deleteOnExit(); writeText("not a zip") }
        val problem = compilerJarProblem(file)
        assertTrue(problem != null && "cannot be read as a jar" in problem, problem)
    }
}
