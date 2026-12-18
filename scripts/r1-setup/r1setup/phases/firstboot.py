"""Wait for Android to boot, get adb working and set the screen density."""

from __future__ import annotations

from r1setup.context import Context
from r1setup.errors import SetupError
from r1setup.phases.base import USB_DEBUGGING_STEPS, confirm_adb_target


class FirstBoot:
    name = "firstboot"
    title = "First boot and screen density"

    def run(self, ctx: Context) -> None:
        minutes = ctx.config.boot_timeout_minutes
        # Shown up front: after a wipe adb is usually off, and the wait below only ends
        # once the person has turned it on.
        ctx.console.info(
            f"Waiting up to {minutes} minutes for Android to start and for adb.\n"
            "The first boot can take about 15 minutes. Once the R1 shows its home screen:\n"
            f"{USB_DEBUGGING_STEPS}\n"
            "This continues by itself as soon as adb is allowed."
        )
        if not ctx.adb.wait_until_ready(minutes * 60):
            waiting = (
                "The R1 is asking whether to allow this computer: unlock it and tap Allow."
                if ctx.adb.is_unauthorized()
                else "adb never saw the R1."
            )
            raise SetupError(
                f"{waiting} If the R1 is stuck on the logo or restarting, see 'When "
                "something goes wrong' in docs/flashing.md. Otherwise run again."
            )
        confirm_adb_target(ctx)
        if not ctx.adb.wait_until_booted(minutes * 60):
            raise SetupError(
                f"Android did not finish booting within {minutes} minutes. Run again, or see "
                "'When something goes wrong' in docs/flashing.md."
            )
        ctx.adb.shell("wm", "density", str(ctx.config.density))
        ctx.console.info(
            f"Screen density set to {ctx.config.density}. Change device.density in your "
            "configuration and run '--redo firstboot' to try another value (160 to 200)."
        )
