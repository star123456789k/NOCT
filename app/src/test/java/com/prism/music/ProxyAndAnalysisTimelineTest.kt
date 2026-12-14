package com.prism.music

import com.prism.music.custom.CustomProxyManager
import com.prism.music.custom.EmotionArcPoint
import com.prism.music.custom.ExpressionNoteCard
import com.prism.music.custom.LyricSectionAnalysis
import com.prism.music.custom.LyricSectionTimelineMatcher
import com.prism.music.custom.SongAnalysisResult
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.prefs.AppSettings
import com.prism.music.ui.theme.Backdrop
import com.prism.music.ui.theme.BackdropScreen
import com.prism.music.ui.theme.ambientFrostShown
import com.prism.music.ui.theme.resolveDetailBackdrop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Proxy

class ProxyAndAnalysisTimelineTest {

    @Test
    fun backdropResolution_respectsAmbientOnHomeAndLiquidOnPlaylists() {
        val pureBlackSettings = AppSettings(frostedPages = true, pureBlack = true, backdrops = emptyMap())
        assertTrue(ambientFrostShown(pureBlackSettings, dark = true))
        assertEquals(Backdrop.DEFAULT, resolveDetailBackdrop(pureBlackSettings).first)

        val homeLiquid = AppSettings(
            backdrops = mapOf(BackdropScreen.HOME.name to Backdrop.LIQUID_SILK.name),
        )
        assertEquals(Backdrop.LIQUID_SILK, resolveDetailBackdrop(homeLiquid).first)

        val libCrystal = AppSettings(
            backdrops = mapOf(
                BackdropScreen.HOME.name to Backdrop.LIQUID_SILK.name,
                BackdropScreen.LIBRARY.name to Backdrop.CRYSTAL_PRISM.name,
            ),
        )
        assertEquals(Backdrop.CRYSTAL_PRISM, resolveDetailBackdrop(libCrystal).first)
    }

    @Test
    fun proxyConfig_validatesAndBuildsBrowseOnlyProxy() {
        val disabled = CustomProxyManager.ProxyConfig(
            enabled = false,
            protocol = CustomProxyManager.ProxyProtocol.SOCKS5,
            host = "127.0.0.1",
            port = 1080,
        )
        assertTrue(disabled.isAddressValid())
        assertFalse(disabled.isActive())
        assertEquals(Proxy.NO_PROXY, disabled.toJavaProxy())

        val socksActive = disabled.copy(enabled = true)
        assertTrue(socksActive.isActive())
        assertEquals(Proxy.Type.SOCKS, socksActive.toJavaProxy().type())

        val httpActive = CustomProxyManager.ProxyConfig(
            enabled = true,
            protocol = CustomProxyManager.ProxyProtocol.HTTP,
            host = "proxy.example.com",
            port = 8080,
        )
        assertEquals(Proxy.Type.HTTP, httpActive.toJavaProxy().type())

        val invalidPort = httpActive.copy(port = 70000)
        assertFalse(invalidPort.isAddressValid())
        assertEquals(Proxy.NO_PROXY, invalidPort.toJavaProxy())

        // 검색·탐색 엔드포인트만 프록시 대상이고 player(음원 스트림)는 제외되어야 함
        assertTrue(CustomProxyManager.isBrowseOrSearchEndpoint("browse"))
        assertTrue(CustomProxyManager.isBrowseOrSearchEndpoint("search"))
        assertTrue(CustomProxyManager.isBrowseOrSearchEndpoint("music/get_search_suggestions"))
        assertTrue(CustomProxyManager.isBrowseOrSearchEndpoint("next"))
        assertFalse(CustomProxyManager.isBrowseOrSearchEndpoint("player"))
        assertFalse(CustomProxyManager.isBrowseOrSearchEndpoint("like/like"))
        assertFalse(CustomProxyManager.isBrowseOrSearchEndpoint("account/accounts_list"))

        val ipv6Active = CustomProxyManager.ProxyConfig(
            enabled = true,
            protocol = CustomProxyManager.ProxyProtocol.SOCKS5,
            host = "[::1]",
            port = 1080,
        )
        assertEquals("::1", ipv6Active.trimmedHost)
        assertTrue(ipv6Active.isAddressValid())
        assertEquals(Proxy.Type.SOCKS, ipv6Active.toJavaProxy().type())
    }

    @Test
    fun parseProxyInput_supportsUrlsHostPortWireGuardLinksAndConfigs() {
        val httpParsed = CustomProxyManager.parseProxyInput("http://user:p%40ss@proxy.example.com:8080")
        assertNotNull(httpParsed)
        assertEquals(CustomProxyManager.ParsedProxyKind.DIRECT_PROXY, httpParsed!!.kind)
        assertEquals(CustomProxyManager.ProxyProtocol.HTTP, httpParsed.protocol)
        assertEquals("proxy.example.com", httpParsed.host)
        assertEquals(8080, httpParsed.port)
        assertEquals("user", httpParsed.username)
        assertEquals("p@ss", httpParsed.password)

        val socksParsed = CustomProxyManager.parseProxyInput("socks5h://u:p@[::1]:1080")
        assertNotNull(socksParsed)
        assertEquals(CustomProxyManager.ProxyProtocol.SOCKS5, socksParsed!!.protocol)
        assertEquals("::1", socksParsed.host)
        assertEquals(1080, socksParsed.port)
        assertEquals("u", socksParsed.username)
        assertEquals("p", socksParsed.password)

        val hostPort = CustomProxyManager.parseProxyInput("127.0.0.1:7890", CustomProxyManager.ProxyProtocol.SOCKS5)
        assertNotNull(hostPort)
        assertEquals(CustomProxyManager.ProxyProtocol.SOCKS5, hostPort!!.protocol)
        assertEquals("127.0.0.1", hostPort.host)
        assertEquals(7890, hostPort.port)

        val ipv6Port = CustomProxyManager.parseProxyInput("[2001:db8::1]:8080")
        assertNotNull(ipv6Port)
        assertEquals("2001:db8::1", ipv6Port!!.host)
        assertEquals(8080, ipv6Port.port)

        val wgUrl = CustomProxyManager.parseProxyInput(
            "wireguard://oJ9+base/64Key==@162.159.192.1:2408/?publickey=abc%3D&address=172.16.0.2/32#Cloudflare%20WARP",
        )
        assertNotNull(wgUrl)
        assertEquals(CustomProxyManager.ParsedProxyKind.WIREGUARD_PROFILE, wgUrl!!.kind)
        assertEquals(CustomProxyManager.ProxyProtocol.SOCKS5, wgUrl.protocol)
        assertEquals("162.159.192.1", wgUrl.host)
        assertEquals(2408, wgUrl.port)
        assertEquals("Cloudflare WARP", wgUrl.label)
        assertEquals("", wgUrl.username)
        assertEquals("", wgUrl.password)
        assertNotNull(wgUrl.note)

        val wgShort = CustomProxyManager.parseProxyInput("wg://198.51.100.10:51820")
        assertNotNull(wgShort)
        assertEquals(CustomProxyManager.ParsedProxyKind.WIREGUARD_PROFILE, wgShort!!.kind)
        assertEquals("198.51.100.10", wgShort.host)
        assertEquals(51820, wgShort.port)

        val wgConf = CustomProxyManager.parseProxyInput(
            """
            [Interface]
            PrivateKey = secretPrivateKey=
            Address = 10.0.0.2/32
            [Peer]
            PublicKey = peerPubKey=
            Endpoint = 162.159.192.1:2408
            """.trimIndent(),
        )
        assertNotNull(wgConf)
        assertEquals(CustomProxyManager.ParsedProxyKind.WIREGUARD_PROFILE, wgConf!!.kind)
        assertEquals("162.159.192.1", wgConf.host)
        assertEquals(2408, wgConf.port)
        assertEquals("", wgConf.username)
        assertEquals("", wgConf.password)

        val wireproxyConf = CustomProxyManager.parseProxyInput(
            """
            [Interface]
            PrivateKey = secret=
            [Peer]
            Endpoint = 162.159.192.1:2408
            [Socks5]
            BindAddress = 127.0.0.1:1080
            Username = alice
            Password = secret
            """.trimIndent(),
        )
        assertNotNull(wireproxyConf)
        assertEquals(CustomProxyManager.ParsedProxyKind.DIRECT_PROXY, wireproxyConf!!.kind)
        assertEquals(CustomProxyManager.ProxyProtocol.SOCKS5, wireproxyConf.protocol)
        assertEquals("127.0.0.1", wireproxyConf.host)
        assertEquals(1080, wireproxyConf.port)
        assertEquals("alice", wireproxyConf.username)
        assertEquals("secret", wireproxyConf.password)

        assertNull(CustomProxyManager.parseProxyInput(""))
        assertNull(CustomProxyManager.parseProxyInput("ftp://example.com:21"))
        assertNull(CustomProxyManager.parseProxyInput("example.com"))
        assertNull(CustomProxyManager.parseProxyInput("127.0.0.1:99999"))
    }

    @Test
    fun timelineMatcher_matchesSectionsRepeatedChorusEmotionArcAndExpressions() {
        val lyrics = listOf(
            LyricLine(timeMs = 10_000L, text = "조용한 새벽 공기가 창문을 두드려"),
            LyricLine(timeMs = 24_000L, text = "아직 잠들지 못한 별빛 아래서"),
            LyricLine(timeMs = 50_000L, text = "너의 이름을 부르면 밤하늘이 열려"),
            LyricLine(timeMs = 70_000L, text = "우린 영원히 빛날 거야"),
            LyricLine(timeMs = 118_000L, text = "모든 시간이 멈춰버린 듯한 순간"),
            LyricLine(timeMs = 148_000L, text = "너의 이름을 부르면 밤하늘이 열려"),
            LyricLine(timeMs = 175_000L, text = "조용히 눈을 감고 다시 내일을 그려"),
        )
        val analysis = SongAnalysisResult(
            oneLineSummary = "새벽의 고요함에서 절정으로 치닫는 희망의 노래",
            moodKeywords = listOf("새벽", "희망"),
            backgroundAndTheme = "새벽의 고요함에서 출발해 절정으로 향하는 곡",
            emotionArc = listOf(
                EmotionArcPoint("기", "잔잔함", 2),
                EmotionArcPoint("승", "설렘", 4),
                EmotionArcPoint("전", "절정", 5),
                EmotionArcPoint("결", "여운", 3),
            ),
            sections = listOf(
                LyricSectionAnalysis(
                    sectionTitle = "1절",
                    lyricExcerpt = "조용한 새벽 공기가 창문을 두드려",
                    translatedExcerpt = "",
                    emotionTag = "잔잔함",
                    interpretation = "도입부 설명",
                ),
                LyricSectionAnalysis(
                    sectionTitle = "후렴 1",
                    lyricExcerpt = "너의 이름을 부르면 밤하늘이 열려",
                    translatedExcerpt = "",
                    emotionTag = "설렘",
                    interpretation = "첫 번째 후렴 설명",
                ),
                LyricSectionAnalysis(
                    sectionTitle = "브릿지 · 클라이맥스",
                    lyricExcerpt = "모든 시간이 멈춰버린 듯한 순간",
                    translatedExcerpt = "",
                    emotionTag = "절정",
                    interpretation = "감정 폭발 구간",
                ),
                LyricSectionAnalysis(
                    sectionTitle = "마지막 후렴 · 아웃트로",
                    lyricExcerpt = "너의 이름을 부르면 밤하늘이 열려",
                    translatedExcerpt = "",
                    emotionTag = "여운",
                    interpretation = "두 번째 후렴은 148초 시점에 매칭되어야 함",
                ),
            ),
            expressionCards = listOf(
                ExpressionNoteCard(
                    expression = "밤하늘이 열려 (하늘이 펼쳐짐)",
                    reading = "",
                    literalMeaning = "밤하늘이 열린다",
                    nuance = "해방감의 은유",
                ),
                ExpressionNoteCard(
                    expression = "모든 시간이 멈춰버린 듯한 순간",
                    reading = "",
                    literalMeaning = "시간 정지",
                    nuance = "몰입감 극대화",
                ),
            ),
        )

        val timeline = LyricSectionTimelineMatcher.match(analysis, lyrics, songDurationMs = 200_000L)
        assertTrue(timeline.hasSyncedLyrics)
        assertEquals(4, timeline.sections.size)

        // 반복 후렴이 순차적으로 50초 -> 148초로 구분 매칭되어야 함
        assertEquals(10_000L, timeline.sections[0].startMs)
        assertEquals(50_000L, timeline.sections[0].endMs)
        assertEquals(50_000L, timeline.sections[1].startMs)
        assertEquals(118_000L, timeline.sections[2].startMs)
        assertEquals(148_000L, timeline.sections[3].startMs)
        assertEquals(200_000L, timeline.sections[3].endMs)

        // 감정 곡선 X축이 균등(0, 0.33, 0.66, 1.0)이 아닌 실측 비율(0.05, 0.25, 0.59, 0.74)로 배치되어야 함
        assertEquals(4, timeline.emotionNodes.size)
        assertEquals(0.05f, timeline.emotionNodes[0].fractionX, 0.02f)
        assertEquals(0.25f, timeline.emotionNodes[1].fractionX, 0.02f)
        assertEquals(0.59f, timeline.emotionNodes[2].fractionX, 0.02f)
        assertEquals(0.74f, timeline.emotionNodes[3].fractionX, 0.02f)

        // 핵심 표현 카드 시점 매칭 검증
        assertEquals(50_000L, timeline.expressionTimesMs[0])
        assertEquals(118_000L, timeline.expressionTimesMs[1])

        // 활성 구간 및 진행률 검증
        assertEquals(1, LyricSectionTimelineMatcher.activeSectionForPosition(timeline.sections, 84_000L))
        assertEquals(0.5f, LyricSectionTimelineMatcher.sectionProgress(timeline.sections[1], 84_000L), 0.02f)
        assertEquals("01:08", LyricSectionTimelineMatcher.formatAnalysisTime(68_000L))
    }

    @Test
    fun timelineMatcher_fallsBackToEvenSpacingWhenUnsynced() {
        val unsynced = listOf(
            LyricLine(timeMs = 0L, text = "First line"),
            LyricLine(timeMs = 0L, text = "Second line"),
        )
        val analysis = SongAnalysisResult(
            oneLineSummary = "unsynced test",
            moodKeywords = emptyList(),
            backgroundAndTheme = "",
            sections = emptyList(),
            emotionArc = listOf(
                EmotionArcPoint("기", "calm", 1),
                EmotionArcPoint("승", "rising", 3),
                EmotionArcPoint("전", "peak", 5),
                EmotionArcPoint("결", "soft", 2),
            ),
        )
        val timeline = LyricSectionTimelineMatcher.match(analysis, unsynced, songDurationMs = 180_000L)
        assertFalse(timeline.hasSyncedLyrics)
        assertEquals(0.0f, timeline.emotionNodes[0].fractionX, 0.001f)
        assertEquals(1f / 3f, timeline.emotionNodes[1].fractionX, 0.001f)
        assertEquals(2f / 3f, timeline.emotionNodes[2].fractionX, 0.001f)
        assertEquals(1.0f, timeline.emotionNodes[3].fractionX, 0.001f)
    }

    @Test
    fun monotoneCubicBezier_staysWithinBoundsWithoutOvershoot() {
        val xs = floatArrayOf(10f, 90f, 210f, 300f)
        val ys = floatArrayOf(80f, 80f, 15f, 80f) // 급격한 평탄→클라이맥스→하강 패턴
        val minY = 15f
        val maxY = 80f

        val segments = LyricSectionTimelineMatcher.computeMonotoneCubicSegments(xs, ys, minY, maxY)
        assertEquals(3, segments.size)

        // 곡선 전체 샘플링 시 오버슈트나 클리핑이 전혀 없어야 함
        var x = 10f
        while (x <= 300f) {
            val y = LyricSectionTimelineMatcher.evaluateCurveYAtX(segments, x)
            assertTrue("y=$y out of [$minY, $maxY] at x=$x", y in (minY - 0.01f)..(maxY + 0.01f))
            x += 2f
        }
        // 노드 통과 정확도 확인
        for (i in xs.indices) {
            val evaluated = LyricSectionTimelineMatcher.evaluateCurveYAtX(segments, xs[i])
            assertNotNull(evaluated)
            assertEquals(ys[i], evaluated, 0.5f)
        }
    }
}
