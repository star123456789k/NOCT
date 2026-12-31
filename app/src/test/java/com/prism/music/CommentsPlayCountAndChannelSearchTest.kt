package com.prism.music

import com.prism.music.custom.YouTubeCommentsRepository
import com.prism.music.data.innertube.Parser
import com.prism.music.data.innertube.YouTubeChannelApi
import com.prism.music.data.innertube.YouTubeMusic
import com.prism.music.data.innertube.YouTubeVideoItem
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.Song
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentsPlayCountAndChannelSearchTest {

    private val json = Json { ignoreUnknownKeys = true }

    // =========================================================================
    // 1. Comment Like Parsing, Action Status, and Optimistic Count Transitions
    // =========================================================================

    @Test
    fun parseCommentsPage_modernPayloadExtractsLikeStateAndActionTokens() {
        val raw = """
            {
              "onResponseReceivedEndpoints": [
                {
                  "reloadContinuationItemsCommand": {
                    "continuationItems": [
                      {
                        "commentThreadRenderer": {
                          "commentViewModel": {
                            "commentViewModel": {
                              "commentId": "UgzModernComment1",
                              "toolbarStateKey": "toolbar-state-1",
                              "toolbarSurfaceKey": "toolbar-surface-1"
                            }
                          }
                        }
                      }
                    ]
                  }
                }
              ],
              "frameworkUpdates": {
                "entityBatchUpdate": {
                  "mutations": [
                    {
                      "payload": {
                        "commentEntityPayload": {
                          "properties": {
                            "commentId": "UgzModernComment1",
                            "content": { "content": "이 라이브 진짜 레전드" },
                            "publishedTime": "2일 전"
                          },
                          "author": {
                            "displayName": "@listener_kr",
                            "avatarThumbnailUrl": "https://yt3.ggpht.com/a1"
                          },
                          "toolbar": {
                            "likeCountNotliked": "42",
                            "likeCountLiked": "43"
                          }
                        }
                      }
                    },
                    {
                      "payload": {
                        "engagementToolbarStateEntityPayload": {
                          "key": "toolbar-state-1",
                          "likeState": "TOOLBAR_LIKE_STATE_LIKED",
                          "heartState": "TOOLBAR_HEART_STATE_HEARTED"
                        }
                      }
                    },
                    {
                      "payload": {
                        "engagementToolbarSurfaceEntityPayload": {
                          "key": "toolbar-surface-1",
                          "likeCommand": {
                            "innertubeCommand": {
                              "performCommentActionEndpoint": {
                                "action": "ACTION_LIKE_TOKEN_1"
                              }
                            }
                          },
                          "unlikeCommand": {
                            "innertubeCommand": {
                              "performCommentActionEndpoint": {
                                "action": "ACTION_UNLIKE_TOKEN_1"
                              }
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

        val page = YouTubeCommentsRepository.parseCommentsPage(json.parseToJsonElement(raw).jsonObject)
        assertEquals(1, page.comments.size)
        val c = page.comments.first()
        assertEquals("UgzModernComment1", c.id)
        assertTrue(c.isLiked)
        assertTrue(c.isHearted)
        assertEquals("43", c.likeCount)
        assertEquals("42", c.likeCountNotLiked)
        assertEquals("43", c.likeCountLiked)
        assertEquals("ACTION_LIKE_TOKEN_1", c.likeAction)
        assertEquals("ACTION_UNLIKE_TOKEN_1", c.unlikeAction)
    }

    @Test
    fun parseCommentsPage_legacyRendererExtractsLikeToggleAndTokens() {
        val raw = """
            {
              "onResponseReceivedEndpoints": [
                {
                  "appendContinuationItemsAction": {
                    "continuationItems": [
                      {
                        "commentThreadRenderer": {
                          "comment": {
                            "commentRenderer": {
                              "commentId": "UgzLegacy1",
                              "authorText": { "simpleText": "@legacy_user" },
                              "contentText": { "runs": [ { "text": "좋은 노래입니다" } ] },
                              "publishedTimeText": { "runs": [ { "text": "1주 전" } ] },
                              "voteCount": { "simpleText": "10" },
                              "isLiked": false,
                              "actionButtons": {
                                "commentActionButtonsRenderer": {
                                  "likeButton": {
                                    "toggleButtonRenderer": {
                                      "isToggled": false,
                                      "defaultServiceEndpoint": {
                                        "performCommentActionEndpoint": { "action": "LEGACY_LIKE_TOK" }
                                      },
                                      "toggledServiceEndpoint": {
                                        "performCommentActionEndpoint": { "action": "LEGACY_UNLIKE_TOK" }
                                      }
                                    }
                                  }
                                }
                              }
                            }
                          }
                        }
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val page = YouTubeCommentsRepository.parseCommentsPage(json.parseToJsonElement(raw).jsonObject)
        assertEquals(1, page.comments.size)
        val c = page.comments.first()
        assertEquals("UgzLegacy1", c.id)
        assertFalse(c.isLiked)
        assertEquals("10", c.likeCount)
        assertEquals("LEGACY_LIKE_TOK", c.likeAction)
        assertEquals("LEGACY_UNLIKE_TOK", c.unlikeAction)
    }

    @Test
    fun parseReplies_modernPayloadExtractsLikeTokensAndContinuation() {
        val raw = """
            {
              "onResponseReceivedEndpoints": [
                {
                  "appendContinuationItemsAction": {
                    "continuationItems": [
                      {
                        "commentViewModel": {
                          "commentId": "UgzReply1",
                          "toolbarStateKey": "reply-state-1",
                          "toolbarSurfaceKey": "reply-surface-1"
                        }
                      },
                      {
                        "continuationItemRenderer": {
                          "continuationEndpoint": {
                            "continuationCommand": { "token": "NEXT_REPLY_PAGE" }
                          }
                        }
                      }
                    ]
                  }
                }
              ],
              "frameworkUpdates": {
                "entityBatchUpdate": {
                  "mutations": [
                    {
                      "payload": {
                        "commentEntityPayload": {
                          "properties": {
                            "commentId": "UgzReply1",
                            "content": { "content": "동감합니다!" },
                            "publishedTime": "1시간 전"
                          },
                          "author": { "displayName": "@replier" },
                          "toolbar": {
                            "likeCountNotliked": "0",
                            "likeCountLiked": "1"
                          }
                        }
                      }
                    },
                    {
                      "payload": {
                        "engagementToolbarStateEntityPayload": {
                          "key": "reply-state-1",
                          "likeState": "TOOLBAR_LIKE_STATE_INDIFFERENT"
                        }
                      }
                    },
                    {
                      "payload": {
                        "engagementToolbarSurfaceEntityPayload": {
                          "key": "reply-surface-1",
                          "likeCommand": {
                            "innertubeCommand": {
                              "performCommentActionEndpoint": { "action": "REPLY_LIKE_TOK" }
                            }
                          },
                          "unlikeCommand": {
                            "innertubeCommand": {
                              "performCommentActionEndpoint": { "action": "REPLY_UNLIKE_TOK" }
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

        val (replies, nextToken) = YouTubeCommentsRepository.parseReplies(json.parseToJsonElement(raw).jsonObject)
        assertEquals(1, replies.size)
        val r = replies.first()
        assertEquals("UgzReply1", r.id)
        assertFalse(r.isLiked)
        assertNull(r.likeCount)
        assertEquals("1", r.likeCountLiked)
        assertEquals("REPLY_LIKE_TOK", r.likeAction)
        assertEquals("REPLY_UNLIKE_TOK", r.unlikeAction)
        assertEquals("NEXT_REPLY_PAGE", nextToken)
    }

    @Test
    fun commentActionStatusAndCountTransitions_behaveAccurately() {
        assertTrue(
            YouTubeCommentsRepository.isCommentActionSucceeded(
                json.parseToJsonElement("""{"actionResults":[{"status":"STATUS_SUCCEEDED"}]}""").jsonObject,
            ),
        )
        assertFalse(
            YouTubeCommentsRepository.isCommentActionSucceeded(
                json.parseToJsonElement("""{"actionResults":[{"status":"STATUS_FAILED"}]}""").jsonObject,
            ),
        )
        assertFalse(
            YouTubeCommentsRepository.isCommentActionSucceeded(
                json.parseToJsonElement("""{"error":{"code":401,"message":"Unauthenticated"}}""").jsonObject,
            ),
        )

        // YouTube-provided liked/notLiked pair takes precedence
        assertEquals(
            "43",
            YouTubeCommentsRepository.resolveNextLikeCount("42", "42", "43", targetLiked = true),
        )
        assertEquals(
            "42",
            YouTubeCommentsRepository.resolveNextLikeCount("43", "42", "43", targetLiked = false),
        )
        // 0 -> 1 -> null transitions
        assertEquals(
            "1",
            YouTubeCommentsRepository.resolveNextLikeCount(null, null, null, targetLiked = true),
        )
        assertNull(
            YouTubeCommentsRepository.resolveNextLikeCount("1", null, null, targetLiked = false),
        )
        // Comma-formatted integer increments/decrements
        assertEquals(
            "1,000",
            YouTubeCommentsRepository.resolveNextLikeCount("999", null, null, targetLiked = true),
        )
        assertEquals(
            "1,234",
            YouTubeCommentsRepository.resolveNextLikeCount("1,235", null, null, targetLiked = false),
        )
        // Abbreviated localized count stays stable when no pair is supplied
        assertEquals(
            "1.2만",
            YouTubeCommentsRepository.resolveNextLikeCount("1.2만", null, null, targetLiked = true),
        )
    }

    // =========================================================================
    // 2. Song Play Count Strict Matching (Live/Version & Collab/Artist Isolation)
    // =========================================================================

    @Test
    fun catalogMatcher_rejectsLiveAndAlternateVersionsOfSameTitle() {
        val helper = YouTubeMusic.CatalogMatcherHelper
        assertFalse(helper.isStrictTitleMatch("하루카(Live)", "하루카"))
        assertFalse(helper.isStrictTitleMatch("하루카 (Live)", "하루카"))
        assertFalse(helper.isStrictTitleMatch("하루카 - Live", "하루카"))
        assertFalse(helper.isStrictTitleMatch("하루카 (Acoustic)", "하루카"))
        assertFalse(helper.isStrictTitleMatch("하루카 (Instrumental)", "하루카"))
        assertFalse(helper.isStrictTitleMatch("하루카 (THE FIRST TAKE)", "하루카"))
        assertFalse(helper.isStrictTitleMatch("하루카 (라이브)", "하루카"))
        assertFalse(helper.isStrictTitleMatch("하루카 (English Ver.)", "하루카"))

        // Equivalent live notation and benign Official Audio/MV tags still match
        assertTrue(helper.isStrictTitleMatch("하루카 (Live)", "하루카 - Live"))
        assertTrue(helper.isStrictTitleMatch("하루카 (라이브)", "하루카 (Live)"))
        assertTrue(helper.isStrictTitleMatch("하루카", "하루카 (Official Audio)"))
        assertTrue(helper.isStrictTitleMatch("하루카 (Official MV)", "하루카"))
    }

    @Test
    fun catalogMatcher_enforcesExactMultiArtistCollabRosterAndBlocksSubstringTraps() {
        val helper = YouTubeMusic.CatalogMatcherHelper

        // Solo vs collab must NEVER match (prevents collab inheriting solo original's play count)
        assertFalse(
            helper.isStrictArtistSetMatch(
                targetArtists = listOf(ArtistRef("YOASOBI", "UC_YOASOBI"), ArtistRef("Ayase", "UC_AYASE")),
                targetTitle = "하루카",
                candidateArtists = listOf(ArtistRef("YOASOBI", "UC_YOASOBI")),
                candidateTitle = "하루카",
            ),
        )

        // Different artist with same song title must NEVER match
        assertFalse(
            helper.isStrictArtistSetMatch(
                targetArtists = listOf(ArtistRef("Artist B", "UC_B")),
                targetTitle = "하루카",
                candidateArtists = listOf(ArtistRef("YOASOBI", "UC_YOASOBI")),
                candidateTitle = "하루카",
            ),
        )

        // Substring trap ("AI" vs "Aimer") must NEVER match
        assertFalse(
            helper.isStrictArtistSetMatch(
                targetArtists = listOf(ArtistRef("AI")),
                targetTitle = "Story",
                candidateArtists = listOf(ArtistRef("Aimer")),
                candidateTitle = "Story",
            ),
        )

        // Featured artist embedded in title matches structured two-artist roster
        assertTrue(
            helper.isStrictArtistSetMatch(
                targetArtists = listOf(ArtistRef("IU")),
                targetTitle = "에잇 (feat. SUGA)",
                candidateArtists = listOf(ArtistRef("IU"), ArtistRef("SUGA")),
                candidateTitle = "에잇",
            ),
        )

        // Localized artist names with matching YouTube artistId match cleanly
        assertTrue(
            helper.isStrictArtistSetMatch(
                targetArtists = listOf(ArtistRef("요아소비", "UCvpredjG93ifbCP1Y77JyFA")),
                targetTitle = "하루카",
                candidateArtists = listOf(ArtistRef("YOASOBI", "UCvpredjG93ifbCP1Y77JyFA")),
                candidateTitle = "하루카",
            ),
        )
    }

    @Test
    fun catalogMatcher_candidateRejectsLiveVersionCollabMismatchAndDurationDrift() {
        val helper = YouTubeMusic.CatalogMatcherHelper
        val studioCandidate = Song(
            id = "studio_haruka",
            title = "하루카",
            artists = listOf(ArtistRef("YOASOBI", "UC_YOASOBI")),
            durationSec = 244,
        )

        // "하루카(Live)" must NOT inherit studio "하루카" 1억회
        assertFalse(
            helper.matchesCatalogSearchCandidate(
                targetTitle = "하루카(Live)",
                targetArtists = listOf(ArtistRef("YOASOBI", "UC_YOASOBI")),
                targetDurationSec = 260,
                candidate = studioCandidate,
            ),
        )

        // Collab with same title must NOT inherit solo studio play count
        assertFalse(
            helper.matchesCatalogSearchCandidate(
                targetTitle = "하루카",
                targetArtists = listOf(ArtistRef("YOASOBI", "UC_YOASOBI"), ArtistRef("Guest", "UC_GUEST")),
                targetDurationSec = 244,
                candidate = studioCandidate,
            ),
        )

        // Same title + same artist + excessive duration drift (>12s) rejected
        assertFalse(
            helper.matchesCatalogSearchCandidate(
                targetTitle = "하루카",
                targetArtists = listOf(ArtistRef("YOASOBI", "UC_YOASOBI")),
                targetDurationSec = 310,
                candidate = studioCandidate,
            ),
        )

        // Exact edition + exact artist + close duration accepted
        assertTrue(
            helper.matchesCatalogSearchCandidate(
                targetTitle = "하루카 (Official Audio)",
                targetArtists = listOf(ArtistRef("YOASOBI", "UC_YOASOBI")),
                targetDurationSec = 246,
                candidate = studioCandidate,
            ),
        )
    }

    @Test
    fun parserPlayCount_ignoresBrowseEndpointAlbumTitlesWithNumbers() {
        val rowWithNumericAlbum = json.parseToJsonElement(
            """
            {
              "flexColumns": [
                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Blank Space" } ] } } },
                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Taylor Swift" } ] } } },
                {
                  "musicResponsiveListItemFlexColumnRenderer": {
                    "text": {
                      "runs": [
                        {
                          "text": "1989",
                          "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_1989" } }
                        }
                      ]
                    }
                  }
                }
              ]
            }
            """.trimIndent(),
        )
        assertNull(Parser.playCount(rowWithNumericAlbum.jsonObject))

        val rowWithRealPlays = json.parseToJsonElement(
            """
            {
              "flexColumns": [
                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "하루카" } ] } } },
                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "YOASOBI" } ] } } },
                {
                  "musicResponsiveListItemFlexColumnRenderer": {
                    "text": { "runs": [ { "text": "재생 1.2억회" } ] }
                  }
                }
              ]
            }
            """.trimIndent(),
        )
        assertEquals(120_000_000L, Parser.playCount(rowWithRealPlays.jsonObject))
    }

    // =========================================================================
    // 3. In-Channel YouTube Video Search Parsing & Local Fallback Filtering
    // =========================================================================

    @Test
    fun parseChannelSummary_extractsExpandableTabSearchParams() {
        val raw = """
            {
              "metadata": {
                "channelMetadataRenderer": {
                  "title": "YOASOBI",
                  "externalId": "UCvpredjG93ifbCP1Y77JyFA"
                }
              },
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "title": "Videos",
                        "endpoint": {
                          "browseEndpoint": { "params": "EgZ2aWRlb3PyBgQKAjoA" },
                          "commandMetadata": { "webCommandMetadata": { "url": "/@YOASOBI/videos" } }
                        }
                      }
                    },
                    {
                      "expandableTabRenderer": {
                        "title": "Search",
                        "endpoint": {
                          "browseEndpoint": { "params": "EgZzZWFyY2gCUSTOM=" }
                        }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val summary = YouTubeChannelApi.parseChannelSummary(
            json.parseToJsonElement(raw),
            "UCvpredjG93ifbCP1Y77JyFA",
        )
        assertNotNull(summary)
        assertEquals("EgZzZWFyY2gCUSTOM=", summary?.searchParams)
    }

    @Test
    fun parseChannelVideoSearchResponse_extractsExpandableTabResultsAndContinuation() {
        val raw = """
            {
              "metadata": {
                "channelMetadataRenderer": {
                  "title": "YOASOBI",
                  "externalId": "UCvpredjG93ifbCP1Y77JyFA"
                }
              },
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [
                    {
                      "expandableTabRenderer": {
                        "selected": true,
                        "content": {
                          "sectionListRenderer": {
                            "contents": [
                              {
                                "itemSectionRenderer": {
                                  "contents": [
                                    {
                                      "videoRenderer": {
                                        "videoId": "HarukaLive01",
                                        "title": { "runs": [ { "text": "YOASOBI「ハルカ」Live at Budokan" } ] },
                                        "lengthText": { "simpleText": "4:20" },
                                        "shortViewCountText": { "simpleText": "조회수 120만회" },
                                        "publishedTimeText": { "simpleText": "1년 전" }
                                      }
                                    },
                                    {
                                      "videoRenderer": {
                                        "videoId": "HarukaMV0002",
                                        "title": { "runs": [ { "text": "YOASOBI「ハルカ」Official Music Video" } ] },
                                        "lengthText": { "simpleText": "4:04" },
                                        "shortViewCountText": { "simpleText": "조회수 1.1억회" },
                                        "publishedTimeText": { "simpleText": "4년 전" }
                                      }
                                    }
                                  ]
                                }
                              },
                              {
                                "continuationItemRenderer": {
                                  "continuationEndpoint": {
                                    "continuationCommand": { "token": "CH_SEARCH_CONT_2" }
                                  }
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

        val page = YouTubeChannelApi.parseChannelVideoSearchResponse(
            res = json.parseToJsonElement(raw),
            channelId = "UCvpredjG93ifbCP1Y77JyFA",
            fallbackChannelName = "YOASOBI",
        )
        assertEquals(2, page.videos.size)
        assertEquals("HarukaLive01", page.videos[0].videoId)
        assertEquals("YOASOBI", page.videos[0].channelName)
        assertEquals("UCvpredjG93ifbCP1Y77JyFA", page.videos[0].channelId)
        assertEquals("HarukaMV0002", page.videos[1].videoId)
        assertEquals("CH_SEARCH_CONT_2", page.continuation)
    }

    @Test
    fun filterVideosLocally_matchesMultiTokenCaseInsensitiveQueries() {
        val pool = listOf(
            YouTubeVideoItem(videoId = "v1", title = "YOASOBI - Haruka (Live at Dome)", channelName = "YOASOBI"),
            YouTubeVideoItem(videoId = "v2", title = "YOASOBI - Idol Official MV", channelName = "YOASOBI"),
            YouTubeVideoItem(videoId = "v3", title = "Behind the Scenes: Haruka Making", channelName = "YOASOBI"),
        )
        val matched = YouTubeChannelApi.filterVideosLocally(pool, "haruka LIVE")
        assertEquals(listOf("v1"), matched.map { it.videoId })

        val matchedHaruka = YouTubeChannelApi.filterVideosLocally(pool, "HARUKA")
        assertEquals(listOf("v1", "v3"), matchedHaruka.map { it.videoId })

        assertTrue(YouTubeChannelApi.filterVideosLocally(pool, "   ").isEmpty())
    }
}
