package io.github.yuroyami.kiteffmpeg

/** A WebVTT subtitle in Matroska whose first cue carries settings and an identifier (#260). */
internal object PacketSideDataFixtures {
    /**
     * Two cues: the first is `cue-1`, from 0 to 1 s, with the settings [SETTINGS]; the second has
     * neither. Made from a `.vtt` file with `ffmpeg -fflags +bitexact -i x.vtt -c copy -bitexact
     * -map_metadata -1 x.mkv`, which keeps the settings and the identifier as packet side data.
     */
    val WEBVTT_MKV: ByteArray = (
        "1a45dfa3a34286810142f7810142f2810442f381084282886d6174726f736b61428781044285810218538067010000" +
        "00000001e9114d9b74c0bf840b349f9a4dbb8b53ab841549a96653ac81a14dbb8b53ab841654ae6b53ac81cc4dbb8c" +
        "53ab841254c36753ac8201164dbb8c53ab841c53bb6b53ac8201b3ec01000000000000530000000000000000000000" +
        "0000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000" +
        "000000000000000000000000000000000000000000000000001549a966a6bf849416ba522ad7b1830f42404d80844c" +
        "6176665741844c617666448988409f4000000000001654ae6bc5bf84dadbd09aae0100000000000036d7810173c588" +
        "00000000000000019c810022b59c83756e648881008692445f5745425654542f5355425449544c455383811155ee81" +
        "001254c367bbbf84ceb4b09d7373b263c08b63c588000000000000000167c8a145a3884455524154494f4e44879330" +
        "303a30303a30322e303030303030303030001f43b675d8bf84e8c7c76fe78100a0baa1b4810000006375652d310a61" +
        "6c69676e3a737461727420706f736974696f6e3a313025206c696e653a3130250a546f70206c6566749b8203e8a091" +
        "a18b8103e8000a0a506c61696e9b8203e81c53bb6bb1bf8423baf1fabb93b38100b78ef78101f1820156f08109b282" +
        "03e8bb94b38203e8b78ef78101f1820156f08145b28203e8"
        ).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    const val WEBVTT_MKV_SHA256: String = "7aaf11fd48ddd8a0f606e1df17beb0af33ae0eac2db6bc817f512a5e8d0e2529"

    /** The settings of the first cue. */
    const val SETTINGS: String = "align:start position:10% line:10%"

    /** The identifier of the first cue. */
    const val IDENTIFIER: String = "cue-1"
}
