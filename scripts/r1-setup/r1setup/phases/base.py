"""What a phase is, and helpers that several phases share."""

from __future__ import annotations

from typing import Protocol

from r1setup.artifacts import ArtifactStore
from r1setup.context import Context
from r1setup.errors import Aborted, SetupError

FLASH_TOOL_URL = "https://rabbit-hmi-oss.github.io/flashing"
FASTBOOT_SERIAL_KEY = "device.fastbootSerial"
ADB_SERIAL_KEY = "device.adbSerial"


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


def confirm_adb_target(ctx: Context) -> None:
    """Make sure the device adb talks to is the R1, then pin every adb command to it.

    The person is asked once per device; the answer is remembered by serial and model.
    """
    identity = ctx.adb.identify()
    if identity is None:
        if ctx.dry_run:
            ctx.console.info("[dry-run] would show the connected device and ask if it is the R1.")
            return
        raise SetupError("adb does not see an authorised device.")
    # Serial and model together: many MediaTek devices share a placeholder serial number.
    confirmed = f"{identity.serial}|{identity.product}"
    if ctx.state.get(ADB_SERIAL_KEY) != confirmed:
        if not ctx.console.confirm(
            f"adb is connected to {identity.describe()}. Is this your R1?"
        ):
            raise Aborted("Unplug every device except the R1, then run again.")
        ctx.state.set(ADB_SERIAL_KEY, confirmed)
    ctx.adb.select(identity.serial)


def confirm_fastboot_target(ctx: Context, warning: str, word: str) -> None:
    """Show which device is in fastboot mode and require a typed word before changing it.

    Afterwards every fastboot command is pinned to that device's serial number. The
    serial is remembered only here, from the bootloader, never from fastbootd.
    """
    identity = ctx.fastboot.identify()
    lines = [warning]
    if identity is None:
        if not ctx.dry_run:
            raise SetupError("fastboot does not see a device.")
        lines.append("Target device: shown here on a real run (product and serial number).")
    else:
        allowed = ctx.config.fastboot_products
        if allowed and identity.product not in allowed:
            raise SetupError(
                f"The device in fastboot mode reports product '{identity.product}', which is "
                f"not in device.fastbootProducts ({', '.join(allowed)}). Refusing to touch it."
            )
        lines.append(f"Target device: {identity.describe()}.")
        known = ctx.state.get(FASTBOOT_SERIAL_KEY)
        if known and known != identity.serial:
            lines.append(
                f"NOTE: this is NOT the device this work folder was used with before "
                f"(serial {known})."
            )
        lines.append("Check that this is your R1 before you continue.")
    if not ctx.console.confirm_typed("\n".join(lines), word):
        raise Aborted("Cancelled. Nothing was changed.")
    if identity is not None:
        ctx.state.set(FASTBOOT_SERIAL_KEY, identity.serial)
        ctx.fastboot.select(identity)


def enter_fastboot(ctx: Context) -> None:
    """Get the R1 into fastboot from wherever it is, asking for help only if needed."""
    if ctx.dry_run:
        ctx.console.info(
            "[dry-run] would put the R1 into fastboot mode: with the command below if adb "
            "is on, otherwise by asking you to use the Flash Tool."
        )
        ctx.adb.reboot_bootloader()
        return
    if ctx.fastboot.is_connected():
        return
    if ctx.adb.is_ready():
        confirm_adb_target(ctx)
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


def enter_bootloader(ctx: Context) -> None:
    """Like enter_fastboot, but leaves userspace fastbootd for the real bootloader.

    The restart changes nothing on the device, so it happens before the typed
    confirmation; the device is named first so the person can see what is restarting.
    """
    enter_fastboot(ctx)
    if ctx.dry_run or not ctx.fastboot.is_userspace():
        return
    identity = ctx.fastboot.identify()
    named = identity.describe() if identity else "The device"
    ctx.console.info(f"{named} is in fastbootd. Restarting it into the bootloader.")
    ctx.fastboot.run("reboot", "bootloader")
    await_fastboot(ctx, userspace=False, word="CONTINUE")


def await_fastboot(ctx: Context, *, userspace: bool, word: str) -> None:
    """Wait for the device to come back in the wanted fastboot mode after a reboot we sent.

    If the device that comes back does not report the same serial and product as the
    one the person confirmed, nothing more is sent until they have seen it and typed
    `word`: it may be the R1 describing itself differently in this mode, or it may be
    something else that was plugged in meanwhile.
    """
    if ctx.dry_run:
        return
    ctx.sleep(5)
    # Waiting for the mode, not just for a device, so the device as it was before the
    # restart is not mistaken for the one that came back.
    if not ctx.fastboot.wait_for_mode(userspace, 180):
        mode = "fastbootd" if userspace else "the bootloader"
        raise SetupError(f"The R1 did not come back in {mode}. Run again to retry.")
    identity = ctx.fastboot.identify()
    if identity is None:
        raise SetupError("The R1 left fastboot mode again. Run again to retry.")
    confirmed = ctx.fastboot.selected
    if confirmed is None or identity.is_certainly(confirmed):
        return
    if not ctx.console.confirm_typed(
        f"The device in fastboot mode is now {identity.describe()}.\n"
        f"Before the restart it was {confirmed.describe()}. Some devices describe\n"
        "themselves differently after switching mode, but this could also be a different\n"
        "device. Check that the R1 is the only device connected.",
        word,
    ):
        raise Aborted("Stopped. Nothing more was sent. Run again to continue.")
    # Only pinned for the rest of this run. The remembered serial stays the one confirmed
    # in the bootloader, so the "not the device from before" note keeps its meaning.
    ctx.fastboot.select(identity)


def require_adb(ctx: Context) -> None:
    """adb must reach an authorised device, and the person must have confirmed it is the R1."""
    if ctx.dry_run:
        return
    if not ctx.adb.is_ready():
        hint = (
            "The R1 is waiting for you to allow USB debugging: unlock the screen and tap Allow."
            if ctx.adb.is_unauthorized()
            else USB_DEBUGGING_STEPS
        )
        ctx.console.pause(f"adb cannot talk to the R1 yet.\n{hint}")
        if not ctx.adb.wait_until_ready(120):
            raise SetupError(
                "adb still does not see an authorised device. Run again when it does."
            )
    confirm_adb_target(ctx)


USB_DEBUGGING_STEPS = (
    "Turn on USB debugging on the R1: Settings > About phone > tap Build number 7 times,\n"
    "then Settings > System > Developer options > USB debugging. When the R1 asks whether\n"
    "to allow this computer, tick 'Always allow' and tap Allow."
)
