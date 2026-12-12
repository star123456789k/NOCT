<div align="center">

# Prism (Custom Fork)

**Your music, refracted — enhanced with Prism Synth, Cut Crystal Liquid Glass, AI Lyrics Analysis, and Studio Audio Tools.**<br>
An independent Android YouTube Music client forked from [Yigder/Prism](https://github.com/Yigder/Prism), licensed under **GPL-3.0-or-later**.

![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3ddc84?logo=android&logoColor=white)
[![License: GPL-3.0-or-later](https://img.shields.io/badge/license-GPL--3.0--or--later-blue)](LICENSE)
[![Upstream: Yigder/Prism](https://img.shields.io/badge/upstream-Yigder%2FPrism-7c4dff)](https://github.com/Yigder/Prism)

</div>

> [!NOTE]
> This project is a community fork of **[Yigder/Prism](https://github.com/Yigder/Prism)**. It is an independent, unofficial app and is not affiliated with, endorsed by, or connected to Google, YouTube, or YouTube Music.

## What's New in This Fork

In addition to everything in upstream Prism (word-by-word lyrics, offline downloads, Sing vocal removal, Replay & Rewind, DJ mode, Listen Together), this fork adds:

### Visual Craft, Prism Synth & Liquid Glass UI
- **Prism Synth Theme**: High-contrast obsidian optical theme with refined chromatic rim accents, subtle 2.5D tilted cover gloss, accent-synchronized visualizers, and unified single-layer backdrops across artist, album, and playlist pages.
- **Cut Crystal & Liquid Glass**: Flexible glass material controls — switch between **Off** (completely clean, haze-free surfaces), **Crystal Tone**, and **Liquid Glass** with tuned transparency across the floating navigation bar, card-style mini player, mini lyrics pill, and player controls.
- **Audio-Reactive Visualizer & 60 Automatic Mood Effects**: Accent-adaptive Melody, Classic Melody, and Bass visualizers paired with 60 AI- and keyword-matched dynamic mood backdrops (rain, cherry blossom, aurora, neon city, ocean, starry night, etc.) with soft center attenuation for readability.
- **Dynamic Island Floating Lyrics & Edge Mood Ring**: System-wide floating capsule overlay with punch-hole/notch connection support, synced original + translated lines, audio-reactive border glow, and an optional screen-edge mood ring mode.
- **Aesthetic Graphic Cover Studio**: Create bespoke playlist covers locally using 12 graphic templates, 14 curated color palettes, and custom typography styles.
- **Dual App & Notification Identity**: Switch app name and launcher icon between **Prism** and **YT Music**, paired with crisp official-style notification icons.

### AI-Powered Lyrics, Translation, Reports & Comments (BYOK)
- **AI Deep Lyrics Analysis**: Unified section-driven Cubic Bezier emotion arc synced to real playback timestamps, live-following section cards, one-tap timestamp jumps, separated native/phonetic pronunciation + nuance cards, and shareable PNG image cards.
- **AI Lyrics & Title Translation + Playlist Preprocessing**: Bring-your-own-key support for **Google Gemini** and **OpenAI-compatible** endpoints (API keys are encrypted at rest via Android Keystore AES-256-GCM), smart batched title/lyrics translation with Japanese kanji locale rendering (`ja` Han unification fix), one-tap literary refinement, and background playlist pre-translation.
- **AI Replay Reports**: Turn your on-device listening history and Replay stats into an AI-generated taste profile and listening persona card ready to export and share.
- **YouTube Embedded Captions**: Automatically imports official timed video subtitles as synced karaoke lyrics and translates them seamlessly.
- **Docked YouTube Comments, Batch Translate & AI Summary**: Cleanly docked comment drawer that never overlaps playback progress or controls, featuring Top/Newest sorting, one-tap translate-all, and AI summaries of top-liked reactions.

### Audio, Sync, Playback, Charts & Network Enhancements
- **Audio Sync Calibration & Bluetooth Presets**: Fine-tune lyrics, haptics, and audio sync using a 120 BPM tap-calibration guide and per-device Bluetooth latency offset presets.
- **5ms Lookahead True-Peak Limiter Loudness Normalization**: Smoothly normalizes quiet and loud tracks without clipping distortion, accurately handling YouTube loudness metadata.
- **Subwoofer Bass Haptics**: Real-time low-frequency audio haptic feedback with automatic Bluetooth A2DP/BLE audio latency compensation.
- **DRC Bypass**: Optionally deprioritizes dynamic-range-compressed (`drc=1`) streams in favor of full-dynamic-range audio tracks.
- **SponsorBlock Integration**: Automatically skips non-music segments (intros, outros, sponsor reads, intermissions) in music videos.
- **Apple Music Charts with Scored YTM Matching**: Browse real-time Apple Music country charts with scored YouTube Music candidate matching (prioritizing official/Topic tracks and filtering out covers, karaoke, and live variants).
- **Built-in Browse/Search Proxy**: Configure a custom HTTP/SOCKS proxy exclusively for YouTube Music browsing and search while keeping audio streaming direct, complete with a built-in connection test.
- **Full English & Korean Localization**: Complete bilingual UI coverage across every upstream and custom feature, updating dynamically with the selected app language.

## Privacy & Security

- No analytics, ads, or third-party telemetry servers.
- Listening history, playlists, settings, and caches stay on your device.
- Optional AI features communicate directly with the user-configured provider (Gemini / OpenAI-compatible). Your API key is stored locally and encrypted with **Android Keystore (AES-256-GCM)**.

## Upstream Credits & License

This fork is built upon **[Yigder/Prism](https://github.com/Yigder/Prism)** and inherits its open-source dependencies and credits (including NewPipe Extractor, Haze, Coil, Media3 ExoPlayer, AutoEq, LRCLIB, Better Lyrics, and more — full list in *Settings → Backup & about → Open-source licenses*).

Copyright (C) 2026 Yigder and fork contributors.

This program is free software: you can redistribute it and/or modify it under the terms of the **[GNU General Public License v3.0 or later](LICENSE)** as published by the Free Software Foundation. It is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY.
