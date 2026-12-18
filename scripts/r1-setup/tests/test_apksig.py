from __future__ import annotations

import hashlib
import tempfile
import unittest
import zipfile
from pathlib import Path

from r1setup.apksig import format_fingerprint, normalise_fingerprint, signing_cert_sha256
from tests.apk_builder import build_apk

CERT = b"the signer's certificate"
FINGERPRINT = hashlib.sha256(CERT).hexdigest()


class ApkSigTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self._tmp.cleanup)
        self.path = Path(self._tmp.name) / "app.apk"

    def read(self, data: bytes) -> str | None:
        self.path.write_bytes(data)
        return signing_cert_sha256(self.path)

    def test_reads_each_scheme(self) -> None:
        self.assertEqual(self.read(build_apk(v2=[CERT])), FINGERPRINT)
        self.assertEqual(self.read(build_apk(v3=[CERT])), FINGERPRINT)
        self.assertEqual(self.read(build_apk(v2=[CERT], v3=[CERT], v31=[CERT])), FINGERPRINT)

    def test_built_file_is_still_a_valid_zip(self) -> None:
        self.path.write_bytes(build_apk(v2=[CERT], comment=b"hello"))
        with zipfile.ZipFile(self.path) as archive:
            self.assertEqual(archive.read("AndroidManifest.xml"), b"manifest")
        self.assertEqual(signing_cert_sha256(self.path), FINGERPRINT)

    def test_disagreeing_schemes_or_signers_give_no_answer(self) -> None:
        self.assertIsNone(self.read(build_apk(v2=[CERT], v3=[b"another"])))
        self.assertIsNone(self.read(build_apk(v2=[CERT, b"second signer"])))

    def test_end_record_is_chosen_the_way_android_chooses_it(self) -> None:
        decoy = build_apk(v2=[b"attacker"])[-22:]
        # A record inside the comment whose own comment length does not reach the end of the
        # file is not the end record, so the real one is used.
        self.assertEqual(self.read(build_apk(v2=[CERT], comment=decoy + b"x")), FINGERPRINT)
        # One that does reach the end is the record Android would use too. It points
        # somewhere without a signing block, so there is no answer rather than a wrong one.
        self.assertIsNone(self.read(build_apk(v2=[CERT], comment=decoy)))

    def test_unsigned_truncated_or_other_files_give_no_answer(self) -> None:
        self.assertIsNone(self.read(build_apk()))
        self.assertIsNone(self.read(b"not a zip"))
        self.assertIsNone(self.read(b""))
        signed = build_apk(v2=[CERT])
        self.assertIsNone(self.read(signed[: len(signed) // 2]))
        for position in range(60, len(signed) - 80, 7):
            damaged = bytearray(signed)
            damaged[position] ^= 0xFF
            self.read(bytes(damaged))  # must never raise

    def test_fingerprint_formats(self) -> None:
        self.assertEqual(format_fingerprint("ab01"), "AB:01")
        self.assertEqual(normalise_fingerprint(" AB:01 cd "), "ab01cd")


if __name__ == "__main__":
    unittest.main()
