"""What a phase is, and helpers that several phases share."""

from __future__ import annotations

from typing import Protocol

from r1setup.artifacts import ArtifactStore
from r1setup.context import Context
from r1setup.errors import SetupError

FLASH_TOOL_URL = "https://rabbit-hmi-oss.github.io/flashing"


class Phase(Protocol):
    name: str
    title: str

    def run(self, ctx: Context) -> None:
        """Do the work. Must be safe to run again after a failure or an interruption."""
        ...


def artifact_store(ctx: Context) -> ArtifactStore:
    return ArtifactStore(
        ctx.workspace.downloads, ctx.downloader, ctx.console, ctx.state, dry_run=ctx.dry_run
    )


def enter_fastboot(ctx: Context) -> None:
    """Get the R1 into fastboot from wherever it is, asking for help only if needed."""
    if not ctx.dry_run and ctx.fastboot.is_connected():
        return
    if ctx.dry_run or ctx.adb.is_ready():
        ctx.adb.reboot_bootloader()
    else:
        ctx.console.pause(
            "Put the R1 into fastboot mode:\n"
            f"  1. Open {FLASH_TOOL_URL} in Chrome or Edge and click 'Enter Fastboot Mode'.\n"
            "  2. Power the R1 fully off, plug it in, and pick the 'MT65xx Preloader'\n"
            "     device within about 1.5 seconds.\n"
            "  3. Close the Flash Tool tab so it releases the USB device."
        )
    if not ctx.fastboot.wait_until_connected(120):
        raise SetupError(
            "fastboot does not see the R1. Check the cable and, on Windows, the Google USB "
            "driver (Android Bootloader Interface). If fastboot hangs with USB ID 0e8d:201c, "
            "see the troubleshooting section of docs/flashing.md. Then run again."
        )


def require_adb(ctx: Context) -> None:
    if ctx.dry_run or ctx.adb.is_ready():
        return
    hint = (
        "The R1 is waiting for you to allow USB debugging: unlock the screen and tap Allow."
        if ctx.adb.is_unauthorized()
        else "Turn on USB debugging: Settings > About > tap Build number 7 times, then "
        "Settings > System > Developer options > USB debugging."
    )
    ctx.console.pause(f"adb cannot talk to the R1 yet.\n{hint}")
    if not ctx.adb.wait_until_ready(120):
        raise SetupError("adb still does not see an authorised device. Run again when it does.")
