"""Unlock the bootloader through Rabbit's official developer mode."""

from __future__ import annotations

from r1setup.context import Context
from r1setup.errors import SetupError
from r1setup.phases.backup import backup_is_complete
from r1setup.phases.base import confirm_fastboot_target, enter_bootloader

_DEVICE_STEPS = (
    "On the R1 (it must be linked to your Rabbit account):\n"
    "  1. Settings > r1 > Developer mode. Accept the warranty notice and enter the IMEI\n"
    "     shown under Settings > About.\n"
    "  2. Settings > r1 > Developer > Device modification > Unlock.\n"
    "If your firmware does not offer Developer mode, stop here and read the community\n"
    "route in docs/flashing.md, section 2. This script does not automate it."
)
_WARNING = "Unlocking permanently voids the R1's warranty and ERASES everything on it."


class Unlock:
    name = "unlock"
    title = "Unlock the bootloader"

    def run(self, ctx: Context) -> None:
        if not ctx.dry_run and not backup_is_complete(ctx):
            raise SetupError("No complete backup found. Run the 'backup' phase before unlocking.")
        ctx.console.pause(_DEVICE_STEPS)
        enter_bootloader(ctx)
        if not ctx.dry_run and ctx.fastboot.is_unlocked():
            ctx.console.info("The bootloader is already unlocked.")
            return
        confirm_fastboot_target(ctx, _WARNING, "UNLOCK")
        ctx.console.info(
            "Sending the unlock command. Watch the R1: if its screen asks you to confirm,\n"
            "follow what it says. The command waits for you for up to 15 minutes.\n"
            "If the R1 restarts into rabbitOS afterwards, that is fine."
        )
        ctx.fastboot.run("flashing", "unlock", timeout=900.0, stream=True)
        if ctx.dry_run:
            return
        ctx.sleep(5)
        enter_bootloader(ctx)
        # Only a read follows, so the serial is enough here; the product is not re-read.
        now, confirmed = ctx.fastboot.identify(), ctx.fastboot.selected
        if now is None or confirmed is None or now.serial != confirmed.serial:
            raise SetupError(
                "The device in fastboot mode no longer reports the serial you confirmed. "
                "Check that only the R1 is connected and run again; the script will show "
                "the device and check whether it is unlocked."
            )
        if not ctx.fastboot.is_unlocked():
            raise SetupError(
                "fastboot still reports the bootloader as locked. Check that 'Unlock' is "
                "enabled under Device modification on the R1, then run again."
            )
        ctx.console.info("Bootloader unlocked.")
