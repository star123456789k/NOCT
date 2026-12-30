package com.prism.music.ui.theme.obsidian

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString

/**
 * NOCT v2.1 Whitelist-Based Title Cleaner (§3.2).
 *
 * Visually attenuates noisy YouTube metadata appendages (`(...)`, `[...]`, `| ...`) to
 * [ObsidianColors.TextMetaOnL0] (`#868692`) **only** when their interior contains an explicit
 * auxiliary tag from [TAG_WHITELIST_REGEX].
 *
 * Genuine artistic parentheticals such as `404 (New Era)` or `연애의 조건 (LOVE OPTION)` are left
 * untouched at full primary luminance so original song titles are never damaged.
 */
object ObsidianTitleCleaner {
    /**
     * Whitelist tags per NOCT Design Specification v2.1 §3.2:
     * `Official`, `MV`, `M/V`, `Live`, `직캠`, `4K`, `60fps`, `Lyrics`, `Audio`,
     * `feat.`, `ft.`, `Prod.`, `Ver.`, `Cover`, `Remaster`, `Teaser`, `Shorts`, `가사`, `무대`.
     */
    private val TAG_WHITELIST_REGEX = Regex(
        pattern = "(?:\\b(?:official|m/v|mv|live|4k|60fps|lyrics?|audio|feat\\.?|ft\\.?|prod\\.?|ver\\.?|version|cover|remaster(?:ed)?|teaser|shorts)\\b|직캠|가사|무대)",
        options = setOf(RegexOption.IGNORE_CASE),
    )

    private val SEGMENT_REGEX = Regex(
        pattern = "\\([^()]*\\)|\\[[^\\[\\]]*\\]|【[^【】]*】|（[^（）]*）|\\|[^|]*$",
    )

    /** Returns the character ranges within [title] that should be dimmed to `#868692`. */
    fun dimmedTagRanges(title: String): List<IntRange> {
        if (title.isBlank()) return emptyList()
        val result = ArrayList<IntRange>(2)
        for (match in SEGMENT_REGEX.findAll(title)) {
            val raw = match.value
            val inner = when {
                (raw.startsWith('(') && raw.endsWith(')')) ||
                    (raw.startsWith('[') && raw.endsWith(']')) ||
                    (raw.startsWith('【') && raw.endsWith('】')) ||
                    (raw.startsWith('（') && raw.endsWith('）')) -> raw.substring(1, raw.length - 1)
                raw.startsWith('|') -> raw.substring(1)
                else -> raw
            }
            if (TAG_WHITELIST_REGEX.containsMatchIn(inner)) {
                result.add(match.range)
            }
        }
        return result
    }

    /**
     * Styles [title] as an [AnnotatedString], keeping the core title at [primaryColor] and
     * attenuating whitelisted tag segments (`(...)`, `[...]`, `| ...`) to [dimColor] (`#868692`).
     */
    fun format(
        title: String,
        primaryColor: Color = ObsidianColors.TextPrimary,
        dimColor: Color = ObsidianColors.TextMetaOnL0,
    ): AnnotatedString {
        val ranges = dimmedTagRanges(title)
        if (ranges.isEmpty()) {
            return AnnotatedString(title)
        }
        return buildAnnotatedString {
            append(title)
            addStyle(SpanStyle(color = primaryColor), 0, title.length)
            for (r in ranges) {
                addStyle(SpanStyle(color = dimColor), r.first, (r.last + 1).coerceAtMost(title.length))
            }
        }
    }
}
