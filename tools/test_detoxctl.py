import json
import ssl
import subprocess
import sys
import tempfile
import unittest
import urllib.error
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import detoxctl  # noqa: E402


class DetoxCtlTests(unittest.TestCase):
    def test_example_policy_is_valid_and_contains_user_allowlist(self):
        example_path = Path(__file__).resolve().parent.parent / "config" / "policy.example.json"
        data = json.loads(example_path.read_text(encoding="utf-8"))
        errors = detoxctl.validate_policy_dict(data)
        self.assertEqual(errors, [])

        pkg_names = {entry["packageName"] for entry in data.get("allowedApps", [])}
        expected_pkgs = {
            "com.teslamotors.tesla",
            "com.innovatise.fitnessfirst",
            "com.flg.kubofitapp.ff",
            "com.openai.chatgpt",
            "ai.x.grok",
            "ai.x.grok.bot",
            "com.google.android.apps.bard",
            "com.anthropic.claude",
            "com.google.android.apps.maps",
        }
        self.assertTrue(expected_pkgs.issubset(pkg_names))

        urls = [site["url"] for site in data.get("allowedWebsites", [])]
        self.assertEqual(urls, ["https://www.app.rekoop.asia/"])

        utils = data.get("defaultUtilities", {})
        for key in ("calculator", "camera", "sms", "phone", "contacts", "maps"):
            self.assertTrue(utils.get(key))

        notif_pkgs = {rule["packageName"] for rule in data.get("notificationOnlyApps", [])}
        self.assertEqual(notif_pkgs, {detoxctl.LARK_PACKAGE, detoxctl.FEISHU_PACKAGE})

    def test_resolve_apk_path_prefers_explicit_then_local_then_download(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            explicit_apk = tmp / "custom.apk"
            explicit_apk.write_bytes(b"apk")
            self.assertEqual(detoxctl.resolve_apk_path(str(explicit_apk), False), explicit_apk)

            downloaded_apk = tmp / detoxctl.RELEASE_APK_FILENAME

            orig_default = detoxctl.default_apk_path
            orig_cached = detoxctl.cached_release_apk_path
            orig_dl = detoxctl.download_release_apk
            calls: list[bool] = []
            try:
                detoxctl.default_apk_path = lambda: None
                detoxctl.cached_release_apk_path = lambda: downloaded_apk

                def fake_download(dest=None, url=detoxctl.RELEASE_APK_URL):
                    calls.append(True)
                    target = dest or downloaded_apk
                    target.write_bytes(b"downloaded-apk")
                    return target

                detoxctl.download_release_apk = fake_download
                resolved = detoxctl.resolve_apk_path(None, False)
                self.assertEqual(resolved, downloaded_apk)
                self.assertEqual(len(calls), 1)
            finally:
                detoxctl.default_apk_path = orig_default
                detoxctl.cached_release_apk_path = orig_cached
                detoxctl.download_release_apk = orig_dl

    def test_run_device_verification_checks_owner_lockdown_guards_and_alerts(self):
        class FakeProc:
            def __init__(self, stdout: str):
                self.stdout = stdout
                self.stderr = ""
                self.returncode = 0

        class FakeClient:
            def __init__(
                self,
                fail_chat_suppression: bool = False,
                unpin_home: bool = False,
                leak_lark_lock_task: bool = False,
            ):
                self.fail_chat_suppression = fail_chat_suppression
                self.unpin_home = unpin_home
                self.leak_lark_lock_task = leak_lark_lock_task

            def shell(self, cmd: str, check: bool = True):
                if cmd == "dumpsys device_policy":
                    lt_pkgs = ["com.detoxos", detoxctl.TESLA_PACKAGE]
                    if self.leak_lark_lock_task:
                        lt_pkgs.append(detoxctl.LARK_PACKAGE)
                    return FakeProc(
                        f"Device Owner: ComponentInfo{{{detoxctl.ADMIN_COMPONENT}}}\n"
                        f"mLockTaskPackages:\n  User 0: [{', '.join(lt_pkgs)}]\n"
                    )
                if "resolve-activity" in cmd and "HOME" in cmd:
                    if self.unpin_home:
                        return FakeProc("priority=0\ncom.miui.home/.launcher.Launcher")
                    return FakeProc("priority=1000\ncom.detoxos/.ui.LauncherActivity")
                if cmd == "dumpsys user":
                    return FakeProc(
                        "Restrictions:\n"
                        "  no_install_apps\n"
                        "  no_uninstall_apps\n"
                        "  no_safe_boot\n"
                        "  no_factory_reset\n"
                    )
                if cmd == "settings get secure enabled_notification_listeners":
                    return FakeProc(detoxctl.LISTENER_COMPONENT)
                if cmd == "settings get secure enabled_accessibility_services":
                    return FakeProc(detoxctl.ACCESSIBILITY_COMPONENT)
                if cmd == "dumpsys deviceidle whitelist":
                    return FakeProc(
                        "\n".join([
                            "system-excidle,com.detoxos,10001",
                            f"user,{detoxctl.LARK_PACKAGE},10002",
                            f"user,{detoxctl.FEISHU_PACKAGE},10003",
                            f"user,{detoxctl.TESLA_PACKAGE},10004",
                        ])
                    )
                if cmd.startswith("pm path "):
                    pkg = cmd.split()[-1].strip("'")
                    if pkg in ("com.detoxos", detoxctl.LARK_PACKAGE, detoxctl.FEISHU_PACKAGE, detoxctl.TESLA_PACKAGE):
                        return FakeProc(f"package:/data/app/{pkg}/base.apk")
                    return FakeProc("")
                return FakeProc("")

            def send_admin_command(self, command: str, string_extras=None, int_extras=None):
                if command == "STATUS":
                    return {"ok": True, "isLocked": True, "allowedAppCount": 9, "allowedWebsiteCount": 1}
                if command == "SIMULATE_ALERT":
                    pkg = (string_extras or {}).get("alert_package")
                    channel = (string_extras or {}).get("alert_channel")
                    cat = (string_extras or {}).get("alert_category")
                    if channel == "im_message_default":
                        decision = "URGENT_BUZZ" if self.fail_chat_suppression else "SUPPRESSED"
                        return {"ok": True, "decision": decision}
                    if pkg == detoxctl.LARK_PACKAGE and channel == "buzz_urgent_channel":
                        return {"ok": True, "decision": "URGENT_BUZZ"}
                    if pkg == detoxctl.FEISHU_PACKAGE and cat == "call":
                        return {"ok": True, "decision": "URGENT_CALL"}
                return {"ok": True}

        passed, results = detoxctl.run_device_verification(FakeClient(), "tok")
        self.assertTrue(passed, msg=str(results))

        passed_bad, bad_results = detoxctl.run_device_verification(FakeClient(fail_chat_suppression=True), "tok")
        self.assertFalse(passed_bad)
        self.assertTrue(any(not ok and "Lark regular chat" in name for name, ok, _ in bad_results))

        passed_home, home_results = detoxctl.run_device_verification(FakeClient(unpin_home=True), "tok")
        self.assertFalse(passed_home)
        self.assertTrue(any(not ok and "Default Home" in name for name, ok, _ in home_results))

        passed_lt, lt_results = detoxctl.run_device_verification(FakeClient(leak_lark_lock_task=True), "tok")
        self.assertFalse(passed_lt)
        self.assertTrue(any(not ok and "LockTask whitelist" in name for name, ok, _ in lt_results))

    def test_validate_policy_rejects_bad_url_and_bad_regex(self):
        bad = {
            "schemaVersion": 1,
            "allowedApps": [{"packageName": "invalidpkg"}],
            "allowedWebsites": [{"label": "Bad", "url": "ftp://example.com"}],
            "notificationOnlyApps": [
                {
                    "packageName": "com.larksuite.suite",
                    "allowedTextRegexes": ["[unclosed-group"],
                }
            ],
        }
        errors = detoxctl.validate_policy_dict(bad)
        self.assertGreaterEqual(len(errors), 3)
        self.assertTrue(any("packageName" in e for e in errors))
        self.assertTrue(any("http://" in e for e in errors))
        self.assertTrue(any("Invalid regex" in e for e in errors))

    def test_parse_am_broadcast_output_handles_escaped_json(self):
        stdout = (
            "Broadcasting: Intent { act=com.detoxos.ADMIN_COMMAND cmp=com.detoxos/.dpc.AdminCommandReceiver }\n"
            'Broadcast completed: result=-1, data="{\\"ok\\":true,\\"isLocked\\":false,\\"alertCount\\":2}"\n'
        )
        code, parsed = detoxctl.parse_am_broadcast_output(stdout)
        self.assertEqual(code, -1)
        self.assertIsInstance(parsed, dict)
        self.assertTrue(parsed["ok"])
        self.assertFalse(parsed["isLocked"])
        self.assertEqual(parsed["alertCount"], 2)

    def test_build_am_broadcast_shell_cmd_escapes_quotes(self):
        cmd = detoxctl.build_am_broadcast_shell_cmd(
            "SIMULATE_ALERT",
            string_extras={"alert_title": "Bob's Buzz", "token": "abc"},
            int_extras={"minutes": 15},
        )
        self.assertIn("'SIMULATE_ALERT'", cmd)
        self.assertIn("'Bob'\\''s Buzz'", cmd)
        self.assertIn("--ei 'minutes' 15", cmd)

    def test_validate_policy_cli_subcommand(self):
        example_path = Path(__file__).resolve().parent.parent / "config" / "policy.example.json"
        rc = detoxctl.main(["validate-policy", str(example_path)])
        self.assertEqual(rc, 0)

        with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False) as tmp:
            json.dump({"schemaVersion": 99}, tmp)
            tmp_path = tmp.name
        try:
            rc_bad = detoxctl.main(["validate-policy", tmp_path])
            self.assertEqual(rc_bad, 1)
        finally:
            Path(tmp_path).unlink(missing_ok=True)

    def test_posix_shell_quote_and_token_path_sanitization(self):
        self.assertEqual(detoxctl.posix_shell_quote("a'b"), "'a'\\''b'")
        token_path = detoxctl.token_file_for_serial("ABC:123/dev")
        self.assertTrue(token_path.name.endswith(".json"))
        self.assertNotIn(":", token_path.name)
        self.assertNotIn("/", token_path.name)

    def test_download_release_apk_falls_back_to_curl_on_ssl_error(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            dest = Path(tmpdir) / "detoxos.apk"
            curl_calls: list[list[str]] = []

            orig_urlopen = detoxctl.urllib.request.urlopen
            orig_which = detoxctl.shutil.which
            orig_run = detoxctl.subprocess.run
            try:
                def fake_urlopen(url, timeout=120):
                    raise urllib.error.URLError(ssl.SSLCertVerificationError("CERTIFICATE_VERIFY_FAILED"))

                def fake_which(name):
                    return "/usr/bin/curl" if name == "curl" else None

                def fake_run(cmd, check=False):
                    curl_calls.append(cmd)
                    out_idx = cmd.index("-o") + 1
                    Path(cmd[out_idx]).write_bytes(b"apk-bytes")
                    return subprocess.CompletedProcess(cmd, 0)

                detoxctl.urllib.request.urlopen = fake_urlopen
                detoxctl.shutil.which = fake_which
                detoxctl.subprocess.run = fake_run

                result = detoxctl.download_release_apk(dest=dest, url="https://example.com/detoxos.apk")
                self.assertEqual(result, dest)
                self.assertEqual(dest.read_bytes(), b"apk-bytes")
                self.assertEqual(len(curl_calls), 1)
                self.assertNotIn("-k", curl_calls[0])
                self.assertNotIn("--insecure", curl_calls[0])
                self.assertEqual(curl_calls[0][:3], ["/usr/bin/curl", "-fL", "-o"])
            finally:
                detoxctl.urllib.request.urlopen = orig_urlopen
                detoxctl.shutil.which = orig_which
                detoxctl.subprocess.run = orig_run

    def test_run_device_verification_reads_lock_task_from_activity_activities_fallback(self):
        class FakeProc:
            def __init__(self, stdout: str):
                self.stdout = stdout
                self.stderr = ""
                self.returncode = 0

        class Android11Client:
            def __init__(self, leak_lark: bool = False):
                self.leak_lark = leak_lark

            def shell(self, cmd: str, check: bool = True):
                if cmd == "dumpsys device_policy":
                    return FakeProc(f"Device Owner: ComponentInfo{{{detoxctl.ADMIN_COMPONENT}}}\n")
                if cmd == "dumpsys activity activities":
                    pkgs = ["com.detoxos", detoxctl.TESLA_PACKAGE]
                    if self.leak_lark:
                        pkgs.append(detoxctl.LARK_PACKAGE)
                    return FakeProc(
                        "  LockTaskController:\n"
                        "    mLockTaskModeState=LOCKED\n"
                        "    mLockTaskPackages (userId:packages)=\n"
                        f"      u0:[{', '.join(pkgs)}]\n"
                    )
                if "resolve-activity" in cmd and "HOME" in cmd:
                    return FakeProc("priority=0\ncom.detoxos/.ui.LauncherActivity")
                if cmd == "dumpsys user":
                    return FakeProc("no_install_apps no_uninstall_apps no_safe_boot no_factory_reset")
                if cmd == "settings get secure enabled_notification_listeners":
                    return FakeProc(detoxctl.LISTENER_COMPONENT)
                if cmd == "settings get secure enabled_accessibility_services":
                    return FakeProc(detoxctl.ACCESSIBILITY_COMPONENT)
                if cmd == "dumpsys deviceidle whitelist":
                    return FakeProc(
                        "\n".join([
                            "system-excidle,com.detoxos,10001",
                            f"user,{detoxctl.LARK_PACKAGE},10002",
                            f"user,{detoxctl.FEISHU_PACKAGE},10003",
                            f"user,{detoxctl.TESLA_PACKAGE},10004",
                        ])
                    )
                if cmd.startswith("pm path "):
                    pkg = cmd.split()[-1].strip("'")
                    if pkg in ("com.detoxos", detoxctl.LARK_PACKAGE, detoxctl.FEISHU_PACKAGE, detoxctl.TESLA_PACKAGE):
                        return FakeProc(f"package:/data/app/{pkg}/base.apk")
                return FakeProc("")

            def send_admin_command(self, command: str, string_extras=None, int_extras=None):
                if command == "STATUS":
                    return {"ok": True, "isLocked": True, "allowedAppCount": 9, "allowedWebsiteCount": 1}
                if command == "SIMULATE_ALERT":
                    pkg = (string_extras or {}).get("alert_package")
                    channel = (string_extras or {}).get("alert_channel")
                    cat = (string_extras or {}).get("alert_category")
                    if channel == "im_message_default":
                        return {"ok": True, "decision": "SUPPRESSED"}
                    if pkg == detoxctl.LARK_PACKAGE and channel == "buzz_urgent_channel":
                        return {"ok": True, "decision": "URGENT_BUZZ"}
                    if pkg == detoxctl.FEISHU_PACKAGE and cat == "call":
                        return {"ok": True, "decision": "URGENT_CALL"}
                return {"ok": True}

        passed, results = detoxctl.run_device_verification(Android11Client(leak_lark=False), "tok")
        self.assertTrue(passed, msg=str(results))

        passed_leak, leak_results = detoxctl.run_device_verification(Android11Client(leak_lark=True), "tok")
        self.assertFalse(passed_leak)
        self.assertTrue(any(not ok and "LockTask whitelist" in name for name, ok, _ in leak_results))


if __name__ == "__main__":
    unittest.main()

