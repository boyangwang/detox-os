# DetoxOS

A minimalist Android digital detox OS layer built on **Stock Android + Device Owner Lock Task Mode + Dual-Layer Guard**, designed so the user operating the phone cannot add apps, bypass allowlists, or open distracting apps without plugging into a computer via USB ADB.

## Key Features

- **Ultra-Minimalist Launcher (`LauncherActivity`)**: Dark monochrome home screen showing only your configured essential utilities, allowlisted apps, and pinned websites — nothing else.
- **PC-Only Allowlist Administration (`tools/detoxctl.py`)**: All policy edits, maintenance windows, and unprovisioning require a 256-bit admin token stored strictly on your computer (`~/.config/detoxos/devices/<serial>.json`), verified via SHA-256 over USB ADB.
- **Full Native App & Play Integrity Compatibility**: Because DetoxOS runs as a Device Owner layer on top of stock Android (keeping Google Play Services, Play Store APIs, and Android System WebView intact while blocking Play Store/Settings UI), **Tesla BLE phone key**, native AI apps (**ChatGPT**, **Claude**, **Gemini**), banking apps, Google Sign-In, and Passkeys continue to work normally.
- **URL-Bar-Free GeckoView Browser (`LockedBrowserActivity`)**: Embeds Mozilla's **GeckoView** engine for pinned websites with zero URL bar, zero search bar, zero tabs UI, `market://` blocking, and **allowlist-aware `intent://` / deep-link handling** (allows auth/Passkey/FIDO or allowlisted-app deep links and falls back safely to `S.browser_fallback_url` when a disallowed target is requested), while preserving Google Sign-In/OAuth popups, SSO cookies, WebAuthn/Passkeys, and normal site API calls (no DNS or transport-layer tampering).
- **Lark & Feishu Urgent-Only Escape Hatch (`DetoxNotificationListener`)**: Keeps international **Lark** (`com.larksuite.suite`) and **Feishu** (`com.ss.android.lark`) signed in and unhidden in the background, cancels all regular chat/doc notifications, captures **Buzz** and **voice/video call** alerts, cancels Lark/Feishu's original clickable notification, and re-posts a high-priority **Detox Urgent Alert** pointing only to a read-only alert log (`AlertHistoryActivity`). You see the urgent alert on your detox phone and handle it on another device without ever being able to open Lark or Feishu on the detox phone.
- **Safe Built-In Quick Controls (`QuickControlsActivity`)**: Toggle & connect Wi-Fi, toggle/pair Bluetooth, adjust brightness, ring/media/alarm volume, and flashlight without ever opening full Android Settings.

## Repository Layout

- `android/` — Android Kotlin/Gradle project (`com.detoxos`)
- `config/policy.example.json` — Default allowlist policy (Tesla, Fitness First SEA, ChatGPT, Grok, Grok Bot, Gemini, Claude, Google Maps, `https://www.app.rekoop.asia/`, essential utilities, and Lark/Feishu Buzz+Call rules)
- `tools/detoxctl.py` — Cross-platform Python 3 CLI (macOS & Windows), including automatic GitHub Release APK download (`detoxctl.py provision` needs zero Java/Gradle/Android SDK) and live `verify` checks
- `docs/` — Device setup & notification calibration guides:
  - [Xiaomi HyperOS / MIUI Testing Guide](docs/XIAOMI_SETUP.md)
  - [Google Pixel Production Guide](docs/PIXEL_SETUP.md)
  - [Lark & Feishu Notification Calibration Guide](docs/LARK_FEISHU_CALIBRATION.md)

## Quick Start (macOS Zero-Build Setup)

1. Install Android Platform Tools (`adb`):
   - **macOS:** `brew install --cask android-platform-tools`
   - **Windows:** `winget install Google.PlatformTools`
2. Enable USB debugging on your phone (on Xiaomi, also follow [docs/XIAOMI_SETUP.md](docs/XIAOMI_SETUP.md) for **Install via USB** and **USB debugging (Security settings)** and remove device accounts temporarily) and run:
   ```bash
   python3 tools/detoxctl.py doctor
   ```
3. Provision the phone (automatically downloads the pre-built `arm64-v8a` APK from GitHub Releases if not built locally, sets Device Owner, applies `config/policy.example.json`, and keeps the phone in Setup Mode so you can sign into Play Store, Tesla, Fitness First, AI apps, and Lark/Feishu):
   ```bash
   python3 tools/detoxctl.py provision --policy config/policy.example.json
   ```
4. Install and sign into your allowlisted apps plus **Lark** / **Feishu**, then lock into Detox Mode and run full live verification (checks Device Owner, listeners/guards, allowlisted packages, and simulates Lark Buzz, Feishu Call, and suppressed Lark chat notifications):
   ```bash
   python3 tools/detoxctl.py lock --policy config/policy.example.json
   python3 tools/detoxctl.py verify
   ```
5. Optionally test simulated urgent alerts individually, inspect live notification metadata, unlock temporarily for maintenance, or unprovision cleanly:
   ```bash
   python3 tools/detoxctl.py test-alert --app lark --type buzz
   python3 tools/detoxctl.py test-alert --app feishu --type call
   python3 tools/detoxctl.py inspect-notifications
   python3 tools/detoxctl.py maintenance on --minutes 20
   python3 tools/detoxctl.py unprovision
   ```

> To build the APK from source instead, run `cd android && ./gradlew assembleDebug` (the CLI will automatically prefer your local build over the downloaded release APK unless `--download-release` is passed).

