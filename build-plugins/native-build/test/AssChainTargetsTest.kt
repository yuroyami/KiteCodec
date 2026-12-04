package io.github.yuroyami.kiteffmpeg.buildtools

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The targets of the libass chain, and the release job that builds them (#285). */
class AssChainTargetsTest {

    private val repoRoot = File(checkNotNull(System.getProperty("kiteffmpeg.repo.root"))).canonicalFile

    @Test
    fun theChainBuildsForEveryNativeTarget() {
        assertEquals(TargetTriple.entries.toSet(), BuildAssChainTask.SUPPORTED_TARGETS)
    }

    @Test
    fun theReleaseJobBuildsEveryTargetOfTheChain() {
        val workflow = repoRoot.resolve(".github/workflows/release-ass-chain.yml").readText()
        val pairs = Regex("""\{ target: ([\w-]+),\s+task: (\w+) \}""").findAll(workflow)
            .map { it.groupValues[1] to it.groupValues[2] }
            .toSet()
        val expected = BuildAssChainTask.SUPPORTED_TARGETS.map { it.dirName to it.commandSuffix }.toSet() +
            ("wasm32" to "Wasm32")
        assertEquals(expected, pairs)
    }
}
