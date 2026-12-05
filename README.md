# DetoxOS

A minimalist Android digital detox OS layer built on **Stock Android + Device Owner Lock Task Mode + Dual-Layer Guard**, designed so the user operating the phone cannot add apps, bypass allowlists, or open distracting apps without plugging into a computer via USB ADB.

## Key Features

- **Ultra-Minimalist Launcher (`LauncherActivity`)**: Dark monochrome home screen showing only your configured essential utilities, allowlisted apps, and pinned websites — nothing else.
- **PC-Only Allowlist Administration (`tools/detoxctl.py`)**: All policy edits, maintenance windows, and unprovisioning require a 256-bit admin token stored strictly on your computer (`~/.config/detoxos/devices/<serial>.json`), verified via SHA-256 over USB ADB.
- **Full Native App & Play Integrity Compatibility**: Because DetoxOS runs as a Device Owner layer on top of stock Android (keeping Google Play Services, Play Store APIs, and Android System WebView intact while blocking Play Store/Settings UI), **Tesla BLE phone key**, native AI apps (**ChatGPT**, **Claude**, **Gemini**), banking apps, Google Sign-In, and Passkeys continue to work normally.
- **URL-Bar-Free GeckoView Browser (`LockedBrowserActivity`)**: Embeds Mozilla's **GeckoView** engine for pinned websites with zero URL bar, zero search bar, zero tabs UI, and external `intent://` / `market://` scheme blocking — while preserving Google Sign-In/OAuth popups, SSO cookies, and normal site API calls (no DNS or transport-layer tampering).
- **Lark & Feishu Urgent-Only Escape Hatch (`DetoxNotificationListener`)**: Keeps international **Lark** (`com.larksuite.suite`) and **Feishu** (`com.ss.android.lark`) signed in and unhidden in the background, cancels all regular chat/doc notifications, captures **Buzz** and **voice/video call** alerts, cancels Lark/Feishu's original clickable notification, and re-posts a high-priority **Detox Urgent Alert** pointing only to a read-only alert log (`AlertHistoryActivity`). You see the urgent alert on your detox phone and handle it on another device without ever being able to open Lark or Feishu on the detox phone.
- **Safe Built-In Quick Controls (`QuickControlsActivity`)**: Toggle & connect Wi-Fi, toggle/pair Bluetooth, adjust brightness, ring/media/alarm volume, and flashlight without ever opening full Android Settings.

## Repository Layout

- `android/` — Android Kotlin/Gradle project (`com.detoxos`)
- `config/policy.example.json` — Sample allowlist & Lark/Feishu notification rule config
- `tools/detoxctl.py` — Cross-platform Python 3 CLI (macOS & Windows)
- `docs/` — Device setup & notification calibration guides:
  - [Xiaomi HyperOS / MIUI Testing Guide](docs/XIAOMI_SETUP.md)
  - [Google Pixel Production Guide](docs/PIXEL_SETUP.md)
  - [Lark & Feishu Notification Calibration Guide](docs/LARK_FEISHU_CALIBRATION.md)

## Quick Start (macOS Recommended)

1. Install Android Platform Tools (`adb`):
   - **macOS:** `brew install --cask android-platform-tools`
   - **Windows:** `winget install Google.PlatformTools`
2. Build the APK (or download a build):
   ```bash
   cd android
   ./gradlew assembleDebug
   ```
3. Inspect your connected phone:
   ```bash
   python3 tools/detoxctl.py doctor
   ```
4. Copy `config/policy.example.json` to `config/policy.json` (git-ignored) and customize your `allowedApps` and `allowedWebsites`:
   ```bash
   python3 tools/detoxctl.py discover
   python3 tools/detoxctl.py validate-policy config/policy.json
   ```
5. Provision the phone (leaves the phone in Setup/Maintenance Mode so you can sign into Play Store, Tesla, Lark, Feishu, and AI apps first):
   ```bash
   python3 tools/detoxctl.py provision --policy config/policy.json
   ```
6. Install and log into your allowed apps & Lark/Feishu on the phone, test simulated urgent alerts:
   ```bash
   python3 tools/detoxctl.py test-alert --app lark --type buzz
   python3 tools/detoxctl.py test-alert --app feishu --type call
   ```
7. Lock the phone into Detox Mode:
   ```bash
   python3 tools/detoxctl.py lock --policy config/policy.json
   ```
8. Temporarily unlock for updates or restore the phone completely:
   ```bash
   python3 tools/detoxctl.py maintenance on --minutes 20
   python3 tools/detoxctl.py unprovision
   ```
