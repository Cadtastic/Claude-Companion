"""Thin gateways over adb, fastboot and mtkclient. No prompts and no policy here."""

from __future__ import annotations

import re
from pathlib import Path
from typing import Callable, Sequence

from r1setup.errors import SetupError
from r1setup.ports import CommandResult, CommandRunner

_POLL_SECONDS = 5.0
_QUERY_TIMEOUT = 20.0


def _serials(output: str, wanted_state: str | None) -> list[str]:
    serials = []
    for line in output.splitlines():
        parts = line.split()
        if len(parts) >= 2 and not line.startswith(("List of", "*")):
            if wanted_state is None or parts[1] == wanted_state:
                serials.append(parts[0])
    return serials


def _only_one(serials: Sequence[str], tool: str) -> None:
    if len(serials) > 1:
        raise SetupError(
            f"{tool} sees {len(serials)} devices. Unplug every Android device except the R1, "
            "so nothing else can be flashed by mistake."
        )


class Adb:
    def __init__(self, runner: CommandRunner, sleep: Callable[[float], None]) -> None:
        self._runner = runner
        self._sleep = sleep

    def states(self) -> dict[str, str]:
        """Serial to state ('device', 'unauthorized', 'offline')."""
        result = self._runner.run(
            ["adb", "devices"], check=False, quiet=True, timeout=_QUERY_TIMEOUT
        )
        found = {}
        for line in result.stdout.splitlines():
            parts = line.split()
            if len(parts) >= 2 and not line.startswith(("List of", "*")):
                found[parts[0]] = parts[1]
        _only_one(list(found), "adb")
        return found

    def is_ready(self) -> bool:
        if self._runner.dry_run:
            return True
        return "device" in self.states().values()

    def is_unauthorized(self) -> bool:
        return not self._runner.dry_run and "unauthorized" in self.states().values()

    def wait_until_ready(self, timeout_seconds: float) -> bool:
        return _wait(self.is_ready, timeout_seconds, self._sleep, self._runner.dry_run)

    def shell(self, *args: str, check: bool = True, timeout: float = 60.0) -> CommandResult:
        return self._runner.run(["adb", "shell", *args], check=check, timeout=timeout)

    def query(self, *args: str) -> str | None:
        """Read-only shell command. None in a dry run or when it fails."""
        if self._runner.dry_run:
            return None
        result = self._runner.run(
            ["adb", "shell", *args], check=False, quiet=True, timeout=_QUERY_TIMEOUT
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
            ["adb", "shell", "-tt", "timeout", str(seconds), "getevent", "-lt"],
            check=False,
            timeout=seconds + 30.0,
        )
        return result.stdout.replace("\r\n", "\n").strip()

    def install(self, apk: Path) -> None:
        self._runner.run(["adb", "install", "-r", str(apk)], timeout=600.0)

    def reboot_bootloader(self) -> None:
        self._runner.run(["adb", "reboot", "bootloader"], timeout=60.0)


class Fastboot:
    def __init__(self, runner: CommandRunner, sleep: Callable[[float], None]) -> None:
        self._runner = runner
        self._sleep = sleep

    def is_connected(self) -> bool:
        if self._runner.dry_run:
            return True
        result = self._runner.run(
            ["fastboot", "devices"], check=False, quiet=True, timeout=_QUERY_TIMEOUT
        )
        serials = _serials(result.stdout, None)
        _only_one(serials, "fastboot")
        return bool(serials)

    def wait_until_connected(self, timeout_seconds: float) -> bool:
        return _wait(self.is_connected, timeout_seconds, self._sleep, self._runner.dry_run)

    def getvar(self, name: str) -> str | None:
        """The variable's value, or None in a dry run or when the device does not answer."""
        if self._runner.dry_run:
            return None
        result = self._runner.run(
            ["fastboot", "getvar", name], check=False, quiet=True, timeout=_QUERY_TIMEOUT
        )
        match = re.search(rf"^{re.escape(name)}:\s*(\S+)", result.output, re.MULTILINE)
        return match.group(1).lower() if match else None

    def is_unlocked(self) -> bool:
        return self.getvar("unlocked") == "yes"

    def is_userspace(self) -> bool:
        return self.getvar("is-userspace") == "yes"

    def run(self, *args: str, timeout: float = 300.0, stream: bool = False) -> CommandResult:
        return self._runner.run(["fastboot", *args], timeout=timeout, stream=stream)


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
    if dry_run:
        return True
    waited = 0.0
    while True:
        if check():
            return True
        if waited >= timeout_seconds:
            return False
        sleep(_POLL_SECONDS)
        waited += _POLL_SECONDS
