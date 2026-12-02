# Changelog

## 1.0
- **Core storage & encryption:** Android Keystore AES-256-GCM key/cookies vault, first-run Gemini key verification, configurable Gemini model, Keystore backup exclusions, Room v5 storage with indexed timestamps/statuses and FTS4 (`unicode61`) full-text search.
- **Sharing & download queue:** Android Share target & Direct Share shortcut (`Save to dumpYard`), canonical URL deduplication, `youtubedl-android` temporary audio+video download for Instagram Reels, direct URL ingestion for YouTube Shorts/videos, in-app `yt-dlp` updater, secondary-account cookies fallback.
- **Gemini extraction & RAG:** Structured extraction of `title`, `summary`, `mentioned_items`, and `tags` (with existing-tag reuse), `gemini-embedding-001` dense vectors, Reciprocal Rank Fusion search, cited natural-language Ask AI with offline keyword fallback.
- **Management & backup:** Clip editing, single-tap re-analyze, tag rename/merge/delete manager, delete with full-row Undo, `.zip` backup export/import (excluding keys/cookies), scrubbed diagnostics viewer.
