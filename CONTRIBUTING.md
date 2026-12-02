# Contributing to dumpYard

## Development workflow
1. Java 11+ (or Android Studio JBR) and Android SDK (`compileSdk = 37`, `minSdk = 29`).
2. Run JVM tests: `./gradlew testDebugUnitTest`
3. Build debug APK: `./gradlew assembleDebug`
4. Run instrumentation tests on connected emulator/device: `./gradlew connectedDebugAndroidTest`

## Ground rules
- Keep secrets strictly out of logs, backups, exports, and crash reports.
- Keep Gemini prompt instructions (`app/src/main/assets/gemini_prompt.txt`) and category defaults (`app/src/main/assets/default_categories.json`) externalized.
- Add unit tests for parsing, search ranking, validation, backup serialization, and AI response parsing.
