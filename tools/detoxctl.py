#!/usr/bin/env python3
"""
detoxctl.py - Cross-platform PC administration CLI for DetoxOS (macOS & Windows).

Manages provisioning, policy deployment, lock/maintenance mode transitions,
Lark/Feishu notification inspection, simulated alert testing, and clean unprovisioning
over USB ADB. Requires Python 3.9+ standard library only.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import platform
import posixpath
import re
import secrets
import shutil
import ssl
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any
from urllib.parse import urlparse


RECEIVER_COMPONENT = "com.detoxos/.dpc.AdminCommandReceiver"
ADMIN_COMPONENT = "com.detoxos/.dpc.DetoxDeviceAdminReceiver"
LISTENER_COMPONENT = "com.detoxos/com.detoxos.notifications.DetoxNotificationListener"
ACCESSIBILITY_COMPONENT = "com.detoxos/com.detoxos.dpc.DetoxGuardService"
ACTION_ADMIN_COMMAND = "com.detoxos.ADMIN_COMMAND"
DEVICE_PENDING_POLICY_PATH = "/sdcard/Android/data/com.detoxos/files/pending_policy.json"

LARK_PACKAGE = "com.larksuite.suite"
FEISHU_PACKAGE = "com.ss.android.lark"
TESLA_PACKAGE = "com.teslamotors.tesla"
FITNESS_FIRST_SEA_PACKAGE = "com.innovatise.fitnessfirst"
FITNESS_FIRST_ALT_PACKAGE = "com.flg.kubofitapp.ff"

RELEASE_APK_FILENAME = "detoxos-arm64-v8a.apk"
RELEASE_APK_URL = (
    f"https://github.com/boyangwang/detox-os/releases/latest/download/{RELEASE_APK_FILENAME}"
)



def posix_shell_quote(value: str) -> str:
    """Quote a string safely for Android's POSIX mksh regardless of host OS."""
    return "'" + value.replace("'", "'\\''") + "'"


def find_adb(explicit_adb: str | None = None) -> str:
    if explicit_adb:
        if Path(explicit_adb).exists():
            return explicit_adb
        raise FileNotFoundError(f"Specified adb not found: {explicit_adb}")

    env_adb = shutil.which("adb")
    if env_adb:
        return env_adb

    home = Path.home()
    candidates: list[Path] = []
    if platform.system() == "Darwin":
        candidates.extend([
            home / "Library/Android/sdk/platform-tools/adb",
            Path("/opt/homebrew/bin/adb"),
            Path("/usr/local/bin/adb"),
        ])
    elif platform.system() == "Windows":
        local_app = Path(os.environ.get("LOCALAPPDATA", str(home / "AppData/Local")))
        candidates.extend([
            local_app / "Android/Sdk/platform-tools/adb.exe",
            Path("C:/platform-tools/adb.exe"),
        ])
    else:
        candidates.extend([
            Path("/opt/android-sdk/platform-tools/adb"),
            home / "Android/Sdk/platform-tools/adb",
            Path("/usr/bin/adb"),
        ])

    for cand in candidates:
        if cand.exists():
            return str(cand)

    raise FileNotFoundError(
        "adb not found on PATH. Install Android Platform Tools:\n"
        "  macOS:   brew install --cask android-platform-tools\n"
        "  Windows: winget install Google.PlatformTools"
    )


def default_repo_root() -> Path:
    return Path(__file__).resolve().parent.parent


def default_apk_path() -> Path | None:
    root = default_repo_root()
    candidates = [
        root / "android/app/build/outputs/apk/debug/app-debug.apk",
        root / "android/app/build/outputs/apk/release/app-release.apk",
    ]
    for c in candidates:
        if c.exists():
            return c
    return None


def cached_release_apk_path() -> Path:
    if platform.system() == "Windows":
        base = Path(os.environ.get("LOCALAPPDATA", str(Path.home() / "AppData/Local")))
        return base / "detoxos" / RELEASE_APK_FILENAME
    return Path.home() / ".cache" / "detoxos" / RELEASE_APK_FILENAME


def download_release_apk(dest: Path | None = None, url: str = RELEASE_APK_URL) -> Path:
    target = dest or cached_release_apk_path()
    target.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = target.with_suffix(".apk.tmp")
    print(f"Downloading pre-built DetoxOS APK from {url} ...")
    try:
        try:
            with urllib.request.urlopen(url, timeout=120) as resp, open(tmp_path, "wb") as out:
                shutil.copyfileobj(resp, out)
        except (ssl.SSLError, urllib.error.URLError) as exc:
            is_ssl_cert_err = (
                isinstance(exc, ssl.SSLError)
                or isinstance(getattr(exc, "reason", None), ssl.SSLError)
                or "CERTIFICATE_VERIFY_FAILED" in str(exc)
            )
            curl_path = shutil.which("curl")
            if is_ssl_cert_err and curl_path:
                print("Python SSL verification failed; falling back to system curl...")
                subprocess.run([curl_path, "-fL", "-o", str(tmp_path), url], check=True)
            else:
                raise
        if tmp_path.stat().st_size == 0:
            raise RuntimeError("Downloaded APK file is empty.")
        tmp_path.replace(target)
    except Exception:
        try:
            tmp_path.unlink(missing_ok=True)
        except OSError:
            pass
        raise
    print(f"Saved APK to {target}")
    return target


def resolve_apk_path(explicit_apk: str | None = None, download_release: bool = False) -> Path:
    if explicit_apk:
        p = Path(explicit_apk)
        if not p.exists():
            raise FileNotFoundError(f"Specified APK not found: {p}")
        return p

    if not download_release:
        local = default_apk_path()
        if local is not None and local.exists():
            return local
        cached = cached_release_apk_path()
        if cached.exists() and cached.stat().st_size > 0:
            return cached

    return download_release_apk()


def token_store_dir() -> Path:
    if platform.system() == "Windows":
        base = Path(os.environ.get("APPDATA", str(Path.home() / "AppData/Roaming")))
        return base / "detoxos" / "devices"
    return Path.home() / ".config" / "detoxos" / "devices"


def token_file_for_serial(serial: str) -> Path:
    safe_serial = re.sub(r"[^A-Za-z0-9_.-]+", "_", serial.strip())
    return token_store_dir() / f"{safe_serial}.json"


def save_device_credentials(serial: str, token: str) -> Path:
    path = token_file_for_serial(serial)
    path.parent.mkdir(parents=True, exist_ok=True)
    if platform.system() != "Windows":
        try:
            os.chmod(path.parent, 0o700)
        except OSError:
            pass
    payload = {
        "serial": serial,
        "token": token,
        "token_sha256": hashlib.sha256(token.encode("utf-8")).hexdigest(),
    }
    path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    if platform.system() != "Windows":
        try:
            os.chmod(path, 0o600)
        except OSError:
            pass
    return path


def load_device_token(serial: str) -> str:
    path = token_file_for_serial(serial)
    if not path.exists():
        raise RuntimeError(
            f"No stored admin token for device '{serial}' at {path}.\n"
            "Run `detoxctl.py provision` first from this computer."
        )
    data = json.loads(path.read_text(encoding="utf-8"))
    token = data.get("token", "").strip()
    if not token:
        raise RuntimeError(f"Stored credential file {path} is missing 'token'.")
    return token


def validate_policy_dict(data: Any) -> list[str]:
    errors: list[str] = []
    if not isinstance(data, dict):
        return ["Policy root must be a JSON object."]

    schema_version = data.get("schemaVersion", 1)
    if schema_version != 1:
        errors.append(f"Unsupported schemaVersion: {schema_version!r} (expected 1).")

    if "defaultUtilities" in data:
        utils = data["defaultUtilities"]
        if not isinstance(utils, dict):
            errors.append("'defaultUtilities' must be an object.")
        else:
            for key in ("calculator", "camera", "sms", "phone", "contacts", "maps"):
                if key in utils and not isinstance(utils[key], bool):
                    errors.append(f"'defaultUtilities.{key}' must be a boolean.")

    if "allowedApps" in data:
        apps = data["allowedApps"]
        if not isinstance(apps, list):
            errors.append("'allowedApps' must be a list.")
        else:
            for idx, item in enumerate(apps):
                if not isinstance(item, dict):
                    errors.append(f"'allowedApps[{idx}]' must be an object.")
                    continue
                pkg = item.get("packageName", "")
                if not isinstance(pkg, str) or not pkg.strip() or "." not in pkg:
                    errors.append(f"'allowedApps[{idx}].packageName' must be a valid Android package name.")

    if "allowedWebsites" in data:
        sites = data["allowedWebsites"]
        if not isinstance(sites, list):
            errors.append("'allowedWebsites' must be a list.")
        else:
            for idx, item in enumerate(sites):
                if not isinstance(item, dict):
                    errors.append(f"'allowedWebsites[{idx}]' must be an object.")
                    continue
                label = item.get("label", "")
                url = item.get("url", "")
                if not isinstance(label, str) or not label.strip():
                    errors.append(f"'allowedWebsites[{idx}].label' must be non-empty.")
                if not isinstance(url, str):
                    errors.append(f"'allowedWebsites[{idx}].url' must be a string.")
                else:
                    parsed = urlparse(url.strip())
                    if parsed.scheme not in ("http", "https") or not parsed.netloc:
                        errors.append(
                            f"'allowedWebsites[{idx}].url' ({url!r}) must be an http:// or https:// URL."
                        )
                blocked = item.get("blockedTopLevelHosts", [])
                if not isinstance(blocked, list) or not all(isinstance(h, str) for h in blocked):
                    errors.append(f"'allowedWebsites[{idx}].blockedTopLevelHosts' must be a list of strings.")

    if "notificationOnlyApps" in data:
        rules = data["notificationOnlyApps"]
        if not isinstance(rules, list):
            errors.append("'notificationOnlyApps' must be a list.")
        else:
            for idx, item in enumerate(rules):
                if not isinstance(item, dict):
                    errors.append(f"'notificationOnlyApps[{idx}]' must be an object.")
                    continue
                pkg = item.get("packageName", "")
                if not isinstance(pkg, str) or not pkg.strip() or "." not in pkg:
                    errors.append(f"'notificationOnlyApps[{idx}].packageName' must be a valid package name.")
                for regex_field in ("allowedChannelIdRegexes", "allowedTextRegexes"):
                    if regex_field in item:
                        patterns = item[regex_field]
                        if not isinstance(patterns, list) or not all(isinstance(p, str) for p in patterns):
                            errors.append(f"'notificationOnlyApps[{idx}].{regex_field}' must be a list of strings.")
                        else:
                            for p_idx, pattern in enumerate(patterns):
                                try:
                                    re.compile(pattern)
                                except re.error as exc:
                                    errors.append(
                                        f"Invalid regex in notificationOnlyApps[{idx}].{regex_field}[{p_idx}] ({pattern!r}): {exc}"
                                    )

    if "lockOptions" in data and not isinstance(data["lockOptions"], dict):
        errors.append("'lockOptions' must be an object.")

    return errors


def parse_am_broadcast_output(output: str) -> tuple[int | None, Any]:
    """Parse `adb shell am broadcast` stdout into (result_code, parsed_data)."""
    result_code: int | None = None
    data_raw: str | None = None

    m_code = re.search(r"Broadcast completed:\s*result=(-?\d+)", output)
    if m_code:
        result_code = int(m_code.group(1))

    m_data = re.search(r'Broadcast completed:.*?data="(.*)"\s*$', output, re.MULTILINE | re.DOTALL)
    if m_data:
        raw_escaped = m_data.group(1)
        data_raw = raw_escaped.replace('\\"', '"').replace("\\\\", "\\")
    else:
        m_plain = re.search(r"Broadcast completed:.*?data=(\{.*\})\s*$", output, re.MULTILINE | re.DOTALL)
        if m_plain:
            data_raw = m_plain.group(1)

    if data_raw is not None:
        try:
            return result_code, json.loads(data_raw)
        except json.JSONDecodeError:
            return result_code, data_raw

    return result_code, None


def build_am_broadcast_shell_cmd(
    command: str,
    string_extras: dict[str, str] | None = None,
    int_extras: dict[str, int] | None = None,
) -> str:
    parts = [
        "am",
        "broadcast",
        "-n",
        RECEIVER_COMPONENT,
        "-a",
        ACTION_ADMIN_COMMAND,
        "--es",
        "command",
        posix_shell_quote(command),
    ]
    if string_extras:
        for k, v in string_extras.items():
            parts.extend(["--es", posix_shell_quote(k), posix_shell_quote(v)])
    if int_extras:
        for k, v in int_extras.items():
            parts.extend(["--ei", posix_shell_quote(k), str(int(v))])
    return " ".join(parts)


class AdbClient:
    def __init__(self, adb_path: str, serial: str | None = None) -> None:
        self.adb_path = adb_path
        self.serial = serial

    def _base_cmd(self) -> list[str]:
        cmd = [self.adb_path]
        if self.serial:
            cmd.extend(["-s", self.serial])
        return cmd

    def run(self, args: list[str], check: bool = True) -> subprocess.CompletedProcess[str]:
        cmd = self._base_cmd() + args
        proc = subprocess.run(cmd, capture_output=True, text=True)
        if check and proc.returncode != 0:
            raise RuntimeError(
                f"ADB command failed ({proc.returncode}): {' '.join(cmd)}\n"
                f"stdout: {proc.stdout.strip()}\nstderr: {proc.stderr.strip()}"
            )
        return proc

    def shell(self, shell_cmd: str, check: bool = True) -> subprocess.CompletedProcess[str]:
        return self.run(["shell", shell_cmd], check=check)

    def resolve_serial(self) -> str:
        if self.serial:
            return self.serial
        proc = self.run(["get-serialno"])
        serial = proc.stdout.strip()
        if not serial or serial == "unknown":
            raise RuntimeError("No connected ADB device found. Connect USB and enable USB debugging.")
        self.serial = serial
        return serial

    def send_admin_command(
        self,
        command: str,
        string_extras: dict[str, str] | None = None,
        int_extras: dict[str, int] | None = None,
    ) -> dict[str, Any]:
        shell_cmd = build_am_broadcast_shell_cmd(command, string_extras, int_extras)
        proc = self.shell(shell_cmd)
        code, data = parse_am_broadcast_output(proc.stdout)
        if isinstance(data, dict):
            if not data.get("ok", False):
                raise RuntimeError(f"DetoxOS rejected command '{command}': {json.dumps(data)}")
            return data
        if code != -1:
            raise RuntimeError(f"Command '{command}' failed (result={code}): {proc.stdout.strip()}")
        return {"ok": True, "raw": data}

    def push_policy(self, policy_path: Path) -> str:
        raw_bytes = policy_path.read_bytes()
        parsed = json.loads(raw_bytes.decode("utf-8"))
        errors = validate_policy_dict(parsed)
        if errors:
            raise ValueError("Invalid policy JSON:\n  - " + "\n  - ".join(errors))

        canonical_bytes = json.dumps(parsed, ensure_ascii=False, indent=2).encode("utf-8")
        policy_sha = hashlib.sha256(canonical_bytes).hexdigest()

        device_dir = posixpath.dirname(DEVICE_PENDING_POLICY_PATH)
        self.shell(f"mkdir -p {posix_shell_quote(device_dir)}", check=False)
        with tempfile.NamedTemporaryFile(delete=False, suffix=".json") as tmp:
            tmp.write(canonical_bytes)
            tmp_path = tmp.name
        try:
            self.run(["push", tmp_path, DEVICE_PENDING_POLICY_PATH])
        finally:
            try:
                os.unlink(tmp_path)
            except OSError:
                pass
        return policy_sha


def cmd_validate_policy(args: argparse.Namespace) -> int:
    path = Path(args.policy)
    if not path.exists():
        print(f"ERROR: Policy file not found: {path}", file=sys.stderr)
        return 1
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        print(f"ERROR: Invalid JSON in {path}: {exc}", file=sys.stderr)
        return 1
    errors = validate_policy_dict(data)
    if errors:
        print("Policy validation FAILED:", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1
    print(f"Policy OK: {path}")
    return 0


def cmd_doctor(args: argparse.Namespace) -> int:
    adb_path = find_adb(args.adb)
    print(f"adb: {adb_path}")
    client = AdbClient(adb_path, args.serial)
    serial = client.resolve_serial()

    def prop(name: str) -> str:
        return client.shell(f"getprop {name}", check=False).stdout.strip()

    manufacturer = prop("ro.product.manufacturer")
    model = prop("ro.product.model")
    android_ver = prop("ro.build.version.release")
    sdk_ver = prop("ro.build.version.sdk")
    miui_ver = prop("ro.miui.ui.version.name")

    print(f"Device serial:   {serial}")
    print(f"Hardware:        {manufacturer} {model}")
    print(f"Android:         {android_ver} (SDK {sdk_ver})" + (f" [MIUI/HyperOS {miui_ver}]" if miui_ver else ""))

    accounts_out = client.shell("dumpsys account", check=False).stdout
    account_lines = [line.strip() for line in accounts_out.splitlines() if "Account {" in line]
    if account_lines:
        print(f"Signed-in accounts ({len(account_lines)}):")
        for line in account_lines[:10]:
            print(f"  {line}")
        print("  NOTE: Android requires ZERO accounts on the device during initial `dpm set-device-owner`.")
    else:
        print("Signed-in accounts: none (ready for Device Owner provisioning)")

    dpm_out = client.shell("dumpsys device_policy", check=False).stdout
    is_do = ADMIN_COMPONENT in dpm_out or "com.detoxos" in dpm_out
    print(f"Device Owner:    {'ACTIVE' if is_do else 'not set'}")

    listeners = client.shell("settings get secure enabled_notification_listeners", check=False).stdout.strip()
    print(f"Notif Listener:  {'ENABLED' if LISTENER_COMPONENT in listeners else 'disabled'}")

    acc = client.shell("settings get secure enabled_accessibility_services", check=False).stdout.strip()
    print(f"Guard Service:   {'ENABLED' if ACCESSIBILITY_COMPONENT in acc else 'disabled'}")

    pkg_check = client.shell("pm path com.detoxos", check=False).stdout.strip()
    if pkg_check:
        try:
            status = client.send_admin_command("STATUS")
            print(f"DetoxOS Status:  {json.dumps(status, indent=2)}")
        except Exception as exc:
            print(f"DetoxOS Status:  unreachable ({exc})")
    else:
        print("DetoxOS APK:     not installed yet")
    return 0


def cmd_discover(args: argparse.Namespace) -> int:
    adb_path = find_adb(args.adb)
    client = AdbClient(adb_path, args.serial)
    client.resolve_serial()

    third_party = client.shell("pm list packages -3", check=False).stdout.splitlines()
    all_pkgs = client.shell("pm list packages", check=False).stdout.splitlines()

    tp_list = sorted(line.removeprefix("package:").strip() for line in third_party if line.startswith("package:"))
    all_set = {line.removeprefix("package:").strip() for line in all_pkgs if line.startswith("package:")}

    print("=== Third-Party Installed Packages ===")
    if not tp_list:
        print("  (none)")
    for pkg in tp_list:
        print(f"  {pkg}")

    print("\n=== Notable System / Common Packages Detected ===")
    interesting = [
        "com.teslamotors.tesla",
        "com.openai.chatgpt",
        "com.anthropic.claude",
        "com.google.android.apps.bard",
        LARK_PACKAGE,
        FEISHU_PACKAGE,
        "com.google.android.apps.maps",
        "com.google.android.dialer",
        "com.android.contacts",
        "com.google.android.apps.messaging",
        "com.android.mms",
        "com.google.android.GoogleCamera",
        "com.android.camera",
        "com.google.android.calculator",
        "com.miui.calculator",
        "com.android.calculator2",
    ]
    for pkg in interesting:
        if pkg in all_set:
            print(f"  [INSTALLED] {pkg}")
    return 0


def cmd_provision(args: argparse.Namespace) -> int:
    adb_path = find_adb(args.adb)
    client = AdbClient(adb_path, args.serial)
    serial = client.resolve_serial()

    apk_path = resolve_apk_path(args.apk, getattr(args, "download_release", False))

    policy_path = Path(args.policy) if args.policy else (default_repo_root() / "config/policy.example.json")
    if not policy_path.exists():
        raise FileNotFoundError(f"Policy file not found: {policy_path}")

    print(f"[1/6] Installing {apk_path} on {serial}...")
    install_proc = client.run(["install", "-r", "-g", str(apk_path)], check=False)
    if install_proc.returncode != 0:
        raise RuntimeError(
            f"APK install failed:\n{install_proc.stdout}\n{install_proc.stderr}\n"
            "Xiaomi hint: enable 'Install via USB' AND 'USB debugging (Security settings)' in Developer Options."
        )

    print("[2/6] Setting DetoxOS as Device Owner...")
    dpm_out = client.shell("dumpsys device_policy", check=False).stdout
    if ADMIN_COMPONENT in dpm_out:
        print("  DetoxOS is already Device Owner.")
    else:
        do_proc = client.shell(f"dpm set-device-owner {ADMIN_COMPONENT}", check=False)
        combined = (do_proc.stdout + "\n" + do_proc.stderr).strip()
        if do_proc.returncode != 0 or "Success" not in combined:
            raise RuntimeError(
                f"Failed to set Device Owner:\n{combined}\n\n"
                "Common fixes:\n"
                "  1. Remove ALL Google / Mi / work accounts from Settings -> Accounts (can sign back in afterward).\n"
                "  2. On Xiaomi HyperOS/MIUI, enable 'USB debugging (Security settings)' in Developer options.\n"
                "  3. Ensure no secondary user / Second Space / Dual Apps profile exists."
            )
        print(f"  {combined}")

    print("[3/6] Granting notification listener, accessibility guard, and background exemptions...")
    client.shell("cmd appops set com.detoxos ACCESS_RESTRICTED_SETTINGS allow", check=False)
    client.shell(f"cmd notification allow_listener {LISTENER_COMPONENT}", check=False)

    existing_acc = client.shell("settings get secure enabled_accessibility_services", check=False).stdout.strip()
    if existing_acc in ("null", ""):
        new_acc = ACCESSIBILITY_COMPONENT
    elif ACCESSIBILITY_COMPONENT not in existing_acc:
        new_acc = f"{existing_acc}:{ACCESSIBILITY_COMPONENT}"
    else:
        new_acc = existing_acc
    client.shell(f"settings put secure enabled_accessibility_services {posix_shell_quote(new_acc)}", check=False)
    client.shell("settings put secure accessibility_enabled 1", check=False)

    for pkg in (
        "com.detoxos",
        LARK_PACKAGE,
        FEISHU_PACKAGE,
        TESLA_PACKAGE,
        FITNESS_FIRST_SEA_PACKAGE,
        FITNESS_FIRST_ALT_PACKAGE,
    ):
        client.shell(f"dumpsys deviceidle whitelist +{pkg}", check=False)
        client.shell(f"cmd appops set {pkg} RUN_ANY_IN_BACKGROUND allow", check=False)

    print("[4/6] Initializing DetoxOS app & configuring PC-only Admin Token...")
    client.shell("am start -n com.detoxos/.ui.LauncherActivity", check=False)
    token_path = token_file_for_serial(serial)
    token: str
    if token_path.exists():
        token = load_device_token(serial)
        token_hash = hashlib.sha256(token.encode("utf-8")).hexdigest()
        client.send_admin_command("INIT_TOKEN", string_extras={"token_hash": token_hash, "token": token})
        print(f"  Reusing existing token at {token_path}")
    else:
        token = secrets.token_urlsafe(32)
        token_hash = hashlib.sha256(token.encode("utf-8")).hexdigest()
        client.send_admin_command("INIT_TOKEN", string_extras={"token_hash": token_hash})
        save_device_credentials(serial, token)
        print(f"  Saved new admin token to {token_path}")

    print(f"[5/6] Pushing policy from {policy_path}...")
    policy_sha = client.push_policy(policy_path)

    if args.lock_now:
        print("[6/6] Locking device immediately into DetoxOS...")
        res = client.send_admin_command(
            "LOCK",
            string_extras={
                "token": token,
                "policy_path": DEVICE_PENDING_POLICY_PATH,
                "policy_sha256": policy_sha,
            },
        )
        print(f"  {res.get('message', 'Locked')}")
    else:
        print("[6/6] Saving policy in Setup/Maintenance Mode (sign in to Play Store, Tesla, Lark, Feishu, AI apps first)...")
        client.send_admin_command(
            "APPLY_POLICY",
            string_extras={
                "token": token,
                "policy_path": DEVICE_PENDING_POLICY_PATH,
                "policy_sha256": policy_sha,
            },
        )
        print("  Provisioning complete! Device is currently UNLOCKED for app installation & sign-in.")
        print("  When you are logged into Tesla, Lark/Feishu, and AI apps, run:")
        print("    python3 tools/detoxctl.py lock")
    return 0


def cmd_apply_policy(args: argparse.Namespace) -> int:
    adb_path = find_adb(args.adb)
    client = AdbClient(adb_path, args.serial)
    serial = client.resolve_serial()
    token = load_device_token(serial)
    policy_path = Path(args.policy)
    policy_sha = client.push_policy(policy_path)
    res = client.send_admin_command(
        "APPLY_POLICY",
        string_extras={
            "token": token,
            "policy_path": DEVICE_PENDING_POLICY_PATH,
            "policy_sha256": policy_sha,
        },
    )
    print(json.dumps(res, indent=2))
    return 0


def cmd_lock(args: argparse.Namespace) -> int:
    adb_path = find_adb(args.adb)
    client = AdbClient(adb_path, args.serial)
    serial = client.resolve_serial()
    token = load_device_token(serial)

    extras = {"token": token}
    if args.policy:
        policy_sha = client.push_policy(Path(args.policy))
        extras["policy_path"] = DEVICE_PENDING_POLICY_PATH
        extras["policy_sha256"] = policy_sha

    res = client.send_admin_command("LOCK", string_extras=extras)
    print(json.dumps(res, indent=2))
    return 0


def cmd_maintenance(args: argparse.Namespace) -> int:
    adb_path = find_adb(args.adb)
    client = AdbClient(adb_path, args.serial)
    serial = client.resolve_serial()
    token = load_device_token(serial)

    if args.mode == "on":
        res = client.send_admin_command(
            "MAINTENANCE_ON",
            string_extras={"token": token},
            int_extras={"minutes": args.minutes},
        )
    else:
        res = client.send_admin_command("MAINTENANCE_OFF", string_extras={"token": token})
    print(json.dumps(res, indent=2))
    return 0


def cmd_inspect_notifications(args: argparse.Namespace) -> int:
    adb_path = find_adb(args.adb)
    client = AdbClient(adb_path, args.serial)
    serial = client.resolve_serial()
    token = load_device_token(serial)

    res = client.send_admin_command("INSPECT_NOTIFICATIONS", string_extras={"token": token})
    print("=== DetoxOS Notification Listener Debug Events ===")
    print(json.dumps(res, indent=2, ensure_ascii=False))

    print("\n=== Active System Notification Channels (Lark / Feishu) ===")
    dump = client.shell("dumpsys notification --noredact", check=False).stdout
    relevant_lines: list[str] = []
    capture = 0
    for line in dump.splitlines():
        if LARK_PACKAGE in line or FEISHU_PACKAGE in line:
            capture = 8
        if capture > 0:
            relevant_lines.append(line)
            capture -= 1
    if relevant_lines:
        print("\n".join(relevant_lines[:120]))
    else:
        print("  (No active Lark/Feishu channels or notifications found in dumpsys)")
    return 0


def cmd_test_alert(args: argparse.Namespace) -> int:
    adb_path = find_adb(args.adb)
    client = AdbClient(adb_path, args.serial)
    serial = client.resolve_serial()
    token = load_device_token(serial)

    pkg_map = {
        "lark": LARK_PACKAGE,
        "feishu": FEISHU_PACKAGE,
    }
    pkg = pkg_map.get(args.app.lower(), args.app)
    is_call = args.type.lower() == "call"

    channel = args.channel or ("voip_call_channel" if is_call else "buzz_urgent_channel")
    category = "call" if is_call else "msg"
    title = args.title or ("Incoming Voice Call" if is_call else "Urgent Buzz from Colleague")
    body = args.body or (
        "Colleague is calling you on Lark/Feishu"
        if is_call
        else "Colleague buzzed you: Please check production alert on your other phone"
    )

    res = client.send_admin_command(
        "SIMULATE_ALERT",
        string_extras={
            "token": token,
            "alert_package": pkg,
            "alert_channel": channel,
            "alert_category": category,
            "alert_title": title,
            "alert_body": body,
        },
    )
    print(json.dumps(res, indent=2, ensure_ascii=False))
    return 0


def run_device_verification(
    client: Any,
    token: str,
    policy_path: Path | None = None,
) -> tuple[bool, list[tuple[str, bool, str]]]:
    checks: list[tuple[str, bool, str]] = []

    dpm_out = client.shell("dumpsys device_policy", check=False).stdout
    is_do = ADMIN_COMPONENT in dpm_out
    checks.append((
        "Device Owner active",
        is_do,
        ADMIN_COMPONENT if is_do else "Not active in dumpsys device_policy",
    ))

    notif_listeners = client.shell("settings get secure enabled_notification_listeners", check=False).stdout
    has_listener = LISTENER_COMPONENT in notif_listeners
    checks.append((
        "Notification Listener enabled",
        has_listener,
        LISTENER_COMPONENT if has_listener else f"Missing in {notif_listeners.strip()!r}",
    ))

    acc_services = client.shell("settings get secure enabled_accessibility_services", check=False).stdout
    has_acc = ACCESSIBILITY_COMPONENT in acc_services
    checks.append((
        "Accessibility Guard enabled",
        has_acc,
        ACCESSIBILITY_COMPONENT if has_acc else f"Missing in {acc_services.strip()!r}",
    ))

    status = client.send_admin_command("STATUS", string_extras={"token": token})
    status_ok = bool(status.get("ok"))
    is_locked = bool(status.get("isLocked"))
    checks.append((
        "DetoxOS STATUS command",
        status_ok,
        f"locked={is_locked}, apps={status.get('allowedAppCount')}, sites={status.get('allowedWebsiteCount')}",
    ))

    if is_locked:
        home_out = client.shell(
            "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME",
            check=False,
        ).stdout.strip()
        home_pinned = (
            "com.detoxos/.ui.LauncherActivity" in home_out
            or "com.detoxos/com.detoxos.ui.LauncherActivity" in home_out
        )
        checks.append((
            "Default Home pinned to Detox Launcher",
            home_pinned,
            home_out or "No Home activity resolved",
        ))

        lock_task_pattern = (
            r"(?:m?LockTaskPackages(?:\s*\([^)]*\))?[^\n]*\n(?:[ \t]+[^\n]+\n)*"
            r"|m?LockTaskPackages\s*=\s*\[[^\]]*\])"
        )
        lock_task_match = re.search(lock_task_pattern, dpm_out, flags=re.IGNORECASE)
        if not lock_task_match:
            act_out = client.shell("dumpsys activity activities", check=False).stdout
            lock_task_match = re.search(lock_task_pattern, act_out, flags=re.IGNORECASE)
        lock_task_section = lock_task_match.group(0) if lock_task_match else ""
        lock_task_has_detox = "com.detoxos" in lock_task_section
        lock_task_excludes_chat = (
            lock_task_has_detox
            and LARK_PACKAGE not in lock_task_section
            and FEISHU_PACKAGE not in lock_task_section
        )
        checks.append((
            "LockTask whitelist allows DetoxOS & excludes Lark/Feishu",
            lock_task_excludes_chat,
            "Verified" if lock_task_excludes_chat else f"Unexpected LockTask section: {lock_task_section.strip()!r}",
        ))

        user_out = client.shell("dumpsys user", check=False).stdout
        combined_restrictions = user_out + "\n" + dpm_out
        required_restrictions = (
            "no_install_apps",
            "no_uninstall_apps",
            "no_safe_boot",
            "no_factory_reset",
        )
        missing_restrictions = [r for r in required_restrictions if r not in combined_restrictions]
        checks.append((
            "Device Owner tamper restrictions active",
            len(missing_restrictions) == 0,
            "All active" if not missing_restrictions else f"Missing: {', '.join(missing_restrictions)}",
        ))

    doze_out = client.shell("dumpsys deviceidle whitelist", check=False).stdout
    important_pkgs: list[str] = [
        "com.detoxos",
        LARK_PACKAGE,
        FEISHU_PACKAGE,
        TESLA_PACKAGE,
        FITNESS_FIRST_SEA_PACKAGE,
        FITNESS_FIRST_ALT_PACKAGE,
    ]
    if policy_path is not None and policy_path.exists():
        policy_data = json.loads(policy_path.read_text(encoding="utf-8"))
        for entry in policy_data.get("allowedApps", []):
            pkg = entry.get("packageName")
            if isinstance(pkg, str) and pkg not in important_pkgs:
                important_pkgs.append(pkg)

    for pkg in ("com.detoxos", LARK_PACKAGE, FEISHU_PACKAGE):
        pm_out = client.shell(f"pm path {posix_shell_quote(pkg)}", check=False).stdout.strip()
        installed = pm_out.startswith("package:")
        checks.append((
            f"Package installed & unhidden ({pkg})",
            installed,
            pm_out.splitlines()[0] if installed else "Not installed or hidden",
        ))
        if installed:
            in_doze = pkg in doze_out
            checks.append((
                f"Doze background exemption ({pkg})",
                in_doze,
                "Exempted" if in_doze else "Not in deviceidle whitelist",
            ))

    for pkg in important_pkgs:
        if pkg in ("com.detoxos", LARK_PACKAGE, FEISHU_PACKAGE):
            continue
        pm_out = client.shell(f"pm path {posix_shell_quote(pkg)}", check=False).stdout.strip()
        if pm_out.startswith("package:") and pkg in (
            TESLA_PACKAGE,
            FITNESS_FIRST_SEA_PACKAGE,
            FITNESS_FIRST_ALT_PACKAGE,
        ):
            in_doze = pkg in doze_out
            checks.append((
                f"Doze background exemption ({pkg})",
                in_doze,
                "Exempted" if in_doze else "Not in deviceidle whitelist",
            ))

    sim_cases = [
        (
            "Lark regular chat is SUPPRESSED",
            {
                "token": token,
                "alert_package": LARK_PACKAGE,
                "alert_channel": "im_message_default",
                "alert_category": "msg",
                "alert_title": "Verification Chat",
                "alert_body": "Please review this doc later",
            },
            "SUPPRESSED",
        ),
        (
            "Lark Buzz triggers URGENT_BUZZ",
            {
                "token": token,
                "alert_package": LARK_PACKAGE,
                "alert_channel": "buzz_urgent_channel",
                "alert_category": "msg",
                "alert_title": "Verification Buzz",
                "alert_body": "Urgent Buzz test alert",
            },
            "URGENT_BUZZ",
        ),
        (
            "Feishu Call triggers URGENT_CALL",
            {
                "token": token,
                "alert_package": FEISHU_PACKAGE,
                "alert_channel": "voip_call_channel",
                "alert_category": "call",
                "alert_title": "Verification Call",
                "alert_body": "Incoming voice call",
            },
            "URGENT_CALL",
        ),
    ]
    for label, extras, expected_decision in sim_cases:
        res = client.send_admin_command("SIMULATE_ALERT", string_extras=extras)
        actual = res.get("decision")
        checks.append((
            label,
            bool(res.get("ok")) and actual == expected_decision,
            f"decision={actual} (expected {expected_decision})",
        ))

    all_passed = all(ok for _, ok, _ in checks)
    return all_passed, checks


def cmd_verify(args: argparse.Namespace) -> int:
    adb_path = find_adb(args.adb)
    client = AdbClient(adb_path, args.serial)
    serial = client.resolve_serial()
    token = load_device_token(serial)
    policy_path = Path(args.policy) if args.policy else (default_repo_root() / "config/policy.example.json")

    passed, results = run_device_verification(client, token, policy_path=policy_path)
    print(f"DetoxOS Verification Report ({serial}):")
    for name, ok, detail in results:
        tag = "PASS" if ok else "FAIL"
        print(f"  [{tag}] {name}: {detail}")
    return 0 if passed else 1


def cmd_unprovision(args: argparse.Namespace) -> int:
    adb_path = find_adb(args.adb)
    client = AdbClient(adb_path, args.serial)
    serial = client.resolve_serial()
    token = load_device_token(serial)

    res = client.send_admin_command("UNPROVISION", string_extras={"token": token})
    print(json.dumps(res, indent=2))
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="detoxctl.py",
        description="PC-only administration tool for DetoxOS over USB ADB.",
    )
    parser.add_argument("--adb", help="Explicit path to adb binary")
    parser.add_argument("--serial", help="Target ADB device serial")

    sub = parser.add_subparsers(dest="subcommand", required=True)

    p_doc = sub.add_parser("doctor", help="Inspect ADB connection, OEM/accounts, and DetoxOS state")
    p_doc.set_defaults(func=cmd_doctor)

    p_disc = sub.add_parser("discover", help="List installed packages for building policy.json")
    p_disc.set_defaults(func=cmd_discover)

    p_val = sub.add_parser("validate-policy", help="Validate a policy JSON file locally")
    p_val.add_argument("policy", help="Path to policy JSON")
    p_val.set_defaults(func=cmd_validate_policy)

    p_prov = sub.add_parser("provision", help="Install DetoxOS APK, set Device Owner, and push initial policy")
    p_prov.add_argument("--apk", help="Path to DetoxOS APK")
    p_prov.add_argument(
        "--download-release",
        action="store_true",
        help="Force downloading the pre-built APK from GitHub Releases",
    )
    p_prov.add_argument("--policy", help="Path to policy JSON (defaults to config/policy.example.json)")
    p_prov.add_argument("--lock-now", action="store_true", help="Lock immediately instead of starting in Setup Mode")
    p_prov.set_defaults(func=cmd_provision)

    p_apply = sub.add_parser("apply-policy", help="Push and apply an updated policy JSON")
    p_apply.add_argument("policy", help="Path to policy JSON")
    p_apply.set_defaults(func=cmd_apply_policy)

    p_lock = sub.add_parser("lock", help="Lock device into DetoxOS kiosk/launcher mode")
    p_lock.add_argument("--policy", help="Optional policy JSON to push before locking")
    p_lock.set_defaults(func=cmd_lock)

    p_maint = sub.add_parser("maintenance", help="Temporarily unlock for app installs/sign-in, or re-lock")
    p_maint.add_argument("mode", choices=["on", "off"])
    p_maint.add_argument("--minutes", type=int, default=20, help="Auto-relock timer in minutes (0 = manual)")
    p_maint.set_defaults(func=cmd_maintenance)

    p_insp = sub.add_parser("inspect-notifications", help="Dump captured Lark/Feishu notification metadata")
    p_insp.set_defaults(func=cmd_inspect_notifications)

    p_test = sub.add_parser("test-alert", help="Simulate a Lark/Feishu Buzz or Call alert on the phone")
    p_test.add_argument("--app", default="lark", help="'lark', 'feishu', or package name")
    p_test.add_argument("--type", choices=["buzz", "call"], default="buzz")
    p_test.add_argument("--title", default=None)
    p_test.add_argument("--body", default=None)
    p_test.add_argument("--channel", default=None)
    p_test.set_defaults(func=cmd_test_alert)

    p_verify = sub.add_parser(
        "verify",
        help="Run live device checks (Device Owner, Accessibility Guard, Notification Listener, Buzz/Call simulation)",
    )
    p_verify.add_argument("--policy", help="Optional policy JSON to inspect installed allowlist entries")
    p_verify.set_defaults(func=cmd_verify)

    p_unprov = sub.add_parser("unprovision", help="Restore all hidden apps and cleanly remove Device Owner")
    p_unprov.set_defaults(func=cmd_unprovision)

    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        return args.func(args)
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())

