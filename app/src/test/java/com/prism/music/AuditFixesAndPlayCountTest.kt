package com.prism.music

import com.prism.music.custom.CustomSongStats
import com.prism.music.data.db.SongUploadCandidate
import com.prism.music.data.db.matchingUploadSongIds
import com.prism.music.data.db.mergeUploadTitleKey
import com.prism.music.data.innertube.Parser
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditFixesAndPlayCountTest {

    @Test
    fun pickDisplayPlayCount_prefersCatalogAggregateWhenSignificantlyHigherThanSingleUpload() {
        // Catalog aggregated count (e.g. 120M) beats single Art Track views (45M)
        val picked = CustomSongStats.pickDisplayPlayCount(
            catalogPlays = 120_000_000L,
            singleVideoViews = 45_123_456L,
        )
        assertNotNull(picked)
        assertEquals(120_000_000L, picked!!.count)
        assertTrue(picked.isCatalogAggregate)

        // When catalog plays is within 6% rounding tolerance (or lower) than single upload views, keep exact single upload integer
        val exactPreferred = CustomSongStats.pickDisplayPlayCount(
            catalogPlays = 10_200_000L,
            singleVideoViews = 10_180_500L,
        )
        assertNotNull(exactPreferred)
        assertEquals(10_180_500L, exactPreferred!!.count)
        assertFalse(exactPreferred.isCatalogAggregate)

        // Fallback when either source is missing or non-positive
        val onlyCatalog = CustomSongStats.pickDisplayPlayCount(catalogPlays = 9_080_000L, singleVideoViews = null)
        assertNotNull(onlyCatalog)
        assertEquals(9_080_000L, onlyCatalog!!.count)
        assertTrue(onlyCatalog.isCatalogAggregate)

        val onlyViews = CustomSongStats.pickDisplayPlayCount(catalogPlays = 0L, singleVideoViews = 123_456L)
        assertNotNull(onlyViews)
        assertEquals(123_456L, onlyViews!!.count)
        assertFalse(onlyViews.isCatalogAggregate)

        assertNull(CustomSongStats.pickDisplayPlayCount(catalogPlays = null, singleVideoViews = null))
    }

    @Test
    fun matchingUploadSongIds_mergesSingleAlbumLocalizedAndCounterpartUploadsSafely() {
        assertEquals("blue valentine", mergeUploadTitleKey("Blue Valentine (Remastered 2026) [Audio]"))

        val playing = Song(
            id = "album_id_1",
            title = "Blue Valentine",
            artists = listOf(ArtistRef("NMIXX", "UC_NMIXX")),
        )
        val candidates = listOf(
            SongUploadCandidate("album_id_1", "Blue Valentine", "NMIXX", "NMIXX", "UC_NMIXX"),
            SongUploadCandidate("single_id_2", "Blue Valentine (Single Ver.)", "NMIXX", "NMIXX", "UC_NMIXX"),
            SongUploadCandidate("local_name_3", "Blue Valentine", "엔믹스", "엔믹스", "UC_NMIXX"),
            SongUploadCandidate("other_song", "Dash", "NMIXX", "NMIXX", "UC_NMIXX"),
            SongUploadCandidate("other_artist", "Blue Valentine", "Other Artist", "Other Artist", "UC_OTHER"),
        )
        val ids = matchingUploadSongIds(playing, setOf("mv_counterpart_4"), candidates)
        assertEquals(setOf("mv_counterpart_4", "album_id_1", "single_id_2", "local_name_3"), ids)

        // Artistless songs keep explicit knownIds without matching unrelated songs
        val noArtistSong = Song(id = "local:1", title = "Untitled", artists = emptyList())
        val minimalIds = matchingUploadSongIds(noArtistSong, setOf("mv_1"), candidates)
        assertEquals(setOf("mv_1", "local:1"), minimalIds)
    }

    @Test
    fun parserResponsive_extractsSongPlaysFromSubtitleAndDedicatedColumn() {
        val searchRowJson = Json.parseToJsonElement(
            """
            {
              "playlistItemData": { "videoId": "song_vid_1" },
              "flexColumns": [
                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Blinding Lights" } ] } } },
                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [
                  { "text": "The Weeknd", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_WEEKND", "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" } } } } },
                  { "text": " • " },
                  { "text": "189M plays" },
                  { "text": " • " },
                  { "text": "3:20" }
                ] } } }
              ],
              "overlay": {
                "musicItemThumbnailOverlayRenderer": {
                  "content": {
                    "musicPlayButtonRenderer": {
                      "playNavigationEndpoint": {
                        "watchEndpoint": {
                          "videoId": "song_vid_1",
                          "watchEndpointMusicSupportedConfigs": {
                            "watchEndpointMusicConfig": { "musicVideoType": "MUSIC_VIDEO_TYPE_ATV" }
                          }
                        }
                      }
                    }
                  }
                }
              }
            }
            """.trimIndent(),
        ).jsonObject

        val parsed = Parser.responsive(searchRowJson) as? SongItem
        assertNotNull(parsed)
        assertEquals("song_vid_1", parsed!!.song.id)
        assertEquals(189_000_000L, parsed.plays)
    }
}
