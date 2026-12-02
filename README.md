# dumpYard

Local-first Android app for saving public Instagram Reels, YouTube Shorts, and YouTube videos, extracting structured knowledge with your own Google Gemini API key, and searching or chatting with everything you saved on-device.

## Three-step setup

1. **Install the APK** (or build with `./gradlew assembleDebug`) on Android 10+ (API 29+).
2. **Get a free Gemini API key** at [Google AI Studio](https://aistudio.google.com/apikey) and paste it on the first-run screen (stored in Android Keystore via encrypted storage, never exported or logged).
3. **Share or paste links** using Android's `Save to dumpYard` share target or the `+` button on Home.

## How links are processed

- **YouTube Shorts & Videos:** Sent directly to Gemini by URL (falls back to temporary download only if direct URL inspection fails).
- **Instagram Reels:** Temporarily downloaded on-device with audio via `youtubedl-android` (`yt-dlp` + FFmpeg), uploaded via the Gemini Files API, analyzed strictly from video visuals and spoken audio, indexed into Room FTS4 + Gemini embeddings, and deleted immediately in `finally`.
- **Saved per item:** Strictly the canonical `sourceUrl`, Gemini-extracted `title`, `summary` (description), `mentioned_items`, and `tags` (reusing existing user tags first). Captions, uploaders, hashtags, and local video files are not kept.

## Features

- **Resilient Queue:** Sequential WorkManager foreground service (`dataSync`), startup recovery of interrupted jobs, 429/503 exponential backoff + scheduled quota retries, Wi-Fi-only toggle, low-battery pause toggle, and an opt-in/opt-out weekly `yt-dlp` auto-update toggle (default ON; downloads updated extractor releases without upstream updater signature verification — see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)).
- **Hybrid Search & Ask AI (RAG):** Live inline keyword + Room FTS4 + Gemini cosine-similarity rank fusion (`gemini-embedding-001`), plus cited natural-language chat over your top retrieved clips (with offline keyword fallback).
- **Library Management:** Tag chip filtering on Home, tag rename/merge/delete tools in Settings, clip editing, single-tap re-analyze, and delete with Undo.
- **Portable Backup & Privacy:** Full library `.zip` export/import (clips, summaries, tags, mentioned items, and search vectors; API key and cookies excluded), scrubbed diagnostics report viewer, and zero third-party analytics. Your library is included in Android's encrypted device backup; your API key and cookies are not.

## Known limitations & troubleshooting

- **Android only** (`minSdk = 29`).
- **Public content only:** Instagram frequently rate-limits or challenges anonymous requests from mobile/ISP networks (`Requested content is not available`). If public downloads keep requesting login, you can update `yt-dlp` inside **Settings -> yt-dlp engine**, wait between bursts, or supply Netscape `cookies.txt` from a **secondary account** under Settings.
- **Distribution:** Built for direct release APKs / F-Droid rather than Google Play due to downloader policy restrictions.

## License & third-party notices

GNU General Public License v3.0 (GPLv3) — see [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) (`yt-dlp` Unlicense, `youtubedl-android` GPLv3, AndroidX / Jetpack Compose / Room / WorkManager / Koin Apache-2.0).
