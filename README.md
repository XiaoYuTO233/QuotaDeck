# QuotaDeck

A pure on-device Android application (no relay server, zero background polling) for monitoring AI API balances and subscription quota windows in one unified dashboard.

> Detailed requirements & multi-phase architecture: [docs/requirements-and-architecture.md](docs/requirements-and-architecture.md)

## Security & Anti-Risk Principles

- **100% On-Device Encrypted Vault**: All API keys and session credentials are encrypted locally via **Google Tink (`AES256-GCM`)** backed by **Android Keystore** with per-account Associated Data binding.
- **No Cloud Backup / No Credential Export**: `android:allowBackup="false"` and `data_extraction_rules.xml` exclude all local storage. Export is restricted solely to custom JS scripts (Phase 3) with zero credential data.
- **Zero Background Polling**: No WorkManager or periodic background timers exist. Quotas are fetched strictly on manual pull-to-refresh, single-card refresh, or widget tap-to-refresh.

## Phased Roadmap

- **Phase 1 (Current MVP)**:
  - Multi-account management (per-account alias, optional custom Base URL, pre-save **Test & Preview**)
  - Native providers: **DeepSeek** (`/user/balance`), **OpenCode Go** (`/zen/go/v1/usage` 5h/weekly/monthly windows)
  - Material 3 UI with Dynamic Color, Light/Dark mode, Simplified Chinese & English bilingual support
  - Flat dashboard cards with platform filter, manual/platform/recent sorting, and Room offline cache
- **Phase 2 (Planned)**:
  - Lightweight HMAC-SHA256 signers: **Alibaba Bailian** (V3), **Volcengine Ark** (V4)
  - **Google Antigravity** cloud OAuth refresh provider
  - Per-account Cookie snapshot isolation + Mutex-serialized WebView module: **OpenCode Zen**, **OpenAI Codex**, **SiliconFlow** (with console web fallback)
- **Phase 3 (Planned)**:
  - Embedded **QuickJS** declarative JS script engine (CC Switch `({ request, extractor })` compatible) + Test Sandbox + script-only import/export
  - **Jetpack Glance** home screen widgets (2×2 & 4×2, 1–4 pinned accounts, manual tap refresh)

## Build & Test

```bash
# Run JVM unit tests
./gradlew testDebugUnitTest

# Assemble Debug APK
./gradlew assembleDebug

# Run Android Lint
./gradlew lintDebug
```

## Release Signing

Signing keystores and passwords are strictly excluded via `.gitignore`. Provide them locally via `keystore.properties` (root directory) or environment variables (`RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`):

```properties
storeFile=release.keystore
storePassword=...
keyAlias=quotadeck
keyPassword=...
```
