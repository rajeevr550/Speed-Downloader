# BoltDM — Fast Multi-Threaded Download Manager & Torrent Client

**BoltDM** is a fast, modern Android download manager inspired by 1DM+, built with **Kotlin**, **Jetpack Compose**, **OkHttp multi-threaded segmented engine**, and **libtorrent4j** for real BitTorrent & magnet support.

---

## Download APK

> **Tip:** After pushing this repository to GitHub, GitHub Actions automatically builds the APK and attaches it to the latest **Release**. Replace `YOUR_USERNAME/YOUR_REPO` below with your GitHub username and repository name so the button points straight to your APK.

[![Download Latest APK](https://img.shields.io/badge/Download-BoltDM_APK-00E5FF?style=for-the-badge&logo=android&logoColor=white)](https://github.com/YOUR_USERNAME/YOUR_REPO/releases/latest/download/BoltDM.apk)

- **Direct APK Download:** [Download BoltDM.apk (Latest Release)](https://github.com/YOUR_USERNAME/YOUR_REPO/releases/latest/download/BoltDM.apk)
- **All Versions & Changelogs:** [GitHub Releases](https://github.com/YOUR_USERNAME/YOUR_REPO/releases)

---

## Update Without Uninstalling (In-Place Update)

To make sure Android **updates your already-installed BoltDM app** (instead of installing a duplicate or failing with *"App not installed"*), keep these three rules consistent:

1. **Same `applicationId`** — Never change `applicationId = "com.aistudio.boltdm.kxmpzq"` in `app/build.gradle.kts`.
2. **Higher `versionCode`** — Increment `versionCode` (e.g., `1` → `2` → `3`) in `app/build.gradle.kts` before building an update.
3. **Same Signing Key** — Both the installed APK and the new APK must be signed with the exact same keystore:
   - **Recommended for permanent debug updates:** Add the contents of `debug.keystore.base64` as a GitHub repository secret named `DEBUG_KEYSTORE_BASE64` under **Settings → Secrets and variables → Actions**.
   - If no secret is set, GitHub Actions automatically caches a consistent CI debug keystore via `actions/cache` so consecutive builds share the same signature (note: Actions cache can expire after 7 days of inactivity, so adding `DEBUG_KEYSTORE_BASE64` or release secrets is best long-term).
   - For production release signing, add these repository secrets under **Settings → Secrets and variables → Actions**:
     - `KEYSTORE_BASE64` — Base64 string of your `.jks` keystore
     - `STORE_PASSWORD` — Keystore password
     - `KEY_PASSWORD` — Key password

---

## Features

- **Up to 32× Turbo Multi-Threaded HTTP/HTTPS Engine** — High-concurrency `OkHttp` pool (64/host), `TCP_NODELAY`, `FileChannel` positional writes, and **dynamic work-stealing** so fast threads split slow chunks in parallel.
- **BoltShield Ad, Tracker & Pop-up Blocker + Hosts & Filters Manager** — 28 built-in & community filter lists (EasyList, uBlock, AdGuard, EasyPrivacy, Peter Lowe, AakList, Fanboy's Annoyance/Indian, OISD Abp Full, 1Hosts Lite, FFAdblock, regional lists & custom URLs), live download/update, total active filter count, manual rules, cosmetic CSS/JS banner hiding, and per-site whitelist.
- **Real BitTorrent & Magnet Support (`libtorrent4j`)** — 500-peer swarm limit, 8 AIO threads, DHT, PeX, LSD, UPnP/NAT-PMP, magnet tracker boosting, live piece heatmap grid, and per-file selective download checkboxes.
- **Live Speed Telemetry & Sparkline** — Real-time aggregate download/upload ambient glow deck with tabular monospace speed, ETA, peak speed, and global speed limiter.
- **Smart Browser & Media Sniffer** — Embedded `WebView` that automatically intercepts downloadable links and detects video, audio, archive, PDF, and magnet URLs on the page.
- **Clipboard Link Detector** — Automatically offers to grab copied HTTP/HTTPS or `magnet:` links when returning to BoltDM.
- **Background Foreground Service** — Android 14+ compliant `dataSync` service with live notification progress and **Pause All** control.
- **Play While Downloading** — Stream HTTP/HTTPS video and audio live while downloading, and auto-enable sequential piece download for in-progress torrents.
- **Auto-Export to Public Downloads** — Completed files are saved cleanly to `Downloads/BoltDM` via `MediaStore` (zero broad storage permissions required).

---

## Build Locally

```bash
./gradlew :app:assembleDebug
```

The APK will be generated at:

```text
app/build/outputs/apk/debug/app-debug.apk
```

---

**Developed By Er.R.Ranjan**
