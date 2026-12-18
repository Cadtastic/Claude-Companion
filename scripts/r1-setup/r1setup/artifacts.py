"""Download, verify and unpack the files that end up on the device.

Verification policy:
- A digest in the configuration is authoritative. A mismatch stops the run.
- With no digest, the script prints the file's SHA-256 and SHA-1 and the page
  where the publisher shows them, and you must type `matches`. The accepted
  SHA-256 is remembered, so the same file is never asked about twice and a
  later change to it is caught.
"""

from __future__ import annotations

import gzip
import hashlib
import os
import shutil
from pathlib import Path

from r1setup.config import Artifact
from r1setup.errors import Aborted, SetupError
from r1setup.ports import Console, Downloader, StateStore

_CHUNK = 1024 * 1024
_CONFIRM_WORD = "matches"


def file_digests(path: Path) -> dict[str, str]:
    sha256, sha1 = hashlib.sha256(), hashlib.sha1()  # noqa: S324 - sha1 only compared, see module doc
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
                f"{path} changed since it was verified. Delete it and run "
                "'--redo downloads' to fetch it again."
            )
        return path

    def _describe(self, artifact: Artifact, archive: Path) -> None:
        source = artifact.url or f"a manual download from {artifact.source_page}"
        pin = "the digest in the configuration" if artifact.pinned else "a digest you confirm"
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
        digests = file_digests(archive)
        remembered = self._state.get(self._key(artifact, "sha256"))
        expected = {"sha256": artifact.sha256 or remembered or "", "sha1": artifact.sha1}
        checked = [kind for kind in ("sha256", "sha1") if expected[kind]]

        for kind in checked:
            if digests[kind] != expected[kind]:
                rejected = archive.with_name(archive.name + ".rejected")
                os.replace(archive, rejected)
                raise SetupError(
                    f"{artifact.name}: {kind} does not match.\n"
                    f"  expected {expected[kind]}\n  actual   {digests[kind]}\n"
                    f"The file was moved to {rejected.name} and will not be used. "
                    "Run again to download a fresh copy; if it still fails, the "
                    "publisher released a new file and the configuration needs updating."
                )
        if checked:
            self._console.info(f"{artifact.name}: {' and '.join(checked)} verified.")
        else:
            self._confirm_by_hand(artifact, digests)
        self._state.set(self._key(artifact, "sha256"), digests["sha256"])
        if artifact.unpack == "none":
            self._state.set(self._key(artifact, "usableSha256"), digests["sha256"])

    def _confirm_by_hand(self, artifact: Artifact, digests: dict[str, str]) -> None:
        message = (
            f"{artifact.name} has no pinned checksum, so compare it yourself.\n"
            f"  file    {artifact.file_name}\n"
            f"  SHA-256 {digests['sha256']}\n"
            f"  SHA-1   {digests['sha1']}\n"
            f"Compare with the value the publisher shows at:\n  {artifact.source_page}"
        )
        if not self._console.confirm_typed(message, _CONFIRM_WORD):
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
