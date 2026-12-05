# Google Pixel Production Setup Guide

Once you have validated your `policy.json` on your Xiaomi test phone, deploying to a **Factory Unlocked Google Pixel** (e.g., Pixel 9a or Pixel 8a) gives the cleanest Lock Task Mode behavior and the strongest anti-bypass guarantees.

## Hardware Purchasing Checklist

- Buy a **Factory Unlocked** Google Pixel (e.g., **Pixel 9a** with 5,100 mAh battery, or **Pixel 8a** / **Pixel 8**).
- Avoid **Verizon** or carrier-locked models if you ever intend to experiment with custom ROMs later.
- Stock Android on Pixel passes 100% Google Play Integrity (`DEVICE` / `STRONG` integrity), keeping Tesla BLE phone key, ChatGPT, Claude, Gemini, and passkeys working out of the box.

## Setup Steps

1. Start from a fresh/reset Pixel (skip adding a Google account during initial Android setup wizard — you'll sign in right after provisioning).
2. Enable **Settings -> About phone -> Tap Build number 7 times -> System -> Developer options -> USB debugging**.
3. Run (downloads the pre-built APK automatically if not built locally):
   ```bash
   python3 tools/detoxctl.py doctor
   python3 tools/detoxctl.py provision --policy config/policy.example.json
   ```
4. Sign in to Google Play Store, install & sign in to Tesla, FitnessFirst, ChatGPT, Grok, Gemini, Claude, Maps, Lark, and Feishu.
5. *(Recommended for Anti-Recovery-Wipe Protection)*:
   Get the numeric Google Account ID of a separate recovery Google account whose credentials stay **off the phone** (stored only on your home computer), and add it to `lockOptions.frpGoogleAccountIds` in `policy.json`. Even if someone performs a hardware-button Recovery factory wipe, Android's **Factory Reset Protection (FRP)** locks the wiped phone until that recovery Google account signs in.
6. Lock and verify the device:
   ```bash
   python3 tools/detoxctl.py lock --policy config/policy.example.json
   python3 tools/detoxctl.py verify
   ```
