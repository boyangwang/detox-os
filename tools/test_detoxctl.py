import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import detoxctl  # noqa: E402


class DetoxCtlTests(unittest.TestCase):
    def test_example_policy_is_valid(self):
        example_path = Path(__file__).resolve().parent.parent / "config" / "policy.example.json"
        data = json.loads(example_path.read_text(encoding="utf-8"))
        errors = detoxctl.validate_policy_dict(data)
        self.assertEqual(errors, [])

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


if __name__ == "__main__":
    unittest.main()
