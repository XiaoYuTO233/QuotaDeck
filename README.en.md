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
- **Phase 2 (Completed)**:
  - Lightweight zero-SDK HMAC-SHA256 signers: **Alibaba Bailian** (`ACS3-HMAC-SHA256` V3), **Volcengine Ark** (V4), plus mobile-friendly isolated WebView billing console login and 1-tap clipboard AK/SK parsing
  - **Google Antigravity** browser-based loopback OAuth PKCE flow, desktop OAuth JSON clipboard import, and per-model quota parsing
  - Per-account Cookie snapshot isolation + `Mutex`-serialized WebView module: **OpenCode Zen**, **OpenAI Codex Subscription** (two-step hidden WebView session token + usage fetch bypassing Cloudflare 403), **SiliconFlow** (JS extraction + in-app console fallback)
- **Phase 3 (Completed)**:
  - Embedded **QuickJS** declarative JS script engine (CC Switch `({ request, extractor })` compatible with `{{apiKey}}`/`{{baseUrl}}`/`{{accessToken}}`/`{{userId}}` placeholders) + live Test Sandbox + starter templates + script-only JSON import/export (zero credentials)
  - **Jetpack Glance** home screen widgets (responsive 2×2 & 4×2 layouts, 1–4 pinned accounts via configuration activity, manual tap-to-refresh, `updatePeriodMillis="0"` zero background polling)

## Experimental Antigravity sign-in

In **Add account → Google Antigravity**, enter the OAuth client ID and select **Sign in with an isolated tab (experimental)**. The browser must advertise support through the official API. Chrome can report support starting at 137.0.7141.0. If support is unavailable or the tab fails to open, choose a regular browser tab (which shares browser sign-in data) or copy the authorization link and open it in an Incognito window. If the loopback callback does not complete automatically, paste the full redirect URL for the current attempt back into QuotaDeck.

The isolated tab uses the existing OAuth client configuration and loopback redirect. Google blocks loopback redirects for Android-type OAuth clients. Browser isolation cannot change which redirects Google accepts. See the [architecture notes and test steps](docs/requirements-and-architecture.md#35-antigravity-隔离登录实验).

## Build & Test

Install Android SDK 36 to build. The minimum supported Android version is 8.0 (API 26).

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
