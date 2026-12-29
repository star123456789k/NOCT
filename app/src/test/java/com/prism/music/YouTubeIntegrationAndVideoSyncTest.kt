package com.prism.music

import com.prism.music.custom.AudioSyncPresetStore
import com.prism.music.data.WatchLaterRepository
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.YouTubeChannelApi
import com.prism.music.data.innertube.YouTubeChannelTabKind
import com.prism.music.data.innertube.YouTubeSortOrder
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.Song
import com.prism.music.data.prefs.AppSettings
import com.prism.music.download.downloadsAsSong
import com.prism.music.playback.VideoSyncClockMath
import com.prism.music.playback.YouTubePlaybackRouter
import com.prism.music.playback.YouTubeVideoRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class YouTubeIntegrationAndVideoSyncTest {

    @Before
    fun resetState() {
        YouTubeVideoRegistry.resetForTest()
        YouTubePlaybackRouter.clearCacheForTest()
    }

    // =========================================================================
    // 1. Bluetooth Video Sync Renderer & Preset Math
    // =========================================================================

    @Test
    fun videoSyncClockMath_zeroOffsetPassesThroughUntouched() {
        val posUs = 5_000_000L
        assertEquals(
            posUs,
            VideoSyncClockMath.computeAdjustedPositionUs(
                positionUs = posUs,
                streamStartPositionUs = 0L,
                offsetMs = 0,
                playbackSpeed = 1f,
            ),
        )
    }

    @Test
    fun videoSyncClockMath_delaysVideoPresentationByBluetoothOffsetAndPlaybackSpeed() {
        // 250ms BT audio delay -> video renderer clock shifts backwards by 250ms at 1x
        assertEquals(
            4_750_000L,
            VideoSyncClockMath.computeAdjustedPositionUs(
                positionUs = 5_000_000L,
                streamStartPositionUs = 0L,
                offsetMs = 250,
                playbackSpeed = 1f,
            ),
        )
        // At 2.0x playback speed, 250ms wall-clock BT delay = 500ms media timeline shift
        assertEquals(
            4_500_000L,
            VideoSyncClockMath.computeAdjustedPositionUs(
                positionUs = 5_000_000L,
                streamStartPositionUs = 0L,
                offsetMs = 250,
                playbackSpeed = 2f,
            ),
        )
    }

    @Test
    fun videoSyncClockMath_clampsToStreamStartToAvoidInitialBlackFrameStall() {
        // Right after start/seek at 100ms with 300ms BT offset -> clamps cleanly to streamStartPositionUs
        assertEquals(
            1_000_000L,
            VideoSyncClockMath.computeAdjustedPositionUs(
                positionUs = 1_100_000L,
                streamStartPositionUs = 1_000_000L,
                offsetMs = 300,
                playbackSpeed = 1f,
            ),
        )
        // Offset above 1200ms is safely clamped to MAX_OFFSET_MS (1200ms)
        assertEquals(
            8_800_000L,
            VideoSyncClockMath.computeAdjustedPositionUs(
                positionUs = 10_000_000L,
                streamStartPositionUs = 0L,
                offsetMs = 5_000,
                playbackSpeed = 1f,
            ),
        )
    }

    @Test
    fun audioSyncPresetStore_effectiveVideoSyncOffsetRespectsToggleTrimAndBounds() {
        assertEquals(0, AudioSyncPresetStore.effectiveVideoSyncOffsetMs(250, enabled = false, extraOffsetMs = 20))
        assertEquals(250, AudioSyncPresetStore.effectiveVideoSyncOffsetMs(250, enabled = true, extraOffsetMs = 0))
        assertEquals(280, AudioSyncPresetStore.effectiveVideoSyncOffsetMs(250, enabled = true, extraOffsetMs = 30))
        assertEquals(0, AudioSyncPresetStore.effectiveVideoSyncOffsetMs(40, enabled = true, extraOffsetMs = -100))
        assertEquals(1200, AudioSyncPresetStore.effectiveVideoSyncOffsetMs(1150, enabled = true, extraOffsetMs = 200))
    }

    // =========================================================================
    // 2. YouTube Channel API Parsers (OAC, Videos, Shorts, Playlists, Sort, WL)
    // =========================================================================

    @Test
    fun youtubeChannelApi_parsesChannelSummaryTabsSortChipsAndVideos() {
        val sampleJson = """
            {
              "metadata": {
                "channelMetadataRenderer": {
                  "title": "이지금 [IU Official]",
                  "externalId": "UC3SyT4_WLHzN7JmHQwKQZww",
                  "avatar": { "thumbnails": [{ "url": "https://yt3.ggpht.com/avatar.jpg", "width": 176, "height": 176 }] }
                }
              },
              "header": {
                "pageHeaderRenderer": {
                  "content": {
                    "pageHeaderViewModel": {
                      "title": { "dynamicTextViewModel": { "text": { "content": "이지금 [IU Official]" } } },
                      "metadata": {
                        "contentMetadataViewModel": {
                          "metadataRows": [
                            { "metadataParts": [{ "text": { "content": "@dlwlrma" } }] },
                            { "metadataParts": [{ "text": { "content": "구독자 1020만명" } }, { "text": { "content": "동영상 512개" } }] }
                          ]
                        }
                      }
                    }
                  }
                }
              },
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "title": "동영상",
                        "selected": true,
                        "endpoint": {
                          "commandMetadata": { "webCommandMetadata": { "url": "/@dlwlrma/videos" } },
                          "browseEndpoint": { "browseId": "UC3SyT4_WLHzN7JmHQwKQZww", "params": "EgZ2aWRlb3PyBgQKAjoA" }
                        },
                        "content": {
                          "richGridRenderer": {
                            "header": {
                              "feedFilterChipBarRenderer": {
                                "contents": [
                                  {
                                    "chipCloudChipRenderer": {
                                      "text": { "simpleText": "최신순" },
                                      "navigationEndpoint": { "continuationCommand": { "token": "tok_latest" } }
                                    }
                                  },
                                  {
                                    "chipCloudChipRenderer": {
                                      "text": { "simpleText": "인기순" },
                                      "navigationEndpoint": { "continuationCommand": { "token": "tok_popular" } }
                                    }
                                  }
                                ]
                              }
                            },
                            "contents": [
                              {
                                "richItemRenderer": {
                                  "content": {
                                    "videoRenderer": {
                                      "videoId": "abc12345678",
                                      "title": { "runs": [{ "text": "[IU TV] 콘서트 비하인드 Vlog" }] },
                                      "lengthText": { "simpleText": "18:42" },
                                      "shortViewCountText": { "simpleText": "조회수 120만회" },
                                      "publishedTimeText": { "simpleText": "2주 전" },
                                      "thumbnail": { "thumbnails": [{ "url": "https://i.ytimg.com/vi/abc12345678/hqdefault.jpg", "width": 480, "height": 360 }] }
                                    }
                                  }
                                }
                              },
                              {
                                "continuationItemRenderer": {
                                  "continuationEndpoint": { "continuationCommand": { "token": "tok_next_page" } }
                                }
                              }
                            ]
                          }
                        }
                      }
                    },
                    {
                      "tabRenderer": {
                        "title": "Shorts",
                        "selected": false,
                        "endpoint": {
                          "commandMetadata": { "webCommandMetadata": { "url": "/@dlwlrma/shorts" } },
                          "browseEndpoint": { "browseId": "UC3SyT4_WLHzN7JmHQwKQZww", "params": "EgZzaG9ydHPyBgUKA5oBAA==" }
                        }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val parsed = YouTubeChannelApi.parseChannelResponse(
            res = InnerTube.json.parseToJsonElement(sampleJson),
            channelId = "UC3SyT4_WLHzN7JmHQwKQZww",
            tab = YouTubeChannelTabKind.VIDEOS,
        )
        assertNotNull(parsed.summary)
        assertEquals("이지금 [IU Official]", parsed.summary!!.title)
        assertEquals("@dlwlrma", parsed.summary!!.handle)
        assertEquals("구독자 1020만명", parsed.summary!!.subscribers)
        assertEquals("EgZ2aWRlb3PyBgQKAjoA", parsed.summary!!.availableTabs[YouTubeChannelTabKind.VIDEOS])
        assertEquals("EgZzaG9ydHPyBgUKA5oBAA==", parsed.summary!!.availableTabs[YouTubeChannelTabKind.SHORTS])
        assertEquals("tok_latest", parsed.sortTokens[YouTubeSortOrder.LATEST])
        assertEquals("tok_popular", parsed.sortTokens[YouTubeSortOrder.POPULAR])
        assertEquals("tok_next_page", parsed.continuation)
        assertEquals(1, parsed.videos.size)
        assertEquals("abc12345678", parsed.videos[0].videoId)
        assertEquals(18 * 60 + 42, parsed.videos[0].durationSec)
        assertEquals("조회수 120만회 · 2주 전", parsed.videos[0].metaLine())
    }

    @Test
    fun youtubeChannelApi_parsesShortsLockupAndPlaylistsAndWatchLater() {
        val shortsJson = """
            {
              "onResponseReceivedActions": {
                "appendContinuationItemsAction": {
                  "continuationItems": [
                    {
                      "richItemRenderer": {
                        "content": {
                          "shortsLockupViewModel": {
                            "onTap": { "innertubeCommand": { "reelWatchEndpoint": { "videoId": "sht98765432" } } },
                            "overlayMetadata": {
                              "primaryText": { "content": "리허설 쇼츠" },
                              "secondaryText": { "content": "조회수 45만회" }
                            }
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val shorts = YouTubeChannelApi.parseChannelResponse(
            res = InnerTube.json.parseToJsonElement(shortsJson),
            channelId = "UC123",
            tab = YouTubeChannelTabKind.SHORTS,
            fallbackChannelName = "IU",
        )
        assertEquals(1, shorts.videos.size)
        assertTrue(shorts.videos[0].isShort)
        assertEquals("sht98765432", shorts.videos[0].videoId)

        val wlJson = """
            {
              "metadata": { "playlistMetadataRenderer": { "title": "나중에 볼 동영상" } },
              "contents": {
                "playlistVideoListRenderer": {
                  "contents": [
                    {
                      "playlistVideoRenderer": {
                        "videoId": "wlVid111111",
                        "setVideoId": "SET_ID_001",
                        "title": { "runs": [{ "text": "Studio Live Behind" }] },
                        "lengthSeconds": "425",
                        "lengthText": { "simpleText": "7:05" },
                        "shortBylineText": { "runs": [{ "text": "IU Official", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC3SyT4_WLHzN7JmHQwKQZww" } } }] }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val wlPage = YouTubeChannelApi.parsePlaylistResponse(InnerTube.json.parseToJsonElement(wlJson), "WL")
        assertEquals("나중에 볼 동영상", wlPage.title)
        assertEquals(1, wlPage.videos.size)
        assertEquals("wlVid111111", wlPage.videos[0].videoId)
        assertEquals("SET_ID_001", wlPage.videos[0].setVideoId)
        assertEquals(425, wlPage.videos[0].durationSec)
    }

    @Test
    fun youtubeChannelApi_picksVerifiedArtistChannelOverFanChannels() {
        val searchJson = """
            {
              "contents": {
                "itemSectionRenderer": {
                  "contents": [
                    {
                      "channelRenderer": {
                        "channelId": "UCfanChannel0000000000",
                        "title": { "simpleText": "IU Fan Clips" }
                      }
                    },
                    {
                      "channelRenderer": {
                        "channelId": "UC3SyT4_WLHzN7JmHQwKQZww",
                        "title": { "simpleText": "이지금 [IU Official]" },
                        "ownerBadges": [
                          { "metadataBadgeRenderer": { "style": "BADGE_STYLE_TYPE_VERIFIED_ARTIST" } }
                        ]
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val picked = YouTubeChannelApi.pickVerifiedArtistChannelId(InnerTube.json.parseToJsonElement(searchJson), "IU")
        assertEquals("UC3SyT4_WLHzN7JmHQwKQZww", picked)
    }

    // =========================================================================
    // 3. Hybrid Router Guards & Replay Exclusion (집계 제외)
    // =========================================================================

    @Test
    fun hybridRouter_identifiesNonMusicTitlesAndGuardsDurationMismatch() {
        assertTrue(YouTubePlaybackRouter.isLikelyNonMusicTitle("[IU TV] 2026 투어 비하인드 Vlog"))
        assertTrue(YouTubePlaybackRouter.isLikelyNonMusicTitle("Holssi M/V Teaser"))
        assertTrue(YouTubePlaybackRouter.isLikelyNonMusicTitle("Album Making Film Ep. 2"))
        assertFalse(YouTubePlaybackRouter.isLikelyNonMusicTitle("IU(아이유) _ Holssi(홀씨) MV"))

        // Official MV (220s) vs Audio (191s) -> delta 29s <= 90s -> compatible
        assertTrue(YouTubePlaybackRouter.isDurationCompatibleForMusicMatch(videoSec = 220, songSec = 191))
        // 18-minute vlog (1080s) vs 3-minute track (191s) -> incompatible!
        assertFalse(YouTubePlaybackRouter.isDurationCompatibleForMusicMatch(videoSec = 1080, songSec = 191))
        // 25s teaser vs 3-minute track -> incompatible!
        assertFalse(YouTubePlaybackRouter.isDurationCompatibleForMusicMatch(videoSec = 25, songSec = 191))
    }

    @Test
    fun youtubeOnlyVideos_areExcludedFromReplayStatsAndDownloadsAsSongSwap() {
        val vlogId = "ytVlog99999"
        val songId = "ytmSong1111"
        YouTubeVideoRegistry.markYouTubeOnly(vlogId, true)

        assertTrue(YouTubeVideoRegistry.isExcludedFromMusicStats(vlogId, isEpisode = false))
        assertFalse(YouTubeVideoRegistry.isExcludedFromMusicStats(songId, isEpisode = false))
        assertTrue(YouTubeVideoRegistry.isExcludedFromMusicStats(songId, isEpisode = true))

        // Even when Settings -> "Songs, not videos: Everywhere" is ON, YOUTUBE_ONLY video never swaps to audio track.
        val everywhereSettings = AppSettings(radioSongsOnly = true, songsEverywhere = true)
        val vlogSong = Song(id = vlogId, title = "Vlog", artists = listOf(ArtistRef("IU")), isVideo = true)
        val mvSong = Song(id = songId, title = "MV", artists = listOf(ArtistRef("IU")), isVideo = true)
        assertFalse(downloadsAsSong(vlogSong, everywhereSettings))
        assertTrue(downloadsAsSong(mvSong, everywhereSettings))
    }

    // =========================================================================
    // 4. Watch Later Persistence, Dedupe & Watched Cleanup
    // =========================================================================

    @Test
    fun watchLaterRepository_persistsAddsRemovesDedupesAndClearsWatched() {
        val dir = Files.createTempDirectory("noct_watch_later_test").toFile()
        try {
            val repo = WatchLaterRepository(libraryDir = dir)
            val v1 = Song(id = "vidA", title = "IU TV Ep.1", artists = listOf(ArtistRef("IU")), durationSec = 600, isVideo = true)
            val v2 = Song(id = "vidB", title = "Holssi MV", artists = listOf(ArtistRef("IU")), durationSec = 210, isVideo = true)

            assertTrue(repo.add(v1, youtubeOnly = true))
            assertTrue(repo.add(v2, youtubeOnly = false))
            // Duplicate add moves to top without duplicating
            assertFalse(repo.add(v1, youtubeOnly = true))
            assertEquals(listOf("vidA", "vidB"), repo.entries.value.map { it.song.id })

            repo.markWatched("vidA")
            assertTrue(repo.entries.value.first { it.song.id == "vidA" }.watched)

            // Round-trip reload from watch_later.json
            val reloaded = WatchLaterRepository(libraryDir = dir)
            assertEquals(2, reloaded.entries.value.size)
            assertTrue(reloaded.entries.value.first { it.song.id == "vidA" }.watched)
            assertTrue(reloaded.entries.value.first { it.song.id == "vidA" }.youtubeOnly)

            val cleared = reloaded.clearWatched()
            assertEquals(1, cleared)
            assertEquals(listOf("vidB"), reloaded.entries.value.map { it.song.id })

            assertTrue(reloaded.remove("vidB"))
            assertTrue(reloaded.entries.value.isEmpty())
            assertNull(reloaded.entries.value.firstOrNull())
        } finally {
            dir.deleteRecursively()
        }
    }

    // =========================================================================
    // 5. Static Wiring & Design Constitution Guard Checks
    // =========================================================================

    @Test
    fun staticWiring_verifiesVideoSyncRendererQualityPickerAndZeroMaterialProgressIndicators() {
        val root = locateProjectRoot()
        val playbackService = File(root, "app/src/main/java/com/prism/music/playback/PlaybackService.kt").readText()
        assertTrue(
            "PlaybackService must register SyncOffsetMediaCodecVideoRenderer",
            playbackService.contains("SyncOffsetMediaCodecVideoRenderer"),
        )
        assertTrue(
            "PlaybackService must exclude YOUTUBE_ONLY videos from Replay PlayEventEntity",
            playbackService.contains("YouTubeVideoRegistry.isExcludedFromMusicStats"),
        )

        val qualitySheet = File(root, "app/src/main/java/com/prism/music/ui/components/VideoDownloadSheet.kt").readText()
        assertTrue(qualitySheet.contains("1080p") && qualitySheet.contains("720p") && qualitySheet.contains("480p") && qualitySheet.contains("360p"))

        val artistYouTube = File(root, "app/src/main/java/com/prism/music/ui/screens/ArtistYouTubeScreen.kt").readText()
        assertFalse("Must never use CircularProgressIndicator", artistYouTube.contains("CircularProgressIndicator"))
        assertFalse("Must never use LinearProgressIndicator", artistYouTube.contains("LinearProgressIndicator"))
        assertFalse("Must never use CircularProgressIndicator", qualitySheet.contains("CircularProgressIndicator"))
        assertFalse("Must never use LinearProgressIndicator", qualitySheet.contains("LinearProgressIndicator"))
    }

    private fun locateProjectRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").canonicalFile
        repeat(4) {
            if (File(dir, "app/src/main/java/com/prism/music").isDirectory) return dir
            dir = dir.parentFile ?: return dir
        }
        return File(".")
    }
}
