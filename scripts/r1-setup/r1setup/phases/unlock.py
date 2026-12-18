"""Unlock the bootloader through Rabbit's official developer mode."""

from __future__ import annotations

from r1setup.context import Context
from r1setup.errors import Aborted, SetupError
from r1setup.phases.backup import backup_is_complete
from r1setup.phases.base import enter_fastboot

_DEVICE_STEPS = (
    "On the R1 (it must be linked to your Rabbit account):\n"
    "  1. Settings > r1 > Developer mode. Accept the warranty notice and enter the IMEI\n"
    "     shown under Settings > About.\n"
    "  2. Settings > r1 > Developer > Device modification > Unlock.\n"
    "If your firmware does not offer Developer mode, stop here and read the community\n"
    "route in docs/flashing.md, section 2. This script does not automate it."
)


class Unlock:
    name = "unlock"
    title = "Unlock the bootloader"

    def run(self, ctx: Context) -> None:
        if not ctx.dry_run and not backup_is_complete(ctx):
            raise SetupError("No complete backup found. Run the 'backup' phase before unlocking.")
        ctx.console.pause(_DEVICE_STEPS)
        enter_fastboot(ctx)
        if not ctx.dry_run and ctx.fastboot.is_unlocked():
            ctx.console.info("The bootloader is already unlocked.")
            return
        if not ctx.console.confirm_typed(
            "Unlocking permanently voids the R1's warranty and ERASES everything on it.",
            "UNLOCK",
        ):
            raise Aborted("Unlock cancelled. Nothing was changed.")
        ctx.fastboot.run("flashing", "unlock")
        ctx.console.pause(
            "If the R1 asks you to confirm the unlock on its screen, confirm it now.\n"
            "If it restarts into rabbitOS afterwards, that is fine."
        )
        if ctx.dry_run:
            return
        enter_fastboot(ctx)
        if not ctx.fastboot.is_unlocked():
            raise SetupError(
                "fastboot still reports the bootloader as locked. Check that 'Unlock' is "
                "enabled under Device modification on the R1, then run again."
            )
        ctx.console.info("Bootloader unlocked.")
