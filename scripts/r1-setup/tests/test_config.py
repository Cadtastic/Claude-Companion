from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

from r1setup.config import deep_merge, is_hostname, load_config, parse_config
from r1setup.errors import SetupError
from tests.fakes import SETUP_JSON, raw_config


class ConfigTest(unittest.TestCase):
    def test_shipped_defaults_are_valid(self) -> None:
        config = load_config([SETUP_JSON])
        self.assertEqual(config.density, 180)
        self.assertEqual(config.gsi.unpacked_name, config.gsi.file_name[:-3])
        self.assertTrue(config.hardening.settings)

    def test_local_file_overrides_and_missing_one_is_skipped(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            local = Path(folder) / "setup.local.json"
            local.write_text(json.dumps({"device": {"density": 200}}), encoding="utf-8")
            config = load_config([SETUP_JSON, Path(folder) / "absent.json", local])
        self.assertEqual(config.density, 200)
        self.assertEqual(config.boot_timeout_minutes, 25)

    def test_deep_merge_replaces_lists(self) -> None:
        self.assertEqual(deep_merge({"a": {"b": 1, "c": [1]}}, {"a": {"c": [2]}}),
                         {"a": {"b": 1, "c": [2]}})

    def test_rejects_unsafe_values(self) -> None:
        bad = {
            "gsi__url": "http://example.org/x.img.gz",
            "gsi__fileName": "../x.img.gz",
            "gsi__sha256": "abc",
            "mtkclient__ref": "--upload-pack=evil",
            "launcher__package": "x; rm -rf /",
            "hardening__privateDnsHostname": "dns.example; reboot",
            "hardening__disablePackages": ["com.example; reboot"],
            "hardening__settings": [
                {"namespace": "global", "key": "adb_enabled", "value": "1; reboot"}
            ],
            "device__density": 9000,
        }
        for key, value in bad.items():
            with self.subTest(key=key), self.assertRaises(SetupError):
                parse_config(raw_config(**{key: value}))

    def test_missing_section_is_reported(self) -> None:
        raw = raw_config()
        del raw["gsi"]
        with self.assertRaises(SetupError):
            parse_config(raw)

    def test_hostnames(self) -> None:
        self.assertTrue(is_hostname("dns.quad9.net"))
        self.assertFalse(is_hostname("not a host"))
        self.assertFalse(is_hostname("localhost"))


if __name__ == "__main__":
    unittest.main()
