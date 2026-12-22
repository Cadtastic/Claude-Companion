"""The steps only a person can do, then turn USB debugging off."""

from __future__ import annotations

from r1setup.context import Context

_BY_HAND = (
    "These steps cannot be scripted safely. Do them on the R1 now:\n"
    "  1. Settings > Security > Screen lock: set a long alphanumeric passphrase, not a PIN.\n"
    "  2. If offered, Settings > Privacy > Trust: restrict USB while the screen is locked.\n"
    "  3. Settings > Location > Location services: confirm Wi-Fi and Bluetooth scanning\n"
    "     are off. Turn location off unless you use location reminders.\n"
    "  4. Remove the SIM if you do not use mobile data.\n"
    "  5. Open the Companion launcher. Enter an API key dedicated to this device, or\n"
    "     choose to continue without one.\n"
    "The full checklist, including per-feature choices, is in docs/security.md."
)


class Finish:
    name = "finish"
    title = "Manual steps and turning USB debugging off"

    def run(self, ctx: Context) -> None:
        ctx.console.pause(_BY_HAND)
        if ctx.console.confirm(
            "Turn USB debugging off now? adb stops working until you turn it back on in "
            "Developer options."
        ):
            ctx.adb.shell("settings", "put", "global", "adb_enabled", "0", check=False)
            ctx.console.info("USB debugging is off.")
        else:
            ctx.console.info(
                "USB debugging left on. Turn it off under Settings > System > Developer "
                "options when you have finished with adb."
            )
        ctx.console.info("Setup complete.")
