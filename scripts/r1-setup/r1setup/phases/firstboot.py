"""Wait for Android to boot, get adb working and set the screen density."""

from __future__ import annotations

from r1setup.context import Context
from r1setup.errors import SetupError
from r1setup.phases.base import require_adb


class FirstBoot:
    name = "firstboot"
    title = "First boot and screen density"

    def run(self, ctx: Context) -> None:
        minutes = ctx.config.boot_timeout_minutes
        ctx.console.info(f"Waiting up to {minutes} minutes for Android to start...")
        if not ctx.adb.wait_until_ready(minutes * 60):
            ctx.console.info("Android has not offered adb on its own.")
        require_adb(ctx)
        if not ctx.adb.wait_until_booted(minutes * 60):
            raise SetupError(
                f"Android did not finish booting within {minutes} minutes. If the R1 is "
                "stuck on the logo or restarting, see 'When something goes wrong' in "
                "docs/flashing.md. Otherwise run again."
            )
        ctx.adb.shell("wm", "density", str(ctx.config.density))
        ctx.console.info(
            f"Screen density set to {ctx.config.density}. Change device.density in your "
            "configuration and run '--redo firstboot' to try another value (160 to 200)."
        )
