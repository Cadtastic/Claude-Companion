"""Real implementations of the ports: subprocess, terminal, HTTPS and a JSON state file."""

from __future__ import annotations

import datetime as _dt
import json
import os
import shlex
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any, Sequence, TextIO

from r1setup.errors import SetupError
from r1setup.ports import TIMEOUT_EXIT, CommandResult, Reporter

_CHUNK = 1024 * 1024


def format_command(argv: Sequence[str]) -> str:
    return " ".join(shlex.quote(str(part)) for part in argv)


class SubprocessRunner:
    dry_run = False

    def __init__(self, reporter: Reporter) -> None:
        self._reporter = reporter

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
        args = [str(part) for part in argv]
        if not quiet:
            self._reporter.command(args)
        try:
            if stream:
                done = subprocess.run(args, cwd=cwd, timeout=timeout, check=False)
                result = CommandResult(done.returncode)
            else:
                done = subprocess.run(
                    args,
                    cwd=cwd,
                    timeout=timeout,
                    check=False,
                    capture_output=True,
                    text=True,
                    errors="replace",
                    stdin=subprocess.DEVNULL,
                )
                result = CommandResult(done.returncode, done.stdout, done.stderr)
        except FileNotFoundError as error:
            raise SetupError(f"Program not found: {args[0]}") from error
        except subprocess.TimeoutExpired as error:
            if check:
                raise SetupError(
                    f"Timed out after {int(timeout or 0)} s: {format_command(args)}"
                ) from error
            return CommandResult(TIMEOUT_EXIT, "", "timed out")
        if check and not result.ok:
            detail = (result.stderr or result.stdout).strip()
            raise SetupError(
                f"Command failed (exit {result.returncode}): {format_command(args)}"
                + (f"\n{detail}" if detail else "")
            )
        return result


class DryRunRunner:
    """Prints every command and runs nothing."""

    dry_run = True

    def __init__(self, reporter: Reporter) -> None:
        self._reporter = reporter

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
        if not quiet:
            self._reporter.command([str(part) for part in argv], dry_run=True)
        return CommandResult(0)


class TerminalConsole:
    """Talks to the person on the terminal and copies everything to a log file.

    In dry-run mode nothing waits for input: prompts are printed and answered
    so that the preview shows every command. That is safe only because the
    dry-run command runner executes nothing.
    """

    def __init__(
        self,
        *,
        dry_run: bool,
        log_path: Path | None = None,
        stdin: TextIO | None = None,
        stdout: TextIO | None = None,
    ) -> None:
        self._dry_run = dry_run
        self._log_path = log_path
        self._in = stdin or sys.stdin
        self._out = stdout or sys.stdout

    def phase(self, name: str, title: str) -> None:
        self._emit(f"\n=== {name}: {title} ===")

    def info(self, message: str) -> None:
        self._emit(message)

    def warn(self, message: str) -> None:
        self._emit(f"WARNING: {message}")

    def command(self, argv: Sequence[str], *, dry_run: bool = False) -> None:
        prefix = "[dry-run] would run:" if dry_run else "$"
        self._emit(f"  {prefix} {format_command(argv)}")

    def pause(self, message: str) -> None:
        self._emit(f"\nMANUAL STEP\n{message}")
        if self._dry_run:
            self._emit("[dry-run] would wait here until you press Enter.")
            return
        self._read("Press Enter when done (Ctrl+C to stop; you can resume later): ")

    def confirm(self, message: str) -> bool:
        if self._dry_run:
            self._emit(f"{message} [y/N]\n[dry-run] would ask; showing what 'yes' does.")
            return True
        return self._read(f"{message} [y/N]: ").strip().lower() in ("y", "yes")

    def confirm_typed(self, message: str, word: str) -> bool:
        if self._dry_run:
            self._emit(f"{message}\n[dry-run] would require you to type {word}.")
            return True
        return self._read(f"{message}\nType {word} to continue: ").strip() == word

    def ask(self, message: str, default: str = "") -> str:
        if self._dry_run:
            self._emit(f"{message}\n[dry-run] would ask; using '{default}'.")
            return default
        answer = self._read(f"{message} [{default}]: ").strip()
        return answer or default

    def _read(self, prompt: str) -> str:
        self._out.write(prompt)
        self._out.flush()
        line = self._in.readline()
        if line == "":
            raise SetupError("No input available. Run this in an interactive terminal.")
        self._log(f"{prompt}{line.rstrip()}")
        return line

    def _emit(self, text: str) -> None:
        self._out.write(text + "\n")
        self._out.flush()
        self._log(text)

    def _log(self, text: str) -> None:
        if self._log_path is None:
            return
        try:
            with self._log_path.open("a", encoding="utf-8") as handle:
                handle.write(text + "\n")
        except OSError:
            self._log_path = None


class _HttpsOnlyRedirects(urllib.request.HTTPRedirectHandler):
    """Refuses a redirect to anything but https before any request is sent there."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):  # type: ignore[no-untyped-def]
        if not newurl.lower().startswith("https://"):
            raise urllib.error.URLError(f"refusing a redirect to a non-HTTPS address: {newurl}")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


class HttpsDownloader:
    """Streams a file to disk through `<name>.part`, resuming with a Range request."""

    def __init__(self, reporter: Reporter, user_agent: str = "r1-setup") -> None:
        self._reporter = reporter
        self._user_agent = user_agent
        self._opener = urllib.request.build_opener(_HttpsOnlyRedirects())

    def fetch(self, url: str, destination: Path) -> None:
        if not url.startswith("https://"):
            raise SetupError(f"Refusing to download over a non-HTTPS URL: {url}")
        part = destination.with_name(destination.name + ".part")
        offset = part.stat().st_size if part.exists() else 0
        request = urllib.request.Request(url, headers={"User-Agent": self._user_agent})
        if offset:
            request.add_header("Range", f"bytes={offset}-")
        try:
            with self._opener.open(request, timeout=60) as response:
                resumed = offset > 0 and response.status == 206
                if resumed and not response.headers.get("Content-Range", "").startswith(
                    f"bytes {offset}-"
                ):
                    part.unlink(missing_ok=True)
                    raise OSError("the server resumed at the wrong position")
                if not resumed:
                    offset = 0
                length = response.headers.get("Content-Length")
                total = offset + int(length) if length and length.isdigit() else 0
                self._copy(response, part, offset, total, append=resumed)
        except urllib.error.HTTPError as error:
            if error.code == 416 and offset:
                part.unlink(missing_ok=True)
                return self.fetch(url, destination)
            raise SetupError(f"Download failed ({error.code}): {url}") from error
        except (urllib.error.URLError, OSError) as error:
            raise SetupError(
                f"Download failed: {url}\n{error}\nRun again to resume where it stopped."
            ) from error
        os.replace(part, destination)

    def _copy(self, response: Any, part: Path, done: int, total: int, *, append: bool) -> None:
        next_report = done
        with part.open("ab" if append else "wb") as handle:
            while True:
                chunk = response.read(_CHUNK)
                if not chunk:
                    break
                handle.write(chunk)
                done += len(chunk)
                if done >= next_report:
                    size = f"{done // _CHUNK} MB" + (f" of {total // _CHUNK} MB" if total else "")
                    self._reporter.info(f"  downloaded {size}")
                    next_report = done + 100 * _CHUNK
        if total and done != total:
            raise OSError(f"connection closed after {done} of {total} bytes")


def _state_shape(loaded: Any) -> dict[str, dict[str, Any]] | None:
    """The state as {"phases": {...}, "values": {...}}, or None if the JSON is something else."""
    if not isinstance(loaded, dict):
        return None
    phases, values = loaded.get("phases", {}), loaded.get("values", {})
    if not isinstance(phases, dict) or not isinstance(values, dict):
        return None
    return {"phases": dict(phases), "values": dict(values)}


class JsonStateStore:
    """State kept in one JSON file, written atomically after every change."""

    def __init__(self, path: Path) -> None:
        self._path = path
        self._data: Any = {"phases": {}, "values": {}}
        if path.is_file():
            try:
                loaded = json.loads(path.read_text(encoding="utf-8"))
            except (OSError, ValueError) as error:
                raise SetupError(
                    f"Cannot read {path}: {error}\nFix or delete the file to start again."
                ) from error
            self._data = _state_shape(loaded)
            if self._data is None:
                raise SetupError(
                    f"{path} does not look like this script's state file.\n"
                    "Fix or delete the file to start again."
                )

    def is_done(self, phase: str) -> bool:
        return phase in self._data["phases"]

    def mark_done(self, phase: str) -> None:
        now = _dt.datetime.now(_dt.timezone.utc).isoformat(timespec="seconds")
        self._data["phases"][phase] = now
        self._save()

    def clear(self, phase: str) -> None:
        if self._data["phases"].pop(phase, None) is not None:
            self._save()

    def get(self, key: str, default: Any = None) -> Any:
        return self._data["values"].get(key, default)

    def set(self, key: str, value: Any) -> None:
        self._data["values"][key] = value
        self._save()

    def _save(self) -> None:
        self._path.parent.mkdir(parents=True, exist_ok=True)
        temporary = self._path.with_name(self._path.name + ".tmp")
        temporary.write_text(json.dumps(self._data, indent=2, sort_keys=True), encoding="utf-8")
        os.replace(temporary, self._path)


class MemoryStateStore:
    """State that is never written. Used for dry runs, layered over what is on disk."""

    def __init__(self, phases: Sequence[str] = (), values: dict[str, Any] | None = None) -> None:
        self._phases = set(phases)
        self._values = dict(values or {})

    @classmethod
    def snapshot_of(cls, path: Path) -> "MemoryStateStore":
        if not path.is_file():
            return cls()
        try:
            loaded = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return cls()
        shaped = _state_shape(loaded)
        return cls(list(shaped["phases"]), shaped["values"]) if shaped else cls()

    def is_done(self, phase: str) -> bool:
        return phase in self._phases

    def mark_done(self, phase: str) -> None:
        self._phases.add(phase)

    def clear(self, phase: str) -> None:
        self._phases.discard(phase)

    def get(self, key: str, default: Any = None) -> Any:
        return self._values.get(key, default)

    def set(self, key: str, value: Any) -> None:
        self._values[key] = value
