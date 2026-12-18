"""Download, verify and unpack the files that end up on the device.

Verification policy:
- A digest or APK signing-certificate fingerprint in the configuration is
  authoritative. A mismatch stops the run and the file is set aside.
- With nothing pinned, the script prints the file's SHA-256 and SHA-1, the
  APK's signing-certificate fingerprint, and the page where the publisher
  shows one of them. You compare and type `matches`. The accepted SHA-256 is
  remembered, so the same file is never asked about twice, and a file that
  later differs is shown as changed and must be confirmed again.
"""

from __future__ import annotations

import gzip
import hashlib
import os
import shutil
from pathlib import Path

from r1setup.apksig import format_fingerprint, signing_cert_sha256
from r1setup.config import Artifact
from r1setup.errors import Aborted, SetupError
from r1setup.ports import Console, Downloader, StateStore

_CHUNK = 1024 * 1024
_CONFIRM_WORD = "matches"


def file_digests(path: Path) -> dict[str, str]:
    # SHA-1 is only compared with what a publisher shows; SHA-256 is what gets remembered.
    sha256, sha1 = hashlib.sha256(), hashlib.sha1()  # noqa: S324
    with path.open("rb") as handle:
        while chunk := handle.read(_CHUNK):
            sha256.update(chunk)
            sha1.update(chunk)
    return {"sha256": sha256.hexdigest(), "sha1": sha1.hexdigest()}


class ArtifactStore:
    def __init__(
        self,
        folder: Path,
        downloader: Downloader,
        console: Console,
        state: StateStore,
        *,
        dry_run: bool,
    ) -> None:
        self._folder = folder
        self._downloader = downloader
        self._console = console
        self._state = state
        self._dry_run = dry_run

    def path_of(self, artifact: Artifact) -> Path:
        return self._folder / artifact.file_name

    def usable_path_of(self, artifact: Artifact) -> Path:
        """The file that gets flashed or installed (the unpacked one, if any)."""
        return self._folder / artifact.unpacked_name

    def obtain(self, artifact: Artifact) -> Path:
        """Make sure the artifact is downloaded, verified and unpacked. Safe to repeat."""
        archive = self.path_of(artifact)
        if self._dry_run:
            self._describe(artifact, archive)
            return self.usable_path_of(artifact)
        if not archive.exists():
            self._download(artifact, archive)
        self._verify(artifact, archive)
        if artifact.unpack == "gz":
            self._unpack(artifact, archive)
        return self.usable_path_of(artifact)

    def verified_usable_path(self, artifact: Artifact) -> Path:
        """Re-check the usable file against the digest recorded when it was prepared."""
        path = self.usable_path_of(artifact)
        if self._dry_run:
            return path
        expected = self._state.get(self._key(artifact, "usableSha256"))
        if not path.is_file() or not expected:
            raise SetupError(
                f"{artifact.name} is not prepared yet. Run the 'downloads' phase first."
            )
        self._console.info(f"Checking {path.name} again before use...")
        if file_digests(path)["sha256"] != expected:
            raise SetupError(
                f"{path} changed since it was verified. Run '--redo downloads' to check it again."
            )
        return path

    def _describe(self, artifact: Artifact, archive: Path) -> None:
        source = artifact.url or f"a manual download from {artifact.source_page}"
        pin = "what is pinned in the configuration" if artifact.pinned else "a value you confirm"
        self._console.info(
            f"[dry-run] would get {artifact.name} from {source} to {archive}, "
            f"then verify it against {pin}."
        )

    def _download(self, artifact: Artifact, archive: Path) -> None:
        if not artifact.url:
            self._console.pause(
                f"{artifact.name} has no direct download address.\n"
                f"Download it from {artifact.source_page}\n"
                f"and save it as:\n  {archive}"
            )
            if not archive.exists():
                raise SetupError(f"{archive} is still missing.")
            return
        self._console.info(f"Downloading {artifact.name}...")
        self._downloader.fetch(artifact.url, archive)

    def _verify(self, artifact: Artifact, archive: Path) -> None:
        actual = dict(file_digests(archive))
        if artifact.is_apk:
            actual["signing certificate"] = signing_cert_sha256(archive) or ""
        pinned = {
            "sha256": artifact.sha256,
            "sha1": artifact.sha1,
            "signing certificate": artifact.signing_cert_sha256,
        }
        checked = [kind for kind, value in pinned.items() if value]
        for kind in checked:
            if actual.get(kind, "") != pinned[kind]:
                self._reject(artifact, archive, kind, pinned[kind], actual.get(kind, ""))

        remembered = self._state.get(self._key(artifact, "sha256"))
        if checked:
            self._console.info(f"{artifact.name}: {' and '.join(checked)} verified.")
        elif remembered == actual["sha256"]:
            self._console.info(f"{artifact.name}: same file you confirmed before.")
        else:
            self._confirm_by_hand(artifact, actual, changed=bool(remembered))
        self._state.set(self._key(artifact, "sha256"), actual["sha256"])
        if artifact.unpack == "none":
            self._state.set(self._key(artifact, "usableSha256"), actual["sha256"])

    def _reject(self, artifact: Artifact, archive: Path, kind: str, want: str, got: str) -> None:
        rejected = archive.with_name(archive.name + ".rejected")
        os.replace(archive, rejected)
        raise SetupError(
            f"{artifact.name}: {kind} does not match the configuration.\n"
            f"  expected {want}\n  actual   {got or '(could not be read)'}\n"
            f"The file was moved to {rejected.name} and will not be used. Run again to "
            "download a fresh copy. If it still fails, the publisher released a new file; "
            "check the new value on their page before changing the configuration."
        )

    def _confirm_by_hand(self, artifact: Artifact, actual: dict[str, str], *, changed: bool) -> None:
        lines = []
        if changed:
            lines.append(
                f"{artifact.name} is DIFFERENT from the file you confirmed before. That is "
                "expected after the publisher releases a new version, and suspicious otherwise."
            )
        lines += [
            f"{artifact.name} has nothing pinned in the configuration, so compare it yourself.",
            f"  file    {artifact.file_name}",
            f"  SHA-256 {actual['sha256']}",
            f"  SHA-1   {actual['sha1']}",
        ]
        if artifact.is_apk:
            certificate = actual.get("signing certificate")
            shown = (
                format_fingerprint(certificate)
                if certificate
                else "(not established: no v2/v3 signature, or more than one signing key)"
            )
            lines.append(f"  signing certificate SHA-256\n          {shown}")
        lines.append(
            "Compare with whichever of these the publisher shows (a file checksum, or the "
            f"signing certificate fingerprint for an app) at:\n  {artifact.source_page}"
        )
        if not self._console.confirm_typed("\n".join(lines), _CONFIRM_WORD):
            raise Aborted(f"{artifact.name} was not confirmed, so it will not be used.")

    def _unpack(self, artifact: Artifact, archive: Path) -> None:
        target = self.usable_path_of(artifact)
        archive_digest = self._state.get(self._key(artifact, "sha256"))
        if target.exists() and self._state.get(self._key(artifact, "unpackedFrom")) == archive_digest:
            return
        self._console.info(f"Unpacking {archive.name} (this takes a minute)...")
        part = target.with_name(target.name + ".part")
        try:
            with gzip.open(archive, "rb") as source, part.open("wb") as destination:
                shutil.copyfileobj(source, destination, _CHUNK)
        except (OSError, EOFError) as error:
            part.unlink(missing_ok=True)
            raise SetupError(f"Could not unpack {archive.name}: {error}") from error
        os.replace(part, target)
        self._state.set(self._key(artifact, "usableSha256"), file_digests(target)["sha256"])
        self._state.set(self._key(artifact, "unpackedFrom"), archive_digest)

    @staticmethod
    def _key(artifact: Artifact, name: str) -> str:
        return f"artifact.{artifact.id}:{artifact.file_name}.{name}"
