"""Read the signing certificate out of an APK (APK Signature Scheme v2, v3 and v3.1).

This only *reads* the certificate; it does not check the signature. Android
checks the signature against that certificate when the APK is installed, so
"certificate matches a pinned fingerprint" plus "Android accepted the install"
together prove who signed the file.

To stay sound, the end-of-central-directory record is located the same way
Android locates it, and every signature scheme present must name the same
single certificate. Anything else is reported as "cannot tell".
"""

from __future__ import annotations

import hashlib
import struct
from pathlib import Path
from typing import Iterator

_EOCD_MAGIC = b"PK\x05\x06"
_EOCD_SIZE = 22
_MAX_COMMENT = 0xFFFF
_BLOCK_MAGIC = b"APK Sig Block 42"
_SCHEME_IDS = (0x7109871A, 0xF05368C0, 0x1B93AD61)  # v2, v3, v3.1
_MAX_BLOCK = 64 * 1024 * 1024


def signing_cert_sha256(apk: Path) -> str | None:
    """SHA-256 of the APK's one signing certificate, or None if that cannot be established."""
    try:
        fingerprints = _fingerprints(apk)
    except (OSError, ValueError, struct.error, StopIteration):
        return None
    return next(iter(fingerprints)) if len(fingerprints) == 1 else None


def format_fingerprint(hex_digest: str) -> str:
    """AB:CD:... as publishers usually print it."""
    upper = hex_digest.upper()
    return ":".join(upper[i : i + 2] for i in range(0, len(upper), 2))


def normalise_fingerprint(text: str) -> str:
    return text.replace(":", "").replace(" ", "").strip().lower()


def _fingerprints(apk: Path) -> set[str]:
    with apk.open("rb") as handle:
        handle.seek(0, 2)
        size = handle.tell()
        tail_size = min(size, _EOCD_SIZE + _MAX_COMMENT)
        handle.seek(size - tail_size)
        tail = handle.read(tail_size)
        central_directory = _central_directory_offset(tail)
        if central_directory < 32 or central_directory > size:
            raise ValueError("no room for a signing block")
        handle.seek(central_directory - 24)
        footer = handle.read(24)
        if footer[8:] != _BLOCK_MAGIC:
            raise ValueError("no APK signing block")
        (block_size,) = struct.unpack("<Q", footer[:8])
        if block_size < 24 or block_size > _MAX_BLOCK or block_size + 8 > central_directory:
            raise ValueError("bad signing block size")
        handle.seek(central_directory - block_size - 8)
        block = handle.read(block_size + 8)
    if struct.unpack("<Q", block[:8])[0] != block_size:
        raise ValueError("signing block sizes disagree")

    found: set[str] = set()
    schemes = 0
    for pair_id, value in _pairs(block[8:-24]):
        if pair_id in _SCHEME_IDS:
            schemes += 1
            found.update(_scheme_certificates(value))
    if schemes == 0:
        raise ValueError("no v2 or v3 signature")
    return found


def _central_directory_offset(tail: bytes) -> int:
    # Same search as Android: the record nearest the end whose comment length fits exactly.
    for comment in range(0, min(_MAX_COMMENT, len(tail) - _EOCD_SIZE) + 1):
        start = len(tail) - _EOCD_SIZE - comment
        if tail[start : start + 4] == _EOCD_MAGIC:
            if struct.unpack("<H", tail[start + 20 : start + 22])[0] == comment:
                return struct.unpack("<I", tail[start + 16 : start + 20])[0]
    raise ValueError("not a zip file")


def _pairs(data: bytes) -> Iterator[tuple[int, bytes]]:
    offset = 0
    while offset < len(data):
        (length,) = struct.unpack_from("<Q", data, offset)
        offset += 8
        if length < 4 or offset + length > len(data):
            raise ValueError("bad signing block entry")
        (pair_id,) = struct.unpack_from("<I", data, offset)
        yield pair_id, data[offset + 4 : offset + length]
        offset += length


def _chunks(data: bytes) -> Iterator[bytes]:
    """A sequence of uint32-length-prefixed byte strings."""
    offset = 0
    while offset < len(data):
        (length,) = struct.unpack_from("<I", data, offset)
        offset += 4
        if offset + length > len(data):
            raise ValueError("bad length prefix")
        yield data[offset : offset + length]
        offset += length


def _scheme_certificates(value: bytes) -> set[str]:
    signers = list(_chunks(next(_chunks(value))))
    if not signers:
        raise ValueError("no signers")
    found = set()
    for signer in signers:
        signed_data = next(_chunks(signer))
        # signed data: digests, then certificates (the first one is the signer's own).
        fields = _chunks(signed_data)
        next(fields)
        certificates = list(_chunks(next(fields)))
        if not certificates:
            raise ValueError("signer without a certificate")
        found.add(hashlib.sha256(certificates[0]).hexdigest())
    return found
