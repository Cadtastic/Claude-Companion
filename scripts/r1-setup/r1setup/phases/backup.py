"""Read every stock partition except userdata with mtkclient."""

from __future__ import annotations

import json
from pathlib import Path

from r1setup.artifacts import file_digests
from r1setup.context import Context
from r1setup.errors import SetupError

VBMETA = "vbmeta_a.bin"
BOOT = "boot_a.bin"
_MANIFEST = "sha256-manifest.json"
_VBMETA_MAGIC = b"AVB0"


def backup_problems(ctx: Context) -> list[str]:
    """Why the backup cannot be relied on. Empty when it looks sound."""
    folder = ctx.workspace.backup
    problems = []
    for name in (VBMETA, BOOT):
        path = folder / name
        if not path.is_file() or path.stat().st_size == 0:
            problems.append(f"{name} is missing or empty")
    vbmeta = folder / VBMETA
    if vbmeta.is_file() and vbmeta.stat().st_size > 0:
        try:
            with vbmeta.open("rb") as handle:
                header = handle.read(len(_VBMETA_MAGIC))
        except OSError as error:
            problems.append(f"{VBMETA} cannot be read ({error})")
        else:
            if header != _VBMETA_MAGIC:
                problems.append(f"{VBMETA} is not a verified-boot image (no AVB0 header)")
    return problems


def backup_is_complete(ctx: Context) -> bool:
    return not backup_problems(ctx) and (ctx.workspace.backup / _MANIFEST).is_file()


def verified_backup_file(ctx: Context, name: str) -> Path:
    """A backup file whose contents still match the manifest written right after the backup."""
    path = ctx.workspace.backup / name
    if ctx.dry_run:
        return path
    if not backup_is_complete(ctx):
        raise SetupError("No complete backup found. Run the 'backup' phase first.")
    try:
        manifest = json.loads((ctx.workspace.backup / _MANIFEST).read_text(encoding="utf-8"))
        actual = file_digests(path)["sha256"]
    except (OSError, ValueError) as error:  # ValueError covers bad JSON and bad encoding
        raise SetupError(f"The backup cannot be read: {error}") from error
    if not isinstance(manifest, dict) or manifest.get(name) != actual:
        raise SetupError(
            f"{path} no longer matches the checksum recorded when the backup was made. "
            "Do not flash it. Restore the file from your copy of the backup."
        )
    return path


class Backup:
    name = "backup"
    title = "Back up the stock partitions"

    def run(self, ctx: Context) -> None:
        folder = ctx.workspace.backup
        if not ctx.dry_run and backup_is_complete(ctx):
            ctx.console.info(f"Backup already present at {folder}.")
            return
        ctx.console.pause(
            "Prepare the R1 for the backup:\n"
            "  1. Unplug the R1 and power it fully off.\n"
            "  2. Press Enter here first. mtkclient will then wait for the device.\n"
            "  3. Plug the R1 in. It is picked up in preloader mode as it starts.\n"
            "The backup takes a while and needs several GB of free disk space."
        )
        ctx.mtk.read_backup(folder)
        if ctx.dry_run:
            return
        problems = backup_problems(ctx)
        if problems:
            raise SetupError(
                f"The backup is not usable: {'; '.join(problems)}. Do not continue: "
                "flashing needs these files. Run again to retry the backup."
            )
        manifest = {
            path.name: file_digests(path)["sha256"]
            for path in sorted(folder.iterdir())
            if path.is_file() and path.name != _MANIFEST
        }
        (folder / _MANIFEST).write_text(json.dumps(manifest, indent=2), encoding="utf-8")
        ctx.console.info(
            f"Backup of {len(manifest)} partitions saved to {folder}.\n"
            "It is specific to your device. Copy it somewhere safe and never share it."
        )
