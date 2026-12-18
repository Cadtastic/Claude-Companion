"""Builds a zip with an APK Signing Block, for tests. The signatures are not real."""

from __future__ import annotations

import io
import struct
import zipfile
from typing import Sequence

V2, V3, V31 = 0x7109871A, 0xF05368C0, 0x1B93AD61
_MAGIC = b"APK Sig Block 42"


def _prefixed(data: bytes) -> bytes:
    return struct.pack("<I", len(data)) + data


def _signer(certificate: bytes, v3: bool) -> bytes:
    digests = _prefixed(_prefixed(struct.pack("<I", 0x0103) + _prefixed(b"digest")))
    certificates = _prefixed(_prefixed(certificate) + _prefixed(b"an intermediate"))
    signed = digests + certificates
    if v3:
        signed += struct.pack("<II", 28, 2**31 - 1)
    signed += _prefixed(b"")
    signer = _prefixed(signed)
    if v3:
        signer += struct.pack("<II", 28, 2**31 - 1)
    return signer + _prefixed(b"signatures") + _prefixed(b"public key")


def _scheme(certificates: Sequence[bytes], v3: bool) -> bytes:
    return _prefixed(b"".join(_prefixed(_signer(c, v3)) for c in certificates))


def build_apk(
    *,
    v2: Sequence[bytes] | None = None,
    v3: Sequence[bytes] | None = None,
    v31: Sequence[bytes] | None = None,
    comment: bytes = b"",
) -> bytes:
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w") as archive:
        archive.writestr("AndroidManifest.xml", "manifest")
        archive.comment = comment
    data = buffer.getvalue()
    pairs = b""
    for scheme_id, certificates, is_v3 in ((V2, v2, False), (V3, v3, True), (V31, v31, True)):
        if certificates is not None:
            value = _scheme(certificates, is_v3)
            pairs += struct.pack("<QI", len(value) + 4, scheme_id) + value
    if not pairs:
        return data
    # An unrelated entry, as real APKs carry (padding, source stamp).
    pairs += struct.pack("<QI", 4 + 3, 0x42726577) + b"pad"
    size = len(pairs) + 24
    block = struct.pack("<Q", size) + pairs + struct.pack("<Q", size) + _MAGIC

    eocd = len(data) - 22 - len(comment)
    (directory,) = struct.unpack_from("<I", data, eocd + 16)
    patched = bytearray(data[:directory] + block + data[directory:])
    struct.pack_into("<I", patched, eocd + len(block) + 16, directory + len(block))
    return bytes(patched)
