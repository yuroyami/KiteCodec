package io.github.yuroyami.kiteffmpeg

import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A packet on the web hands out the settings of a WebVTT cue in Matroska (#260). */
@OptIn(KiteFFmpegLowLevelApi::class)
class WebPacketSideDataTest {

    @BeforeTest fun start() = forgetCodecModule()

    @AfterTest fun finish() = forgetCodecModule()

    @Test
    fun theFirstCueCarriesItsSettingsAndTheSecondNone() = runTest {
        if (!useLinkedCodecModule()) return@runTest
        MediaSource.open(SyncBytes(PacketSideDataFixtures.WEBVTT_MKV)).use { source ->
            source.openPacketReader(source.streams).use { reader ->
                val first = reader.read()!!
                val second = reader.read()!!
                try {
                    assertEquals(PacketSideDataFixtures.SETTINGS, first.sideData(PacketSideDataType.WebVttSettings)?.decodeToString())
                    assertEquals(PacketSideDataFixtures.IDENTIFIER, first.sideData(PacketSideDataType.WebVttIdentifier)?.decodeToString())
                    assertNull(second.sideData(PacketSideDataType.WebVttSettings))
                } finally {
                    first.close()
                    second.close()
                }
            }
        }
    }
}
