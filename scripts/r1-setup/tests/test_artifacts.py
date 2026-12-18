from __future__ import annotations

import gzip
import hashlib
import tempfile
import unittest
from dataclasses import replace
from pathlib import Path

from r1setup.adapters import MemoryStateStore
from r1setup.artifacts import ArtifactStore
from r1setup.config import Artifact
from r1setup.errors import Aborted, SetupError
from r1setup.apksig import format_fingerprint
from tests.apk_builder import build_apk
from tests.fakes import FakeConsole, FakeDownloader

URL = "https://example.org/app.apk"
PAYLOAD = b"apk bytes"
SHA256 = hashlib.sha256(PAYLOAD).hexdigest()
APP = Artifact("app", "App", URL, "app.apk", "", "", "https://example.org/")


class ArtifactStoreTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self._tmp.cleanup)
        self.folder = Path(self._tmp.name)
        self.state = MemoryStateStore()
        self.downloader = FakeDownloader({URL: PAYLOAD})

    def store(self, console: FakeConsole) -> ArtifactStore:
        return ArtifactStore(self.folder, self.downloader, console, self.state, dry_run=False)

    def test_pinned_digest_that_matches_needs_no_prompt(self) -> None:
        console = FakeConsole()
        path = self.store(console).obtain(replace(APP, sha256=SHA256))
        self.assertEqual(path.read_bytes(), PAYLOAD)
        self.assertEqual(console.typed_prompts, [])

    def test_pinned_digest_mismatch_rejects_the_file(self) -> None:
        with self.assertRaises(SetupError):
            self.store(FakeConsole()).obtain(replace(APP, sha256="0" * 64))
        self.assertFalse((self.folder / "app.apk").exists())
        self.assertTrue((self.folder / "app.apk.rejected").exists())

    def test_sha1_pin_is_checked(self) -> None:
        with self.assertRaises(SetupError):
            self.store(FakeConsole()).obtain(replace(APP, sha1="0" * 40))

    def test_unpinned_file_needs_typed_confirmation(self) -> None:
        with self.assertRaises(Aborted):
            self.store(FakeConsole(typed=["nope"])).obtain(APP)
        with self.assertRaises(SetupError):
            self.store(FakeConsole()).verified_usable_path(APP)

    def test_confirmed_digest_is_remembered(self) -> None:
        self.store(FakeConsole(typed=["matches"])).obtain(APP)
        second = FakeConsole()
        self.store(second).obtain(APP)
        self.assertEqual(second.typed_prompts, [])
        self.assertEqual(self.downloader.fetched, [URL])

    def test_a_changed_file_is_flagged_and_must_be_confirmed_again(self) -> None:
        self.store(FakeConsole(typed=["matches"])).obtain(APP)
        (self.folder / "app.apk").write_bytes(b"a newer release, or tampering")
        declined = FakeConsole()
        with self.assertRaises(Aborted):
            self.store(declined).obtain(APP)
        self.assertIn("DIFFERENT", declined.typed_prompts[0][0])
        with self.assertRaises(SetupError):
            self.store(FakeConsole()).verified_usable_path(APP)

    def test_prompt_shows_the_signing_certificate_of_an_apk(self) -> None:
        certificate = b"certificate-der"
        self.downloader.payloads[URL] = build_apk(v2=[certificate])
        console = FakeConsole(typed=["matches"])
        self.store(console).obtain(APP)
        shown = format_fingerprint(hashlib.sha256(certificate).hexdigest())
        self.assertIn(shown, console.typed_prompts[0][0])

    def test_pinned_signing_certificate(self) -> None:
        certificate = b"certificate-der"
        fingerprint = hashlib.sha256(certificate).hexdigest()
        self.downloader.payloads[URL] = build_apk(v2=[certificate], v3=[certificate])
        console = FakeConsole()
        self.store(console).obtain(replace(APP, signing_cert_sha256=fingerprint))
        self.assertEqual(console.typed_prompts, [])

        (self.folder / "app.apk").unlink()
        self.downloader.payloads[URL] = build_apk(v2=[b"someone else"])
        with self.assertRaises(SetupError):
            self.store(FakeConsole()).obtain(replace(APP, signing_cert_sha256=fingerprint))
        self.assertTrue((self.folder / "app.apk.rejected").exists())

    def test_pinned_certificate_rejects_an_unsigned_file(self) -> None:
        with self.assertRaises(SetupError):
            self.store(FakeConsole(typed=["matches"])).obtain(
                replace(APP, signing_cert_sha256="a" * 64)
            )

    def test_usable_file_is_rechecked_before_use(self) -> None:
        store = self.store(FakeConsole(typed=["matches"]))
        path = store.obtain(APP)
        self.assertEqual(store.verified_usable_path(APP), path)
        path.write_bytes(b"tampered")
        with self.assertRaises(SetupError):
            store.verified_usable_path(APP)

    def test_gzip_is_unpacked_once_and_its_output_recorded(self) -> None:
        image = b"system image" * 1000
        url = "https://example.org/gsi.img.gz"
        packed = gzip.compress(image)
        self.downloader.payloads[url] = packed
        gsi = Artifact("gsi", "GSI", url, "gsi.img.gz", hashlib.sha256(packed).hexdigest(), "",
                       "", unpack="gz")
        store = self.store(FakeConsole())
        path = store.obtain(gsi)
        self.assertEqual(path.name, "gsi.img")
        self.assertEqual(path.read_bytes(), image)
        self.assertEqual(store.verified_usable_path(gsi), path)

    def test_manual_download_pauses_and_fails_if_still_missing(self) -> None:
        console = FakeConsole()
        with self.assertRaises(SetupError):
            self.store(console).obtain(replace(APP, url=""))
        self.assertEqual(len(console.pauses), 1)

    def test_dry_run_touches_nothing(self) -> None:
        store = ArtifactStore(self.folder, self.downloader, FakeConsole(), self.state, dry_run=True)
        store.obtain(APP)
        self.assertEqual(self.downloader.fetched, [])
        self.assertEqual(list(self.folder.iterdir()), [])


if __name__ == "__main__":
    unittest.main()
