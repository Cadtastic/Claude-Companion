"""Read every stock partition except userdata with mtkclient."""

from __future__ import annotations

import json

from r1setup.artifacts import file_digests
from r1setup.context import Context
from r1setup.errors import SetupError

REQUIRED_IMAGES = ("vbmeta_a.bin", "boot_a.bin")
_MANIFEST = "sha256-manifest.json"


def backup_is_complete(ctx: Context) -> bool:
    folder = ctx.workspace.backup
    return all((folder / name).is_file() and (folder / name).stat().st_size > 0
               for name in (*REQUIRED_IMAGES, _MANIFEST))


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
        missing = [name for name in REQUIRED_IMAGES
                   if not (folder / name).is_file() or (folder / name).stat().st_size == 0]
        if missing:
            raise SetupError(
                f"The backup finished without {', '.join(missing)}. Do not continue: "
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
