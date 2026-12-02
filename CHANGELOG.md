# Changelog

## 1.0
- **Phase 1:** Encrypted Android Keystore key vault, first-run Gemini key verification, model configuration, backup exclusions.
- **Phase 2:** Android Share target (`Save to dumpYard`), canonical URL deduplication, `youtubedl-android` temporary audio+video download pipeline, in-app `yt-dlp` updater, secondary-account cookies fallback.
- **Phase 3:** Direct YouTube Gemini URL ingestion & Files API uploads, editable prompt asset (`gemini_prompt.txt`), richer schema, existing-tag reuse, URL validation, 429/503 exponential backoff, 1x JSON repair retry.
- **Phase 4:** Foreground WorkManager service (`dataSync`) with progress/batch notifications, crash/reboot recovery of active queue jobs, scheduled quota retries, Wi-Fi-only and low-battery preferences, retry-all failed action.
- **Phase 5:** Room FTS4 (`unicode61`) + Gemini embeddings (`gemini-embedding-001`) + Reciprocal Rank Fusion search, multi-axis filters (`Favorites`, `To try`, platform, tags, sort), Gemini RAG Ask AI with offline fallback.
- **Phase 6:** Inline clip note editor, single-tap re-analyze, favorite star & checkable action items, custom category manager, tag rename/merge/delete manager.
- **Phase 7:** Key-free `.zip` library export/import, scrubbed diagnostics report copy/clear, first-run Gemini & public-content privacy notice, open-source documentation.
