"""Thin gateways over adb, fastboot and mtkclient. No prompts and no policy here."""

from __future__ import annotations

import re
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Callable

from r1setup.errors import SetupError
from r1setup.ports import CommandResult, CommandRunner

_POLL_SECONDS = 5.0
_QUERY_TIMEOUT = 20.0


@dataclass(frozen=True)
class DeviceIdentity:
    """What a connected device says about itself. Shown to the person before any change."""

    serial: str
    product: str

    def describe(self) -> str:
        return f"'{self.product or 'unknown product'}', serial {self.serial}"

    def is_certainly(self, other: "DeviceIdentity | None") -> bool:
        """Same serial and same known product. An unread product never counts as a match."""
        return (
            other is not None
            and self.serial == other.serial
            and bool(self.product)
            and self.product == other.product
        )


def _listed(output: str, tool: str) -> list[tuple[str, str]]:
    """(serial, state) for the one device in `adb devices` or `fastboot devices` output.

    Stops if more than one device is listed. Lines are counted, not serials: many
    MediaTek devices share a placeholder serial, and `-s` cannot tell those apart.
    """
    found = []
    for line in output.splitlines():
        parts = line.split()
        if len(parts) >= 2 and not line.startswith(("List of", "*")):
            found.append((parts[0], parts[1]))
    if len(found) > 1:
        raise SetupError(
            f"{tool} sees {len(found)} devices. Unplug every Android device except the R1, "
            "so nothing else can be changed by mistake."
        )
    return found


class Adb:
    """adb. Once `select` is called, every command is pinned to that serial with -s."""

    def __init__(self, runner: CommandRunner, sleep: Callable[[float], None]) -> None:
        self._runner = runner
        self._sleep = sleep
        self._serial: str | None = None

    def select(self, serial: str) -> None:
        self._serial = serial

    def _base(self) -> list[str]:
        return ["adb", "-s", self._serial] if self._serial else ["adb"]

    def states(self) -> dict[str, str]:
        """Serial to state ('device', 'unauthorized', 'offline'). Stops if there are two."""
        result = self._runner.run(
            ["adb", "devices"], check=False, quiet=True, timeout=_QUERY_TIMEOUT
        )
        return dict(_listed(result.stdout, "adb"))

    def is_ready(self) -> bool:
        if self._runner.dry_run:
            return True
        return "device" in self.states().values()

    def is_unauthorized(self) -> bool:
        return not self._runner.dry_run and "unauthorized" in self.states().values()

    def wait_until_ready(self, timeout_seconds: float) -> bool:
        return _wait(self.is_ready, timeout_seconds, self._sleep, self._runner.dry_run)

    def identify(self) -> DeviceIdentity | None:
        """The one authorised device, or None in a dry run or when there is none."""
        if self._runner.dry_run:
            return None
        ready = [serial for serial, state in self.states().items() if state == "device"]
        if not ready:
            return None
        serial = ready[0]
        answer = self._runner.run(
            ["adb", "-s", serial, "shell", "getprop", "ro.product.model"],
            check=False, quiet=True, timeout=_QUERY_TIMEOUT,
        )
        return DeviceIdentity(serial, answer.stdout.strip() if answer.ok else "")

    def shell(self, *args: str, check: bool = True, timeout: float = 60.0) -> CommandResult:
        return self._runner.run([*self._base(), "shell", *args], check=check, timeout=timeout)

    def query(self, *args: str) -> str | None:
        """Read-only shell command. None in a dry run or when it fails."""
        if self._runner.dry_run:
            return None
        result = self._runner.run(
            [*self._base(), "shell", *args], check=False, quiet=True, timeout=_QUERY_TIMEOUT
        )
        return result.stdout.strip() if result.ok else None

    def boot_completed(self) -> bool:
        return self._runner.dry_run or self.query("getprop", "sys.boot_completed") == "1"

    def wait_until_booted(self, timeout_seconds: float) -> bool:
        return _wait(self.boot_completed, timeout_seconds, self._sleep, self._runner.dry_run)

    def get_setting(self, namespace: str, key: str) -> str | None:
        return self.query("settings", "get", namespace, key)

    def put_setting(self, namespace: str, key: str, value: str) -> None:
        self.shell("settings", "put", namespace, key, value)

    def capture_events(self, seconds: int) -> str:
        """Raw input events for `seconds`. -tt forces a terminal so getevent flushes each line."""
        result = self._runner.run(
            [*self._base(), "shell", "-tt", "timeout", str(seconds), "getevent", "-lt"],
            check=False,
            timeout=seconds + 30.0,
        )
        return result.stdout.replace("\r\n", "\n").strip()

    def install(self, apk: Path) -> None:
        self._runner.run([*self._base(), "install", "-r", str(apk)], timeout=600.0)

    def reboot_bootloader(self) -> None:
        self._runner.run([*self._base(), "reboot", "bootloader"], timeout=60.0)


class Fastboot:
    """fastboot. Once `select` is called, every command is pinned to that device with -s."""

    def __init__(self, runner: CommandRunner, sleep: Callable[[float], None]) -> None:
        self._runner = runner
        self._sleep = sleep
        self._selected: DeviceIdentity | None = None

    @property
    def selected(self) -> DeviceIdentity | None:
        """The device the person confirmed in this run."""
        return self._selected

    def select(self, identity: DeviceIdentity) -> None:
        self._selected = identity

    def _base(self) -> list[str]:
        return ["fastboot", "-s", self._selected.serial] if self._selected else ["fastboot"]

    def serials(self) -> list[str]:
        """Devices in fastboot mode. Stops if there are two."""
        result = self._runner.run(
            ["fastboot", "devices"], check=False, quiet=True, timeout=_QUERY_TIMEOUT
        )
        return [serial for serial, _state in _listed(result.stdout, "fastboot")]

    def is_connected(self) -> bool:
        """True when exactly one device is in fastboot mode, whichever serial is selected."""
        return self._runner.dry_run or bool(self.serials())

    def wait_until_connected(self, timeout_seconds: float) -> bool:
        return _wait(self.is_connected, timeout_seconds, self._sleep, self._runner.dry_run)

    def identify(self) -> DeviceIdentity | None:
        """The one device in fastboot mode, or None in a dry run or when there is none."""
        if self._runner.dry_run:
            return None
        serials = self.serials()
        if not serials:
            return None
        return DeviceIdentity(serials[0], self._getvar(["fastboot", "-s", serials[0]], "product") or "")

    def getvar(self, name: str) -> str | None:
        """The variable's value, or None in a dry run or when the device does not answer."""
        if self._runner.dry_run:
            return None
        return self._getvar(self._base(), name)

    def _getvar(self, base: list[str], name: str) -> str | None:
        result = self._runner.run(
            [*base, "getvar", name], check=False, quiet=True, timeout=_QUERY_TIMEOUT
        )
        match = re.search(rf"^{re.escape(name)}:\s*(\S+)", result.output, re.MULTILINE)
        return match.group(1).lower() if match else None

    def connected_in_userspace(self) -> bool | None:
        """Whether the one connected device is in fastbootd; None if none is connected.

        Asks whichever device is listed now, not the selected one, so it can be used to
        wait for a mode switch. A bootloader that answers but does not know the variable
        counts as "no". A device that is listed but does not answer (still restarting)
        counts as not there yet.
        """
        if self._runner.dry_run:
            return None
        serials = self.serials()
        if not serials:
            return None
        result = self._runner.run(
            ["fastboot", "-s", serials[0], "getvar", "is-userspace"],
            check=False, quiet=True, timeout=_QUERY_TIMEOUT,
        )
        if result.timed_out or not result.output.strip():
            return None
        return bool(re.search(r"^is-userspace:\s*yes\b", result.output, re.MULTILINE))

    def wait_for_mode(self, userspace: bool, timeout_seconds: float) -> bool:
        """Wait until one device is connected and in the wanted mode."""
        return _wait(
            lambda: self.connected_in_userspace() is userspace,
            timeout_seconds, self._sleep, self._runner.dry_run,
        )

    def is_unlocked(self) -> bool:
        return self.getvar("unlocked") == "yes"

    def is_userspace(self) -> bool:
        return self.getvar("is-userspace") == "yes"

    def run(self, *args: str, timeout: float = 300.0, stream: bool = False) -> CommandResult:
        return self._runner.run([*self._base(), *args], timeout=timeout, stream=stream)


class Mtk:
    """mtkclient, run with the Python of its own virtual environment."""

    def __init__(self, runner: CommandRunner, folder: Path, host_os: str) -> None:
        self._runner = runner
        self.folder = folder
        self._host_os = host_os

    @property
    def venv(self) -> Path:
        return self.folder / "venv"

    @property
    def python(self) -> Path:
        if self._host_os == "windows":
            return self.venv / "Scripts" / "python.exe"
        return self.venv / "bin" / "python"

    def read_backup(self, destination: Path) -> None:
        self._runner.run(
            [str(self.python), "mtk.py", "rl", "--skip", "userdata", str(destination)],
            cwd=self.folder,
            timeout=3 * 3600.0,
            stream=True,
        )


def _wait(
    check: Callable[[], bool],
    timeout_seconds: float,
    sleep: Callable[[float], None],
    dry_run: bool,
) -> bool:
    """Poll `check` until it is true. Time spent inside `check` counts towards the timeout."""
    if dry_run:
        return True
    waited = 0.0
    while True:
        started = time.monotonic()
        if check():
            return True
        waited += time.monotonic() - started
        if waited >= timeout_seconds:
            return False
        sleep(_POLL_SECONDS)
        waited += _POLL_SECONDS
