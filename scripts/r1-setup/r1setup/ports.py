"""Interfaces the phases depend on. Adapters live in adapters.py; tests use fakes."""

from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import Any, Protocol, Sequence


TIMEOUT_EXIT = 124


@dataclass(frozen=True)
class CommandResult:
    returncode: int
    stdout: str = ""
    stderr: str = ""

    @property
    def ok(self) -> bool:
        return self.returncode == 0

    @property
    def timed_out(self) -> bool:
        return self.returncode == TIMEOUT_EXIT

    @property
    def output(self) -> str:
        """stdout and stderr together; fastboot prints its answers on stderr."""
        return f"{self.stdout}\n{self.stderr}"


class CommandRunner(Protocol):
    """Runs external programs. A dry-run runner prints them instead."""

    dry_run: bool

    def run(
        self,
        argv: Sequence[str],
        *,
        cwd: Path | None = None,
        timeout: float | None = None,
        check: bool = True,
        stream: bool = False,
        quiet: bool = False,
    ) -> CommandResult:
        """Run argv.

        check: raise SetupError on a non-zero exit or a timeout.
        stream: let the program write straight to the terminal (progress bars).
        quiet: do not echo the command (used for polling).
        """
        ...


class Reporter(Protocol):
    def phase(self, name: str, title: str) -> None: ...

    def info(self, message: str) -> None: ...

    def warn(self, message: str) -> None: ...

    def command(self, argv: Sequence[str], *, dry_run: bool = False) -> None: ...


class Prompter(Protocol):
    def pause(self, message: str) -> None:
        """Show a manual step and wait until the person says it is done."""
        ...

    def confirm(self, message: str) -> bool: ...

    def confirm_typed(self, message: str, word: str) -> bool:
        """True only if the person types `word` exactly. Used before anything destructive."""
        ...

    def ask(self, message: str, default: str = "") -> str: ...


class Console(Reporter, Prompter, Protocol):
    pass


class Downloader(Protocol):
    def fetch(self, url: str, destination: Path) -> None:
        """Download url to destination, resuming a partial download when possible."""
        ...


class StateStore(Protocol):
    """Remembers finished phases and a few values between runs."""

    def is_done(self, phase: str) -> bool: ...

    def mark_done(self, phase: str) -> None: ...

    def clear(self, phase: str) -> None: ...

    def get(self, key: str, default: Any = None) -> Any: ...

    def set(self, key: str, value: Any) -> None: ...
