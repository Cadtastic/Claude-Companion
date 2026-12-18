"""Flash vbmeta and the system image. The only phase that wipes the device."""

from __future__ import annotations

from r1setup.context import Context
from r1setup.errors import Aborted, SetupError
from r1setup.phases.base import artifact_store, enter_fastboot

_VBMETA = "vbmeta_a.bin"
# A wipe undoes everything these phases did, so they must run again afterwards.
_UNDONE_BY_WIPE = ("firstboot", "harden", "apps", "keycodes", "finish")


class Flash:
    name = "flash"
    title = "Flash the system image"

    def run(self, ctx: Context) -> None:
        wipe = not ctx.options.keep_data
        vbmeta = ctx.workspace.backup / _VBMETA
        image = artifact_store(ctx).verified_usable_path(ctx.config.gsi)
        if wipe and not ctx.dry_run and not vbmeta.is_file():
            raise SetupError(f"{vbmeta} is missing. Run the 'backup' phase first.")

        if wipe:
            warning = (
                "This ERASES ALL DATA on the connected R1 and replaces rabbitOS with\n"
                f"{image.name}."
            )
            word = "WIPE"
        else:
            warning = (
                f"This replaces the system image with {image.name} and keeps your data\n"
                "(--keep-data). Only do this within the same LineageOS version."
            )
            word = "FLASH"
        if not ctx.console.confirm_typed(warning, word):
            raise Aborted("Flash cancelled. Nothing was changed.")

        enter_fastboot(ctx)
        if not ctx.dry_run:
            if ctx.fastboot.is_userspace():
                ctx.fastboot.run("reboot", "bootloader")
                self._await_fastboot(ctx)
            if not ctx.fastboot.is_unlocked():
                raise SetupError("The bootloader is locked. Run the 'unlock' phase first.")

        if wipe:
            ctx.fastboot.run("-w")
            ctx.fastboot.run(
                "flash", "--disable-verity", "--disable-verification", "vbmeta", str(vbmeta)
            )
        # The dynamic 'system' partition can only be written from userspace fastbootd.
        ctx.fastboot.run("reboot-fastboot")
        self._await_fastboot(ctx)
        if not ctx.dry_run and not ctx.fastboot.is_userspace():
            raise SetupError("The R1 did not enter fastbootd. Run again to retry the flash.")
        ctx.fastboot.run("flash", "system", str(image), timeout=3600.0, stream=True)
        ctx.fastboot.run("reboot")
        if wipe:
            for phase in _UNDONE_BY_WIPE:
                ctx.state.clear(phase)
        ctx.console.info(
            "Flashed. The first boot can take about 15 minutes. Do not reflash while it boots."
        )

    @staticmethod
    def _await_fastboot(ctx: Context) -> None:
        if ctx.dry_run:
            return
        ctx.sleep(5)
        if not ctx.fastboot.wait_until_connected(180):
            raise SetupError("The R1 did not come back in fastboot. Run again to retry.")
