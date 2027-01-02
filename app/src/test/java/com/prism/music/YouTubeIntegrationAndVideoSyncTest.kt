package com.prism.music

import com.prism.music.custom.AudioSyncPresetStore
import com.prism.music.data.WatchLaterRepository
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.YouTubeChannelApi
import com.prism.music.data.innertube.YouTubeChannelTabKind
import com.prism.music.data.innertube.YouTubeSortOrder
import com.prism.music.data.innertube.YouTubeVideoItem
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
    fun youtubeChannelApi_parsesLockupPlaylistSourcesThumbnailsAndNextPanelVideos() {
        val playlistsJson = """
            {
              "contents": [
                {
                  "lockupViewModel": {
                    "contentId": "PLiuTvPlaylist001",
                    "contentType": "LOCKUP_CONTENT_TYPE_PLAYLIST",
                    "contentImage": {
                      "collectionThumbnailViewModel": {
                        "primaryThumbnail": {
                          "thumbnailViewModel": {
                            "image": {
                              "sources": [
                                { "url": "//i.ytimg.com/vi/abc12345678/mqdefault.jpg", "width": 320, "height": 180 },
                                { "url": "https://i.ytimg.com/vi/abc12345678/hqdefault.jpg", "width": 480, "height": 360 }
                              ]
                            },
                            "overlays": [
                              { "thumbnailOverlayBadgeViewModel": { "thumbnailBadges": [{ "thumbnailBadgeViewModel": { "text": "24 videos" } }] } }
                            ]
                          }
                        }
                      }
                    },
                    "metadata": {
                      "lockupMetadataViewModel": {
                        "title": { "content": "[IU TV]" }
                      }
                    }
                  }
                }
              ]
            }
        """.trimIndent()
        val parsedLists = YouTubeChannelApi.parsePlaylistsFromContainer(InnerTube.json.parseToJsonElement(playlistsJson), "IU Official")
        assertEquals(1, parsedLists.size)
        assertEquals("PLiuTvPlaylist001", parsedLists[0].playlistId)
        assertEquals("[IU TV]", parsedLists[0].title)
        assertEquals("24 videos", parsedLists[0].videoCountText)
        assertEquals("https://i.ytimg.com/vi/abc12345678/hqdefault.jpg", parsedLists[0].thumbnail)

        val nextPanelJson = """
            {
              "contents": {
                "twoColumnWatchNextResults": {
                  "playlist": {
                    "playlist": {
                      "title": "[IU TV]",
                      "contents": [
                        {
                          "playlistPanelVideoRenderer": {
                            "videoId": "iuVid999999",
                            "title": { "simpleText": "IU TV Behind Ep.1" },
                            "lengthText": { "simpleText": "12:34" },
                            "shortBylineText": { "runs": [{ "text": "IU Official" }] },
                            "thumbnail": { "thumbnails": [{ "url": "https://i.ytimg.com/vi/iuVid999999/hqdefault.jpg" }] }
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val nextPage = YouTubeChannelApi.parsePlaylistResponse(InnerTube.json.parseToJsonElement(nextPanelJson), "PLiuTvPlaylist001")
        assertEquals("[IU TV]", nextPage.title)
        assertEquals(1, nextPage.videos.size)
        assertEquals("iuVid999999", nextPage.videos[0].videoId)
        assertEquals(754, nextPage.videos[0].durationSec)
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

    // =========================================================================
    // 6. General YouTube Channel Search, Subscriptions, Captions, 0.dp Cinema Frame & Copy Polish
    // =========================================================================

    @Test
    fun youtubeChannelApi_parsesGeneralChannelSearchAndNormalizesProtocolRelativeThumbnails() {
        val json = """
            {
              "contents": {
                "twoColumnSearchResultsRenderer": {
                  "primaryContents": {
                    "sectionListRenderer": {
                      "contents": [
                        {
                          "itemSectionRenderer": {
                            "contents": [
                              {
                                "channelRenderer": {
                                  "channelId": "UCUj6rrhMTR9pipbAWBAMvUQ",
                                  "title": { "simpleText": "침착맨" },
                                  "subscriberCountText": { "simpleText": "@ChimChakMan_Official" },
                                  "videoCountText": { "simpleText": "구독자 280만명" },
                                  "thumbnail": { "thumbnails": [{ "url": "//yt3.ggpht.com/chim_avatar=s176" }] },
                                  "ownerBadges": [{ "metadataBadgeRenderer": { "style": "BADGE_STYLE_TYPE_VERIFIED" } }]
                                }
                              }
                            ]
                          }
                        },
                        {
                          "continuationItemRenderer": {
                            "continuationEndpoint": {
                              "continuationCommand": { "token": "CH_SEARCH_NEXT_1" }
                            }
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val page = YouTubeChannelApi.parseChannelSearchResponse(InnerTube.json.parseToJsonElement(json))
        assertEquals(1, page.channels.size)
        val ch = page.channels.first()
        assertEquals("UCUj6rrhMTR9pipbAWBAMvUQ", ch.channelId)
        assertEquals("침착맨", ch.title)
        assertEquals("@ChimChakMan_Official", ch.handle)
        assertEquals("구독자 280만명", ch.subscribers)
        assertEquals("https://yt3.ggpht.com/chim_avatar=s176", ch.thumbnail)
        assertTrue(ch.verified)
        assertFalse(ch.verifiedArtist)
        assertEquals("CH_SEARCH_NEXT_1", page.continuation)
    }

    @Test
    fun youtubeChannelApi_parsesSubscribedChannelsFeChannelsAndGuideFallback() {
        val feChannelsJson = """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "content": {
                          "sectionListRenderer": {
                            "contents": [
                              {
                                "itemSectionRenderer": {
                                  "contents": [
                                    {
                                      "shelfRenderer": {
                                        "content": {
                                          "expandedShelfContentsRenderer": {
                                            "items": [
                                              {
                                                "channelRenderer": {
                                                  "channelId": "UC3SyT4_WLHzN7JmHQwKQZww",
                                                  "title": { "simpleText": "이지금 [IU Official]" },
                                                  "subscriberCountText": { "simpleText": "@dlwlrma" },
                                                  "videoCountText": { "simpleText": "구독자 1020만명" },
                                                  "thumbnail": { "thumbnails": [{ "url": "//yt3.ggpht.com/iu_sub=s176" }] },
                                                  "ownerBadges": [{ "metadataBadgeRenderer": { "style": "BADGE_STYLE_TYPE_VERIFIED_ARTIST" } }]
                                                }
                                              }
                                            ]
                                          }
                                        }
                                      }
                                    }
                                  ]
                                }
                              }
                            ]
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val fePage = YouTubeChannelApi.parseSubscribedChannelsResponse(InnerTube.json.parseToJsonElement(feChannelsJson))
        assertEquals(1, fePage.channels.size)
        assertEquals("UC3SyT4_WLHzN7JmHQwKQZww", fePage.channels.first().channelId)
        assertTrue(fePage.channels.first().verifiedArtist)
        assertEquals("https://yt3.ggpht.com/iu_sub=s176", fePage.channels.first().thumbnail)

        val guideJson = """
            {
              "items": [
                {
                  "guideSubscriptionsSectionRenderer": {
                    "items": [
                      {
                        "guideEntryRenderer": {
                          "navigationEndpoint": {
                            "browseEndpoint": {
                              "browseId": "UCsJ6RuBiTVWRX156FVbeaGg",
                              "canonicalBaseUrl": "/@syukaworld"
                            }
                          },
                          "formattedTitle": { "simpleText": "슈카월드" },
                          "thumbnail": { "thumbnails": [{ "url": "https://yt3.ggpht.com/syuka=s88" }] }
                        }
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()
        val guideChannels = YouTubeChannelApi.parseGuideSubscriptionsResponse(InnerTube.json.parseToJsonElement(guideJson))
        assertEquals(1, guideChannels.size)
        assertEquals("UCsJ6RuBiTVWRX156FVbeaGg", guideChannels.first().channelId)
        assertEquals("슈카월드", guideChannels.first().title)
        assertEquals("@syukaworld", guideChannels.first().handle)
    }

    @Test
    fun youtubeCaptions_supportsManualAsrAndNativeAutoTranslateWithShortVideoCues() {
        val playerJson = InnerTube.json.parseToJsonElement(
            """
            {
              "captions": {
                "playerCaptionsTracklistRenderer": {
                  "captionTracks": [
                    {
                      "baseUrl": "https://www.youtube.com/api/timedtext?v=abc12345678&lang=en&kind=asr",
                      "name": { "simpleText": "English (auto-generated)" },
                      "vssId": "a.en",
                      "languageCode": "en",
                      "kind": "asr",
                      "isTranslatable": true
                    },
                    {
                      "baseUrl": "https://www.youtube.com/api/timedtext?v=abc12345678&lang=ja",
                      "name": { "simpleText": "日本語" },
                      "vssId": ".ja",
                      "languageCode": "ja",
                      "isTranslatable": true
                    }
                  ],
                  "translationLanguages": [
                    { "languageCode": "ko", "languageName": { "simpleText": "한국어" } },
                    { "languageCode": "en", "languageName": { "simpleText": "English" } }
                  ]
                }
              }
            }
            """.trimIndent(),
        ) as kotlinx.serialization.json.JsonObject

        val catalog = com.prism.music.data.lyrics.YouTubeCaptions.extractCatalog(playerJson)
        assertEquals(2, catalog.tracks.size)
        assertEquals(1, catalog.manualTracks.size)
        assertEquals(1, catalog.asrTracks.size)
        assertEquals(2, catalog.translationLanguages.size)

        val vlog = Song(id = "abc12345678", title = "Tokyo Vlog", artists = listOf(ArtistRef("Creator")), isVideo = true)
        // General video selection includes ASR fallback, while still preferring creator-provided manual tracks first
        val generalOrdered = com.prism.music.data.lyrics.YouTubeCaptions.selectTracksForVideo(
            tracks = catalog.tracks,
            song = vlog,
            preferredLang = "ko",
            includeAsr = true,
        )
        assertEquals(2, generalOrdered.size)
        assertFalse(generalOrdered.first().isAsr)
        assertTrue(generalOrdered.last().isAsr)

        // When only ASR tracks exist, general video selection still returns them (music-only selectTracks keeps excluding ASR)
        val asrOnly = catalog.asrTracks
        assertEquals(1, com.prism.music.data.lyrics.YouTubeCaptions.selectTracksForVideo(asrOnly, vlog, "ko", includeAsr = true).size)
        assertTrue(com.prism.music.data.lyrics.YouTubeCaptions.selectTracks(asrOnly, vlog).isEmpty())

        // YouTube native auto-translate query param builder
        val translatedUrl = com.prism.music.data.lyrics.YouTubeCaptions.withParams(
            "https://www.youtube.com/api/timedtext?v=abc12345678&fmt=srv1&tlang=fr",
            fmt = "json3",
            tlang = "ko",
        )
        assertTrue(translatedUrl.contains("fmt=json3"))
        assertTrue(translatedUrl.contains("tlang=ko"))
        assertFalse(translatedUrl.contains("tlang=fr"))

        // Short general video / Shorts with a single spoken cue still parses when minLines = 1
        val singleCueJson3 = """
            {
              "events": [
                {
                  "tStartMs": 1000,
                  "dDurationMs": 2200,
                  "segs": [{ "utf8": "안녕하세요 반갑습니다" }]
                }
              ]
            }
        """.trimIndent()
        assertNotNull(
            com.prism.music.data.lyrics.YouTubeCaptions.parseJson3ToTtml(
                singleCueJson3,
                minLines = 1,
                keepNonLyricCues = true,
            ),
        )
    }

    @Test
    fun cinemaVideoFrame_enforcesZeroDpSharpCornersFullscreenOptionsAndCleanMoodCopy() {
        val root = locateProjectRoot()
        assertEquals(0f, com.prism.music.ui.player.NOCT_VIDEO_PLAYER_CORNER_DP.value, 0.001f)
        assertFalse(
            "Portrait video/MV should default to compact fitted aspect ratio (expand button fills album slot)",
            com.prism.music.ui.player.NOCT_PORTRAIT_VIDEO_FILL_DEFAULT,
        )

        val nowPlaying = File(root, "app/src/main/java/com/prism/music/ui/player/NowPlaying.kt").readText()
        assertTrue(
            "Portrait video frame must use RectangleShape (0.dp sharp corners)",
            nowPlaying.contains("val videoShape = androidx.compose.ui.graphics.RectangleShape"),
        )
        assertFalse(
            "Portrait video frame must not reintroduce RoundedCornerShape(20.dp) clipping",
            nowPlaying.contains("val videoShape = RoundedCornerShape(20.dp)"),
        )
        assertTrue(
            "Portrait video frame must preserve ambient cove lighting glow",
            nowPlaying.contains("ObsidianVideoBreathingGlow"),
        )

        val widePlayer = File(root, "app/src/main/java/com/prism/music/ui/player/WidePlayer.kt").readText()
        assertTrue(
            "WidePlayer video surface must use RectangleShape (0.dp sharp corners)",
            widePlayer.contains(".clip(androidx.compose.ui.graphics.RectangleShape)"),
        )

        val fullscreenVideo = File(root, "app/src/main/java/com/prism/music/ui/player/NowPlayingVideo.kt").readText()
        assertTrue("FullscreenVideo must include FullscreenVideoOptionsSheet", fullscreenVideo.contains("FullscreenVideoOptionsSheet"))
        assertTrue("FullscreenVideo must wire VideoCaptionSheet", fullscreenVideo.contains("VideoCaptionSheet"))
        assertTrue("FullscreenVideo must wire VideoStreamQualitySheet", fullscreenVideo.contains("VideoStreamQualitySheet"))
        assertTrue("FullscreenVideo must wire VideoQualityDownloadSheet", fullscreenVideo.contains("VideoQualityDownloadSheet"))
        assertTrue("FullscreenVideo must wire AudioSyncCalibrationSheet", fullscreenVideo.contains("AudioSyncCalibrationSheet"))

        val playerOptions = File(root, "app/src/main/java/com/prism/music/ui/player/PlayerOptions.kt").readText()
        assertTrue("PlayerOptions mood toggle should use clean Korean title", playerOptions.contains("자동 분위기 이펙트"))
        assertFalse("PlayerOptions must not leak '(최대 25%)' spec jargon", playerOptions.contains("추상 광학 대기 (최대 25%)"))

        val playerPage = File(root, "app/src/main/java/com/prism/music/ui/screens/settings/PlayerPage.kt").readText()
        assertTrue("PlayerPage mood setting should use clean Korean title", playerPage.contains("자동 분위기 이펙트"))
        assertFalse("PlayerPage must not leak '(기본 OFF)' spec jargon", playerPage.contains("플레이어 추상 광학 대기 (기본 OFF)"))
    }

    @Test
    fun playerUiPolish_enforcesCompactCaptionSheetAlignedPortraitVideoMinimalFullscreenHudAndNoMenuEditRow() {
        val root = locateProjectRoot()

        // 1. VideoCaptionSheet simplified with collapsible auto-translate sub-view
        val captionSheet = File(root, "app/src/main/java/com/prism/music/ui/components/VideoDownloadSheet.kt").readText()
        assertTrue("VideoCaptionSheet must use pickingAutoTranslate sub-view state", captionSheet.contains("pickingAutoTranslate"))
        assertTrue("VideoCaptionSheet must show collapsed auto-translate row with chevron", captionSheet.contains("showChevron = true"))
        assertFalse("VideoCaptionSheet must not show verbose auto-select boilerplate row", captionSheet.contains("자동 선택 (제공 자막 우선"))
        assertFalse("VideoCaptionSheet must not duplicate Off row with verbose copy", captionSheet.contains("자막 사용 안 함"))

        // 2. NOCT v2.1 §4.3 & §5.1: Portrait video uses 0.dp full-bleed inside Fixed Media Stage, neutral TitaniumMoonlight darkroom
        //    + empty mini-lyrics collapse for general YouTube videos, and pure Acoustic Backlight Resonance (0 spectrum/horizon clutter).
        val nowPlaying = File(root, "app/src/main/java/com/prism/music/ui/player/NowPlaying.kt").readText()
        assertTrue("Portrait video must compute full-bleed width inside Fixed Media Stage", nowPlaying.contains("val fullBleedVideoWidth = (sleeveMaxWidth + PLAYER_GUTTER * 2).coerceAtLeast(160.dp)"))
        assertTrue("General YouTube videos must lock to TitaniumMoonlight neutral darkroom", nowPlaying.contains("ObsidianMoodPalette.TitaniumMoonlight"))
        assertTrue("General YouTube videos with empty lyrics must collapse mini-lyrics strip", nowPlaying.contains("val hideEmptyVideoStrip = isYouTubeOnly && lyricsState.lines.isEmpty()"))
        assertTrue("NowPlaying must wire Acoustic Backlight Resonance into PlayheadScrubber", nowPlaying.contains("st.acousticResonance * st.smoothPresence()"))
        assertFalse("NowPlaying must not render removed ObsidianReactiveSpectrumBar", nowPlaying.contains("ObsidianReactiveSpectrumBar("))
        assertFalse("NowPlaying must not render removed ObsidianAcousticHorizon", nowPlaying.contains("ObsidianAcousticHorizon("))

        // 3. FullscreenVideo HUD removes quality/BT pills and bottom 4-button row, using Settings icon for options sheet
        val fullscreenVideo = File(root, "app/src/main/java/com/prism/music/ui/player/NowPlayingVideo.kt").readText()
        val hudSection = fullscreenVideo.substringAfter("// ---- Top cinema HUD bar")
            .substringBefore("if (!pip) {")
        assertTrue("Fullscreen top HUD must use Settings icon", hudSection.contains("icon = PrismIcons.Settings"))
        assertFalse("Fullscreen top HUD must not display standalone BT sync pill", hudSection.contains("BT +\${effectiveBtVideoSyncMs}ms"))
        assertFalse("Fullscreen top HUD must not display standalone quality pill", hudSection.contains("showQualitySheet = true"))
        assertFalse("Fullscreen bottom bar must not display standalone speed pill", hudSection.contains("showSpeedSheet = true"))
        assertFalse("Fullscreen bottom bar must not display standalone comments pill", hudSection.contains("showCommentsSheet = true"))
        assertFalse("Fullscreen bottom bar must not display standalone Watch Later pill", hudSection.contains("c.watchLater.toggle"))
        assertFalse("Fullscreen bottom bar must not display standalone download pill", hudSection.contains("showDownloadSheet = true"))
        assertTrue("Fullscreen bottom bar must keep PlayheadScrubber", hudSection.contains("PlayheadScrubber(position, pc.shownDuration)"))
        val optionsSheetSection = fullscreenVideo.substringAfter("private fun FullscreenVideoOptionsSheet(")
        assertTrue("Settings sheet must retain video quality", optionsSheetSection.contains("onQuality"))
        assertTrue("Settings sheet must retain BT video sync", optionsSheetSection.contains("onAudioSync"))
        assertTrue("Settings sheet must retain playback speed", optionsSheetSection.contains("onSpeed"))
        assertTrue("Settings sheet must retain comments", optionsSheetSection.contains("onComments"))
        assertTrue("Settings sheet must retain Watch Later", optionsSheetSection.contains("onToggleWatchLater"))
        assertTrue("Settings sheet must retain video download", optionsSheetSection.contains("onDownload"))

        // 4. PlayerOptionsSheet removes "이 메뉴 편집" and "플레이어 설정" while preserving MenuEditorSheet for Settings
        val playerOptions = File(root, "app/src/main/java/com/prism/music/ui/player/PlayerOptions.kt").readText()
        val playerOptionsSheetBody = playerOptions.substringAfter("fun PlayerOptionsSheet(")
            .substringBefore("private fun PlayerOptionsTabBar(")
        assertFalse("PlayerOptionsSheet must not include edit_this_menu row", playerOptionsSheetBody.contains("edit_this_menu"))
        assertFalse("PlayerOptionsSheet must not open MenuEditorSheet", playerOptionsSheetBody.contains("MenuEditorSheet"))
        assertFalse("PlayerOptionsSheet Visuals tab must not include player_settings row", playerOptionsSheetBody.contains("player_settings"))
        assertTrue("MenuEditorSheet must stay available for Settings -> Player", playerOptions.contains("fun MenuEditorSheet("))

        // 5. Landscape fullscreen captions button uses icon-only FullscreenHudIconButton (no text pill)
        assertFalse("FullscreenVideo must not render text-based FullscreenHudPill", fullscreenVideo.contains("FullscreenHudPill"))
        assertFalse("FullscreenVideo must not show '자막 끄기' label on HUD button", hudSection.contains("자막 끄기"))
        assertTrue("FullscreenVideo captions button must use FullscreenHudIconButton", hudSection.contains("icon = PrismIcons.Lyrics"))
    }

    @Test
    fun artistSortingAndNavigationPolish_enforcesAllSixFixes() {
        val root = locateProjectRoot()

        // 1. YouTubeSortOrder.OLDEST label and client-side sorting for Videos & Shorts
        assertEquals("오래된순", YouTubeSortOrder.OLDEST.labelKo)
        assertEquals(1_200_000L, YouTubeChannelApi.parseViewCount("조회수 120만회"))
        assertEquals(452_000L, YouTubeChannelApi.parseViewCount("45.2만회"))
        assertEquals(1_500_000L, YouTubeChannelApi.parseViewCount("1.5M views"))
        val shorts = listOf(
            YouTubeVideoItem("s1", "Newest", "Artist", viewCountText = "조회수 10만회", isShort = true),
            YouTubeVideoItem("s2", "Most Popular", "Artist", viewCountText = "조회수 240만회", isShort = true),
            YouTubeVideoItem("s3", "Oldest", "Artist", viewCountText = "조회수 50만회", isShort = true),
        )
        assertEquals(listOf("s1", "s2", "s3"), YouTubeChannelApi.sortVideosClientSide(shorts, YouTubeSortOrder.LATEST).map { it.videoId })
        assertEquals(listOf("s2", "s3", "s1"), YouTubeChannelApi.sortVideosClientSide(shorts, YouTubeSortOrder.POPULAR).map { it.videoId })
        assertEquals(listOf("s3", "s2", "s1"), YouTubeChannelApi.sortVideosClientSide(shorts, YouTubeSortOrder.OLDEST).map { it.videoId })

        // 2. Regular artist song sorting (Latest / Popular / Oldest)
        val songs = listOf(
            com.prism.music.data.model.Song("a", "Hit 2021"),
            com.prism.music.data.model.Song("b", "New 2025"),
            com.prism.music.data.model.Song("c", "Classic 2018"),
        )
        val plays = mapOf("a" to 90_000_000L, "b" to 12_000_000L, "c" to 40_000_000L)
        val dates = mapOf(
            "a" to java.time.LocalDate.of(2021, 5, 1).toEpochDay(),
            "b" to java.time.LocalDate.of(2025, 2, 10).toEpochDay(),
            "c" to java.time.LocalDate.of(2018, 10, 10).toEpochDay(),
        )
        assertEquals(
            listOf("b", "a", "c"),
            com.prism.music.custom.CustomSongStats.sortByArtistTrackOrder(songs, com.prism.music.custom.ArtistTrackSort.LATEST, { it.id }, { plays[it.id] }, { dates[it.id] }).map { it.id },
        )
        assertEquals(
            listOf("a", "c", "b"),
            com.prism.music.custom.CustomSongStats.sortByArtistTrackOrder(songs, com.prism.music.custom.ArtistTrackSort.POPULAR, { it.id }, { plays[it.id] }, { dates[it.id] }).map { it.id },
        )
        assertEquals(
            listOf("c", "a", "b"),
            com.prism.music.custom.CustomSongStats.sortByArtistTrackOrder(songs, com.prism.music.custom.ArtistTrackSort.OLDEST, { it.id }, { plays[it.id] }, { dates[it.id] }).map { it.id },
        )

        // 3. MainActivity keeps Library tab active on Library child pages and shields bottom bar margins
        val mainActivity = File(root, "app/src/main/java/com/prism/music/MainActivity.kt").readText()
        assertTrue("MainActivity must preserve Routes.LIBRARY in activeTabRoute", mainActivity.contains("if (owner == Routes.LIBRARY && !inSettingsScreen) Routes.LIBRARY else route"))
        assertTrue("MainActivity must shield bottom bar margin touches", mainActivity.contains("Box(Modifier.matchParentSize().then(touchSink))"))

        // 4. LibraryScreen unifies history to account-only and removes toggle chips
        val libraryScreen = File(root, "app/src/main/java/com/prism/music/ui/screens/LibraryScreen.kt").readText()
        assertFalse("LibraryScreen must remove on_this_phone toggle chip", libraryScreen.contains("R.string.on_this_phone"))
        assertFalse("LibraryScreen must remove your_account toggle chip", libraryScreen.contains("R.string.your_account"))
    }

    @Test
    fun videoPlaybackCaptionHudNavTabsArtistSortAndPillCentering_enforcesAllSixFixes() {
        val root = locateProjectRoot()

        // 1. Video retry window allows multi-step fallbacks before reverting to audio
        assertEquals(3, com.prism.music.playback.MAX_VIDEO_RETRIES_PER_WINDOW)
        assertTrue(com.prism.music.playback.videoRetryAllowed(0L, 1_000L, retryCount = 0, maxRetries = 3))
        assertTrue(com.prism.music.playback.videoRetryAllowed(1_000L, 2_000L, retryCount = 1, maxRetries = 3))
        assertTrue(com.prism.music.playback.videoRetryAllowed(1_000L, 3_000L, retryCount = 2, maxRetries = 3))
        assertFalse(com.prism.music.playback.videoRetryAllowed(1_000L, 4_000L, retryCount = 3, maxRetries = 3))

        // 2. Landscape fullscreen captions button matches other HUD buttons' brightness
        val nowPlayingVideo = File(root, "app/src/main/java/com/prism/music/ui/player/NowPlayingVideo.kt").readText()
        val hudIconBtnBody = nowPlayingVideo.substringAfter("private fun FullscreenHudIconButton(")
            .substringBefore("private fun FullscreenVideoOptionsSheet(")
        assertFalse("FullscreenHudIconButton must not dim/brighten differently via active param", hudIconBtnBody.contains("active: Boolean"))

        // 3. Home bottom bar swaps Library & Search and auto-migrates legacy default once
        assertEquals(
            listOf(com.prism.music.data.prefs.NavTab.HOME, com.prism.music.data.prefs.NavTab.LIBRARY, com.prism.music.data.prefs.NavTab.SEARCH),
            com.prism.music.data.prefs.resolveNavTabs(saved = null, migrated = false),
        )
        assertEquals(
            listOf(com.prism.music.data.prefs.NavTab.HOME, com.prism.music.data.prefs.NavTab.LIBRARY, com.prism.music.data.prefs.NavTab.SEARCH),
            com.prism.music.data.prefs.resolveNavTabs(
                saved = listOf(com.prism.music.data.prefs.NavTab.HOME, com.prism.music.data.prefs.NavTab.SEARCH, com.prism.music.data.prefs.NavTab.LIBRARY),
                migrated = false,
            ),
        )
        assertEquals(
            listOf(com.prism.music.data.prefs.NavTab.HOME, com.prism.music.data.prefs.NavTab.SEARCH, com.prism.music.data.prefs.NavTab.LIBRARY),
            com.prism.music.data.prefs.resolveNavTabs(
                saved = listOf(com.prism.music.data.prefs.NavTab.HOME, com.prism.music.data.prefs.NavTab.SEARCH, com.prism.music.data.prefs.NavTab.LIBRARY),
                migrated = true,
            ),
        )
        val customTabs = listOf(com.prism.music.data.prefs.NavTab.LIBRARY, com.prism.music.data.prefs.NavTab.HOME)
        assertEquals(customTabs, com.prism.music.data.prefs.resolveNavTabs(saved = customTabs, migrated = false))

        // 4 & 5. Artist sort scope, Music Videos entry-only sort, CollectionScreen default order, and ArtistTopBar buttons
        val artistScreen = File(root, "app/src/main/java/com/prism/music/ui/screens/ArtistScreen.kt").readText()
        val artistTopBarBody = artistScreen.substringAfter("internal fun ArtistTopBar(")
            .substringBefore("private fun ArtistHero(")
        val artistTopBarActions = artistTopBarBody.substringBefore("PrismDropdownMenu")
        assertFalse("ArtistTopBar must remove Video button", artistTopBarActions.contains("PrismIcons.Video"))
        assertFalse("ArtistTopBar must remove Radio/Mix button", artistTopBarActions.contains("PrismIcons.Radio"))
        assertTrue("ArtistTopBar must keep More menu button", artistTopBarActions.contains("PrismIcons.More"))
        val artistPageBody = artistScreen.substringBefore("internal fun ArtistTopBar(")
        assertFalse("ArtistScreen outer view must not show ArtistTrackSortChipRow", artistPageBody.contains("ArtistTrackSortChipRow"))
        val browseScreenBody = artistScreen.substringAfter("fun BrowseScreen(")
        assertTrue("BrowseScreen must keep toggleable sort chips for videos", browseScreenBody.contains("ArtistTrackSortChipRow"))
        val collectionScreen = File(root, "app/src/main/java/com/prism/music/ui/screens/CollectionScreen.kt").readText()
        assertFalse("CollectionScreen must exclude ArtistTrackSortChipRow", collectionScreen.contains("ArtistTrackSortChipRow"))

        // 6. NowPlaying centers chapter & SponsorBlock pills between artist name and mini lyrics
        val nowPlaying = File(root, "app/src/main/java/com/prism/music/ui/player/NowPlaying.kt").readText()
        assertTrue("NowPlaying must measure headerTextHeightPx for artist bottom", nowPlaying.contains("headerTextHeightPx"))
        assertTrue("NowPlaying must measure utilityPillHeightPx for pill centering", nowPlaying.contains("utilityPillHeightPx"))
        assertTrue("NowPlaying must compute centeredTopPx using NOCT_STRIP_TOP_PAD", nowPlaying.contains("NOCT_STRIP_TOP_PAD"))
    }

    @Test
    fun finalObsidianPolishFiveRefinements_enforcesAllFiveDetails() {
        val root = locateProjectRoot()

        // 1. ArtistScreen dark backdrop melts to #09090B via ObsidianCollectionBackdrop with ownColor override
        val artistScreen = File(root, "app/src/main/java/com/prism/music/ui/screens/ArtistScreen.kt").readText()
        assertTrue(
            "ArtistScreen must use ObsidianCollectionBackdrop in dark mode",
            artistScreen.contains("if (dark) ObsidianCollectionBackdrop(palette, heroHeight, heroScroll, m, overrideColor = ownColor)"),
        )

        // 2. ArtistYouTubeScreen suppresses duplicate large title at scroll == 0
        val artistYouTube = File(root, "app/src/main/java/com/prism/music/ui/screens/ArtistYouTubeScreen.kt").readText()
        assertTrue("ArtistYouTubeScreen must pass showLargeTitle = false", artistYouTube.contains("showLargeTitle = false"))
        val design = File(root, "app/src/main/java/com/prism/music/ui/components/Design.kt").readText()
        assertTrue("SubPage must support showLargeTitle parameter", design.contains("showLargeTitle: Boolean = true"))

        // 3. Dedicated chapter trigger in NowPlaying & frameless flat hairline rows in VideoChaptersSheet
        val nowPlaying = File(root, "app/src/main/java/com/prism/music/ui/player/NowPlaying.kt").readText()
        assertTrue("NowPlaying must render inline chapter trigger", nowPlaying.contains("player_inline_chapter"))
        val videoDetails = File(root, "app/src/main/java/com/prism/music/custom/CustomVideoDetails.kt").readText()
        val chaptersSheetBody = videoDetails.substringAfter("fun VideoChaptersSheet(")
        assertTrue("VideoChaptersSheet must use NOCT flat hairline rows and navBar padding", chaptersSheetBody.contains("NoctFlatSheetDivider") && chaptersSheetBody.contains("navigationBarsPadding()"))
        assertFalse("VideoChaptersSheet must not draw 4-sided .border on chapter rows", chaptersSheetBody.contains(".border("))

        // 4. OPUS 774 dot + luminance & VideoCaptionSheet pure-white checkmark for Auto/Track states
        assertEquals(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.78f), com.prism.music.ui.player.NOCT_QUALITY_CODEC_COLOR)
        assertEquals(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.48f), com.prism.music.ui.player.NOCT_QUALITY_LOSSY_CODEC_COLOR)
        val enTrack = com.prism.music.data.lyrics.YouTubeCaptions.CaptionTrack(
            baseUrl = "https://example.com/en",
            languageCode = "en",
            name = "영어",
            vssId = ".en",
            isAsr = false,
            isDefaultAudioTrack = false,
            isTranslatable = true,
        )
        val jaAsrTrack = com.prism.music.data.lyrics.YouTubeCaptions.CaptionTrack(
            baseUrl = "https://example.com/ja",
            languageCode = "ja",
            name = "일본어 (자동 생성됨)",
            vssId = "a.ja",
            isAsr = true,
            isDefaultAudioTrack = true,
            isTranslatable = true,
        )
        val autoInfo = com.prism.music.data.lyrics.YouTubeCaptions.ActiveCaptionInfo(
            videoId = "vid123",
            label = "일본어 (자동 생성됨)",
            languageCode = "ja",
            isAsr = true,
            isAutoTranslated = false,
            vssId = "a.ja",
        )
        assertTrue(
            com.prism.music.ui.components.isCaptionTrackSelected(
                isOff = false,
                choice = com.prism.music.data.lyrics.YouTubeCaptions.CaptionChoice.Auto,
                activeInfo = autoInfo,
                track = jaAsrTrack,
            ),
        )
        assertFalse(
            com.prism.music.ui.components.isCaptionTrackSelected(
                isOff = false,
                choice = com.prism.music.data.lyrics.YouTubeCaptions.CaptionChoice.Auto,
                activeInfo = autoInfo,
                track = enTrack,
            ),
        )
        assertFalse(
            com.prism.music.ui.components.isCaptionTrackSelected(
                isOff = true,
                choice = com.prism.music.data.lyrics.YouTubeCaptions.CaptionChoice.Auto,
                activeInfo = autoInfo,
                track = jaAsrTrack,
            ),
        )
        val captionSheet = File(root, "app/src/main/java/com/prism/music/ui/components/VideoDownloadSheet.kt").readText()
        val captionRowBody = captionSheet.substringAfter("private fun CaptionSimpleRow(")
            .substringBefore("internal fun isCaptionTrackSelected(")
        assertTrue("CaptionSimpleRow must render pure white Check icon", captionRowBody.contains("tint = ObsidianColors.PureWhite"))

        // 5. v3.0 unified edge-to-edge docked console replaces legacy floating 3-tab steppedDockInset
        val mainActivity = File(root, "app/src/main/java/com/prism/music/MainActivity.kt").readText()
        assertFalse("MainActivity must remove legacy floating steppedDockInset", mainActivity.contains("steppedDockInset"))
        assertTrue("MainActivity must render docked 54.dp tab strip", mainActivity.contains("val tabStripHeight = lerp(54.dp, 0.dp, barT)"))
        assertTrue("MainActivity must render edge-to-edge bare MiniPlayer inside docked deck", mainActivity.contains("bare = true"))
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
