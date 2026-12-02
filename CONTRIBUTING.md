# Contributing to dumpYard

## Development workflow
1. Java 21 (or Android Studio JBR) and Android SDK (`compileSdk = 37`, `minSdk = 29`).
2. Run JVM unit tests: `./gradlew testDebugUnitTest`
3. Run lint & build debug APK: `./gradlew lintDebug assembleDebug`
4. Run instrumentation tests on connected emulator/device: `./gradlew connectedDebugAndroidTest`

## Ground rules
- Code in this repository is licensed under GPLv3 (see [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)).
- Keep secrets strictly out of logs, backups, exports, and crash reports.
- Never drop user tables on database upgrades; keep exported Room schemas in `app/schemas/` and add migration tests for every version bump.
- Add unit tests for parsing, search ranking, validation, backup serialization, and AI response parsing.
