"""Flash vbmeta and the system image. The only phase that wipes the device."""

from __future__ import annotations

from r1setup.context import Context
from r1setup.errors import SetupError
from r1setup.phases.backup import VBMETA, verified_backup_file
from r1setup.phases.base import (
    ADB_SERIAL_KEY,
    artifact_store,
    await_fastboot,
    confirm_fastboot_target,
    enter_bootloader,
)

# A wipe undoes everything these phases did, so they must run again afterwards.
_UNDONE_BY_WIPE = ("firstboot", "harden", "apps", "keycodes", "finish")


class Flash:
    name = "flash"
    title = "Flash the system image"

    def run(self, ctx: Context) -> None:
        wipe = not ctx.options.keep_data
        # Both files are checked before the device is touched. The backup is required even
        # when data is kept: it is the only way back if the new image does not boot.
        vbmeta = verified_backup_file(ctx, VBMETA)
        image = artifact_store(ctx).verified_usable_path(ctx.config.gsi)

        enter_bootloader(ctx)
        if wipe:
            warning = (
                "This ERASES ALL DATA on the device below and replaces its system with\n"
                f"{image.name}."
            )
            word = "WIPE"
        else:
            warning = (
                f"This replaces the system image on the device below with {image.name}\n"
                "and keeps your data (--keep-data). Only do this within the same LineageOS version."
            )
            word = "FLASH"
        confirm_fastboot_target(ctx, warning, word)
        if not ctx.dry_run and not ctx.fastboot.is_unlocked():
            raise SetupError("The bootloader is locked. Run the 'unlock' phase first.")

        if wipe:
            # Recorded before the wipe, so a failure part-way cannot leave them marked done.
            for phase in _UNDONE_BY_WIPE:
                ctx.state.clear(phase)
            ctx.state.set(ADB_SERIAL_KEY, None)
            ctx.fastboot.run("-w")
            ctx.fastboot.run(
                "flash", "--disable-verity", "--disable-verification", "vbmeta", str(vbmeta)
            )
        # The dynamic 'system' partition can only be written from userspace fastbootd.
        ctx.fastboot.run("reboot-fastboot")
        await_fastboot(ctx, word)
        if not ctx.dry_run and not ctx.fastboot.is_userspace():
            raise SetupError("The R1 did not enter fastbootd. Run again to retry the flash.")
        ctx.fastboot.run("flash", "system", str(image), timeout=3600.0, stream=True)
        ctx.fastboot.run("reboot")
        ctx.console.info(
            "Flashed. The first boot can take about 15 minutes. Do not reflash while it boots."
        )
