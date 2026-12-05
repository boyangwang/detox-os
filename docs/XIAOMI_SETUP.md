# Xiaomi (HyperOS / MIUI) Testing Guide

Testing DetoxOS on a Xiaomi phone first is great for validating your allowlist and Lark/Feishu notifications before moving to a Google Pixel. Xiaomi's HyperOS/MIUI has a few extra security switches compared to stock Android — follow the steps below carefully.

## 1. Enable Developer Options & Required USB Switches

1. Open **Settings -> About phone**.
2. Tap **OS version** (HyperOS) or **MIUI version** (MIUI) **7 times** until you see `"You are now a developer!"`.
3. Open **Settings -> Additional settings -> Developer options**.
4. Turn ON:
   - **USB debugging**
   - **Install via USB**
   - **USB debugging (Security settings)** *(Required by Xiaomi before `dpm set-device-owner` and `pm` / `appops` commands are permitted over ADB! Note: Xiaomi temporarily asks for a Mi Account to flip this switch — you can sign in to flip the switch and then immediately sign back out before step 2.)*
5. Check connection from your MacBook/PC:
   ```bash
   python3 tools/detoxctl.py doctor
   ```

## 2. Remove Accounts Temporarily (Required for `dpm set-device-owner`)

Android forbids setting a Device Owner if **any** Google, Mi, or work account is signed in on the phone (this is a standard Android security rule to prevent silently taking over an already-owned phone).

1. Open **Settings -> Accounts & sync** (and **Mi Account**) and temporarily remove all accounts (or perform a quick factory reset / skip account sign-in on first boot).
2. Run `python3 tools/detoxctl.py doctor` and confirm it reports:
   `Signed-in accounts: none (ready for Device Owner provisioning)`

## 3. Provision DetoxOS (Starts in Unlocked Setup Mode, No Android SDK Needed)

```bash
python3 tools/detoxctl.py provision --policy config/policy.example.json
```

If you haven't built an APK locally, `detoxctl.py` automatically downloads the pre-built `arm64-v8a` APK from GitHub Releases, installs DetoxOS, sets it as Device Owner, enables the Notification Listener & Accessibility Guard, exempts DetoxOS/Lark/Feishu/Tesla/FitnessFirst from Doze battery optimization, pushes your allowlist, and leaves the phone **unlocked in Setup Mode**.

## 4. Xiaomi-Specific Settings for Reliable Lark/Feishu & Guard Background Operation

While still in Setup Mode:

1. **Accessibility Guard check:** Open **Settings -> Additional settings -> Accessibility -> Downloaded apps -> DetoxOS App Guard** and confirm it is **ON** (some HyperOS builds require one manual tap here).
2. **Prevent HyperOS from killing Lark, Feishu, and DetoxOS:**
   For **DetoxOS**, **Lark**, and **Feishu**:
   - Open **App info -> Autostart** -> **Enable**
   - Open **App info -> Battery saver** -> **No restrictions**
3. Sign into **Play Store**, install & sign into **Tesla**, **FitnessFirst**, **ChatGPT**, **Grok**, **Gemini**, **Claude**, **Lark**, and **Feishu** (plus verify `https://www.app.rekoop.asia/` sign-in works).
4. Confirm in Lark & Feishu notification settings that push/VoIP notifications are enabled and **System messages / Chats** are allowed to post notifications (DetoxOS will silence regular chats and only relay Buzz & Calls).

## 5. Lock & Verify

```bash
python3 tools/detoxctl.py lock --policy config/policy.example.json
python3 tools/detoxctl.py verify
```

`verify` checks Device Owner status, Accessibility Guard, Notification Listener, unhidden/Doze status, and simulates a Lark regular chat (expect `SUPPRESSED`), Lark Buzz (`URGENT_BUZZ`), and Feishu Call (`URGENT_CALL`). Also verify manually:
- Pressing Home stays on Detox Launcher and only shows your utilities, allowlisted apps, and `REKOOP Asia`.
- Opening Settings, Play Store, Chrome/Mi Browser, or Lark/Feishu UI is blocked.
- Normal Lark/Feishu chats are silenced; Buzzes & incoming calls trigger a loud **Detox Urgent Alert** whose tap opens only the read-only alert log.

## 6. Clean Restore (Unprovision Xiaomi When Done)

```bash
python3 tools/detoxctl.py unprovision
```

This unhides every hidden app, clears all restrictions, exits Lock Task Mode, and removes DetoxOS as Device Owner so your Xiaomi returns cleanly to normal.
