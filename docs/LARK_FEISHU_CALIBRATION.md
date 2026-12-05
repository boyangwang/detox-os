# Lark & Feishu Notification Calibration Guide

DetoxOS monitors both:
- International **Lark**: `com.larksuite.suite`
- **Feishu (飞书)**: `com.ss.android.lark`

## How Filtering Works

When either app posts a notification:
1. **Incoming Calls** (`category == "call"`, `CallStyle` template, or `fullScreenIntent != null`) are always matched as `CALL`.
2. **Background keepalive services** (`FLAG_FOREGROUND_SERVICE` without call flags) are silently cancelled.
3. **Channel & Text Regexes** (`allowedChannelIdRegexes`, `allowedTextRegexes` in `policy.json`) are evaluated case-insensitively to match **Buzz / 加急** and **Voice/Video Calls**.
4. Regular chat messages, @mentions, calendar reminders, and doc comments are **immediately cancelled** so you never see or get distracted by them.
5. Matched Buzzes & Calls have Lark/Feishu's original notification **immediately cancelled** (so tapping it can never open Lark/Feishu), and DetoxOS posts its own high-priority **Detox Urgent Alert** linking only to the read-only **Urgent Work Alerts** log inside DetoxOS.

## Inspecting Real Lark/Feishu Channels on Your Phone

Different versions or enterprise builds of Lark/Feishu may name notification channels slightly differently. While testing on your Xiaomi phone:

1. Have a colleague (or test account) send you:
   - 1 regular message
   - 1 **Buzz (加急)**
   - 1 **Voice/Video call**
2. Plug the phone into your MacBook/PC and run:
   ```bash
   python3 tools/detoxctl.py inspect-notifications
   ```
3. You will see exact `channelId`, `channelName`, `category`, `titlePreview`, `textPreview`, `decision` (`SUPPRESSED` vs `URGENT_BUZZ` / `URGENT_CALL`), and `matchedReason`.
4. If a real Buzz or Call was suppressed, copy its `channelId` or distinctive phrase into `allowedChannelIdRegexes` / `allowedTextRegexes` in your `policy.json` and run:
   ```bash
   python3 tools/detoxctl.py apply-policy config/policy.json
   ```
