package com.music.bitchord.data.innertube

import com.music.bitchord.playback.flow.moodBit
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FlowRadioParserTest {

    private fun chip(playlistId: String) = """
        { "chipCloudChipRenderer": { "navigationEndpoint": { "queueUpdateCommand": { "fetchContentsCommand": {
          "watchEndpoint": { "playlistId": "$playlistId" } } } } } }"""

    private fun moodsOf(vararg playlistIds: String): Int? =
        InnertubeParser.parseRadioMoods(Json.parseToJsonElement("""{ "chips": [ ${playlistIds.joinToString { chip(it) }} ] }"""))

    @Test
    fun aRadiosMoodsAreReadFromItsChips() {
        val moods = moodsOf("RDATmXvjgyShFzdB_Q", "RDATmavjgyShFzdB_Q", "RDATmfvjgyShFzdB_Q")
        assertEquals(moodBit('X') or moodBit('a') or moodBit('f'), moods)
    }

    /** Decades, genres, the plain radio, and a mood this app does not know. */
    @Test
    fun otherChipsSayNothingAboutTheMood() {
        assertEquals(0, moodsOf("RDATd0XvjgyShFzdB_Q", "RDATgKXvjgyShFzdB_Q", "RDAMVMjgyShFzdB_Q", "RDATm9vjgyShFzdB_Q"))
    }

    /** A longer code that merely starts like a mood's is something else. */
    @Test
    fun aCodeIsExactlyOneLetter() {
        assertEquals(0, moodsOf("RDATmXXvjgyShFzdB_Q", "RDATm"))
    }

    /** The queue's own rows link to playlists too, and without chips the mood is unknown, not absent. */
    @Test
    fun aQueueWithoutChipsLeavesTheMoodUnknown() {
        val root = Json.parseToJsonElement("""{ "row": { "watchEndpoint": { "playlistId": "RDATmXvjgyShFzdB_Q" } } }""")
        assertNull(InnertubeParser.parseRadioMoods(root))
    }
}
