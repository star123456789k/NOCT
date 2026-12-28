<div align="center">

<img src="design/nocturne-eclipse-banner.svg" alt="NOCT — Nocturne Eclipse" width="100%" />

<br />

**Cinematic Obsidian Hi-Fi Music Client — crafted with Smoked Optical Glass, the Nocturne Eclipse mark, AI Lyrics Analysis, and Studio Audio Tools.**<br>
An independent Android YouTube Music client built upon **[Yigder/Prism](https://github.com/Yigder/Prism)**, licensed under **GPL-3.0-or-later**.

[![Latest Release](https://img.shields.io/github/v/release/star123456789k/NOCT?label=release&color=1e1e24&labelColor=09090b)](https://github.com/star123456789k/NOCT/releases/latest)
[![Build & Release APK](https://github.com/star123456789k/NOCT/actions/workflows/build.yml/badge.svg)](https://github.com/star123456789k/NOCT/actions/workflows/build.yml)
![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3ddc84?logo=android&logoColor=white&labelColor=09090b)
[![License: GPL-3.0-or-later](https://img.shields.io/badge/license-GPL--3.0--or--later-829ab8?labelColor=09090b)](LICENSE)
[![Upstream: Yigder/Prism](https://img.shields.io/badge/upstream-Yigder%2FPrism-282830?labelColor=09090b)](https://github.com/Yigder/Prism)

</div>

> [!NOTE]
> NOCT is an independent fork based on **[Yigder/Prism](https://github.com/Yigder/Prism)**. It is an unofficial app and is not affiliated with, endorsed by, or connected to Google, YouTube, or YouTube Music.

## Download & In-App Updates

- **Latest APK**: Download the latest signed release from **[GitHub Releases](https://github.com/star123456789k/NOCT/releases/latest)**.
- **Seamless Overwrite Updates**: NOCT automatically checks for new releases and offers in-app updates from Home and *Settings → Backup & about* while preserving your data.
- **One-File Backup & Restore**: Export and restore settings, playlists, local history, and translation/mood caches directly from *Welcome* or *Settings → Backup & about*.

<details>
<summary><strong>한국어 주요 특징 요약 (Korean Overview)</strong></summary>

- **시네마틱 옵시디언 & 「Nocturne Eclipse」 브랜드 마크**: 고정 옵시디언 캔버스(`#09090B`–`#282830`), `#EFEFF4` 94% 주 텍스트 / `#868692` 보조 메타데이터 / 순백 `#FFFFFF` 핵심 앵커, 시맨틱 마이크로 LED(`#D65A5A`·`#D49A5A`)와 정밀 Boolean Subtract 초승달 광학 링을 런처·스플래시·알림바·시작 화면·정보 화면 전역에 통일 적용했습니다.
- **타이포그래피 & 4단계 햅틱**: 한·일·영 혼용 완성도를 높인 **Pretendard JP**, 고정폭 **Geist Mono**(`tnum`), `32.sp` 이상 전용 **Instrument Serif** 위계와 **Gallery(28–32dp) / Instrument(56–60dp)** 공간 밀도 이원화, 4단계 `NoctHaptics`(재생 타격·스크러버 다이얼·가사 탭·재생목록 확인 2단 틱)를 지원합니다.
- **절제된 5종 추상 광학 대기 & 60종 보관함 무드 큐레이션**: 플레이어 이펙트는 기본 꺼짐(OFF)이며 5종 추상 광학 대기(`빗결`·`설경 보케`·`별빛 성단`·`유리창 물방울`·`실크 오로라`, 최대 알파 `0.25f` 이하)만 선별 제공합니다. 기존 60종 AI 무드 분류는 자동 매칭과 보관함 **`분위기별 모음`** 큐레이션 자산으로 100% 보존됩니다.
- **옵티컬 필 & 시네마 HUD 플로팅 가사**: Android 12+ 크로스윈도우 블러가 꺼질 때 즉시 아노다이징 옵시디언 폴백으로 전환되며, 펀치홀 상단 자석 도킹, 1탭 미니 HUD / 길게 눌러 앱 열기, 알림바 원탭 즉시 토글을 지원합니다.
- **BYOK AI 가사·곡명 번역·곡 해석 & 스튜디오 오디오**: Gemini / OpenAI 연동(키스토어 AES-256-GCM 암호화), 5ms Lookahead True-Peak 음량 평준화, 서브우퍼 저음 햅틱, SponsorBlock, Apple Music / YouTube Music 차트 정밀 매칭, 9단계 직접 체험 첫걸음 가이드를 제공합니다.

</details>

## What's New in NOCT v2.0

In addition to upstream Prism features (word-by-word lyrics, offline downloads, Replay & Rewind, DJ mode, Listen Together), NOCT v2.0 introduces:

### Design Constitution v2.0, Brand Identity & Signature Motion
- **Cinematic Obsidian & Smoked Optical Glass**: OLED-safe tiered dark surfaces (`#09090B` canvas through `#282830` popover), `#EFEFF4` (94% off-white) primary copy paired with `#868692` readable metadata and pure `#FFFFFF` focal anchors, and vacuum-tube **Semantic Micro-LED** tokens (`#D65A5A` error/delete, `#D49A5A` warning/offline).
- **OLED & Fragmentation Safeguards**: Background-isolated `0.8–1.2%` film grain baked solely behind Level 0 / AGSL backlight layers, DPI-snapped `0.75dp` elliptical top-center catchlights, Hue-aware neon desaturation (`75°–150°`), and selective inner hairline finishing for ultra-bright album art (`L > 0.80`) without dimming original pixels.
- **Hybrid Typography & Dual Density**: Local bundled **Pretendard JP** (unified Korean/Japanese/Latin glyph quality), **Geist Mono** (`tnum` tabular numerals for timestamps, DAC telemetry, and version/chart badges), and **Instrument Serif** locked strictly to `≥ 32sp` hero numerals — paired with Gallery (`28–32dp`) and Instrument (`56–60dp`) spatial densities.
- **「Nocturne Eclipse」 Brand Identity**: Exact Boolean Subtract (`evenOdd`) crescent optical ring (`R` minus `0.90R` shifted `+0.07R, +0.07R`, `#060608` eclipse core, 45° `#FFFFFF → 12%` gradient — zero center dot, zero radial blur) unified across the adaptive icon, Android 13+ monochrome icon, status-bar notification icon, 0.4s non-blocking launch splash, Welcome screen, and About header.
- **120fps Motion & 4-Tier `NoctHaptics`**: Continuous Mini Player ↔ Full Player `CoverFlight` morphing, ghost-free sequential tab transitions, Play/Pause weight & standby backlight dimming, 9-step interactive First Steps & Guide tours, and `VibrationEffect.Composition` 4-tier haptics (heavy play/pause thud, debounced scrubber dial tick, soft lyric tap, and double-pulse playlist-add confirmation).
- **Restrained Optical Atmospheres & 60-Mood Library Curation**: Player atmospheres default to **OFF** and compress into **5 curated abstract optical scenes** (*Rain Streak*, *Soft Snow DOF*, *Stardust Veil*, *Glass Raindrop*, *Silk Aurora*) capped at `≤ 25%` peak alpha with instant 700ms cross-dissolve auto-matching on track changes. The full **60-mood AI classification engine** remains preserved exclusively inside *Library → Mood Collections*.
- **Optical Pill & Cinema HUD Floating Lyrics**: System-wide floating overlay featuring real-time Android 12+ `isCrossWindowBlurEnabled` smoked Obsidian fallback, camera cutout/punch-hole top docking, 1-tap mini HUD / long-press open app, touch-through lock, instant notification-bar toggling, and synced original + translated lines.
- **Aesthetic Graphic Cover Studio**: Create bespoke playlist covers locally using 12 graphic templates, 14 curated color palettes, 3 typography presets (`Grotesk`, `Editorial Serif`, `Technical Mono`), and split thumbnail/hero rendering (`CoverSpec`).
- **Dual App & Notification Identity**: Switch app name and launcher icon between **NOCT** (*Nocturne Eclipse*, signature default) and **YT Music** (optional legacy preset), paired with crisp monochrome status-bar notification icons.

### AI-Powered Lyrics, Translation, Reports & Comments (BYOK)
- **AI Deep Lyrics Analysis**: Unified section-driven Cubic Bezier emotion arc synced to real playback timestamps, live-following section cards, one-tap timestamp jumps, separated native/phonetic pronunciation + nuance cards, and shareable PNG image cards.
- **AI Lyrics & Title Translation + Playlist Preprocessing**: Bring-your-own-key support for **Google Gemini** and **OpenAI-compatible** endpoints (API keys encrypted at rest via Android Keystore AES-256-GCM), smart batched title/lyrics translation with crisp Japanese kanji rendering, one-tap literary refinement, and background playlist pre-translation.
- **AI Replay Reports**: Turn on-device listening history and Replay stats into an AI-generated taste profile and listening persona card styled in muted Titanium Moonlight slate blue (`#829AB8`), ready to export and share.
- **YouTube Embedded Captions**: Automatically imports official timed video subtitles as synced karaoke lyrics and translates them seamlessly.
- **Docked YouTube Comments, Batch Translate & AI Summary**: Cleanly docked comment sheet (`24–28dp` top curve, borderless drag handle, monochrome default avatars) that never overlaps playback controls, featuring Top/Newest sorting, one-tap translate-all, and AI summaries of top-liked reactions.

### Audio, Sync, Playback, Charts & Network Enhancements
- **Audio Sync Calibration & Bluetooth Presets**: Fine-tune lyrics, haptics, and audio sync using a 120 BPM tap-calibration guide and per-device Bluetooth latency offset presets.
- **5ms Lookahead True-Peak Limiter Loudness Normalization**: Smoothly normalizes quiet and loud tracks without clipping distortion (including `-11` / `-14` / `-16` / `-23` LUFS targets), accurately handling YouTube loudness metadata.
- **Subwoofer Bass Haptics**: Real-time low-frequency audio haptic feedback with automatic Bluetooth A2DP/BLE audio latency compensation.
- **DRC Bypass & SponsorBlock**: Optionally deprioritizes dynamic-range-compressed (`drc=1`) streams and automatically skips non-music segments in music videos.
- **Portrait & Fullscreen MV Polish**: Portrait 16:9 MV overlays auto-hide after 3 seconds of inactivity; fullscreen MV lowers subtitles cleanly over a `0.45` cinema scrim with crisp drop shadows.
- **Apple Music Charts with Scored YTM Matching**: Browse real-time Apple Music country charts with scored YouTube Music candidate matching (prioritizing official/Topic tracks and filtering out covers, karaoke, and live variants).
- **Built-in Browse/Search Proxy**: Configure a custom HTTP/SOCKS proxy exclusively for YouTube Music browsing and search while keeping audio streaming direct, complete with a built-in connection test.
- **Full English & Korean Localization**: Complete bilingual UI coverage across every upstream and custom feature, updating dynamically with the selected app language.

## Privacy & Security

- No analytics, ads, or third-party telemetry servers.
- Listening history, playlists, settings, and caches stay on your device.
- Optional AI features communicate directly with the user-configured provider (Gemini / OpenAI-compatible). Your API key is stored locally and encrypted with **Android Keystore (AES-256-GCM)**.

## Upstream Credits & License

This fork is built upon **[Yigder/Prism](https://github.com/Yigder/Prism)** and inherits its open-source dependencies and credits (including NewPipe Extractor, Haze, Coil, Media3 ExoPlayer, AutoEq, LRCLIB, Better Lyrics, Pretendard JP, Geist Mono, Instrument Serif, and more — full list in *Settings → Backup & about → Open-source licenses*).

Copyright (C) 2026 Yigder and fork contributors.

This program is free software: you can redistribute it and/or modify it under the terms of the **[GNU General Public License v3.0 or later](LICENSE)** as published by the Free Software Foundation. It is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY.
