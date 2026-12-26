# QuotaDeck

[简体中文](README.md) | [English](README.en.md)

A **pure on-device (no relay server, zero background polling)** native Android application for monitoring AI coding tools, LLM API platforms, and cloud provider **account balances** and **subscription quota windows** in one unified dashboard.

> Detailed requirements & multi-phase architecture: [docs/requirements-and-architecture.md](docs/requirements-and-architecture.md)

## Security & Anti-Risk Principles

- **100% On-Device Encrypted Vault**: All API keys, cloud AK/SK credentials, OAuth tokens, and Cookie snapshots are encrypted locally via **Google Tink (`AES256-GCM`)** backed by **Android Keystore** with per-account Associated Data binding.
- **No Cloud Backup / No Credential Export**: `android:allowBackup="false"` and `data_extraction_rules.xml` exclude all local storage. Export is restricted solely to custom JS scripts (Phase 3) with zero credential data.
- **Zero Background Polling**: No WorkManager or periodic background timers exist anywhere in the app. Quotas are fetched strictly on manual pull-to-refresh, single-card refresh, or widget tap-to-refresh to avoid `429` throttling and desktop session kick-outs.

## Phased Roadmap

- **Phase 1 (Completed MVP)**:
  - Multi-account management per platform (custom alias, optional custom Base URL, pre-save **Test & Preview**)
  - Built-in providers: **DeepSeek** (`/user/balance` multi-currency balance + granted/topped-up breakdown), **OpenCode Go** (`/zen/go/v1/usage` 5h/weekly/monthly windows + reset countdown)
  - Material 3 UI with Android 12+ Dynamic Color, Light/Dark mode, and Simplified Chinese / English localization
  - Flat dashboard cards with platform filter, manual/platform/recent sorting, manual reorder, and Room offline cache
- **Phase 2 (In Progress)**:
  - Lightweight zero-SDK HMAC-SHA256 signers: **Alibaba Bailian** (`ACS3-HMAC-SHA256` V3), **Volcengine Ark** (V4)
  - **Google Antigravity** on-demand cloud OAuth refresh & per-model quota parsing
  - Per-account Cookie snapshot isolation + `Mutex`-serialized WebView module: **OpenCode Zen**, **OpenAI Codex Subscription** (hidden WebView bypassing Cloudflare 403), **SiliconFlow** (JS extraction + in-app console fallback)
- **Phase 3 (Planned)**:
  - Embedded **QuickJS** declarative JS script engine (CC Switch `({ request, extractor })` compatible) + Test Sandbox + script-only import/export
  - **Jetpack Glance** home screen widgets (2×2 & 4×2, 1–4 pinned accounts, manual tap-to-refresh)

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

Signing keystores and passwords are strictly excluded via `.gitignore`. Provide them locally via `keystore.properties` in the project root or environment variables (`RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`):

```properties
storeFile=release.keystore
storePassword=...
keyAlias=quotadeck
keyPassword=...
```
