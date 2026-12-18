from __future__ import annotations

import hashlib
import struct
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

    def test_a_v31_block_alone_does_not_count(self) -> None:
        # Android skips a v3.1 block whose signers do not target the device and then
        # falls back to older schemes, so v3.1 by itself establishes nothing.
        self.assertIsNone(self.read(build_apk(v31=[CERT])))
        self.assertEqual(self.read(build_apk(v3=[CERT], v31=[CERT])), FINGERPRINT)
        self.assertIsNone(self.read(build_apk(v3=[CERT], v31=[b"rotated"])))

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

    def test_files_android_would_not_treat_as_v2_signed_give_no_answer(self) -> None:
        signed = bytearray(build_apk(v2=[CERT], v3=[CERT]))
        end = len(signed) - 22
        # Central directory size one byte short: Android ignores the block and falls back
        # to the JAR signature, so the block's certificate must not be reported.
        short = bytearray(signed)
        struct.pack_into("<I", short, end + 12, struct.unpack_from("<I", short, end + 12)[0] - 1)
        self.assertIsNone(self.read(bytes(short)))
        # A ZIP64 locator directly before the end record.
        directory = struct.unpack_from("<I", signed, end + 16)[0]
        locator = b"PK\x06\x07" + b"\0" * 16
        zip64 = bytearray(signed[:end] + locator + signed[end:])
        struct.pack_into("<I", zip64, end + len(locator) + 12, end + len(locator) - directory)
        self.assertIsNone(self.read(bytes(zip64)))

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
