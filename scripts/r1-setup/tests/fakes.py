"""Test doubles for every port, plus a context factory."""

from __future__ import annotations

import copy
import json
from pathlib import Path
from typing import Any, Callable, Sequence

from r1setup.adapters import MemoryStateStore
from r1setup.config import SetupConfig, parse_config
from r1setup.context import Context, Options, Workspace
from r1setup.ports import CommandResult

SETUP_JSON = Path(__file__).resolve().parent.parent / "setup.json"
Responder = Callable[[list[str]], "CommandResult | None"]


def unpinned(command: Sequence[str]) -> list[str]:
    """The command without `-s <serial>`, so tests can match it either way."""
    args = [str(part) for part in command]
    return [args[0], *args[3:]] if len(args) > 2 and args[1] == "-s" else args


class FakeRunner:
    """Records commands. Responders are tried in order; the first non-None answer wins.

    Responders and the `ran`/`index_of` helpers see commands without `-s <serial>`;
    `commands` keeps them exactly as issued.
    """

    def __init__(self, *responders: Responder, dry_run: bool = False) -> None:
        self.dry_run = dry_run
        self.commands: list[list[str]] = []
        self._responders = list(responders)

    def run(self, argv: Sequence[str], **_: Any) -> CommandResult:
        args = [str(part) for part in argv]
        self.commands.append(args)
        for responder in self._responders:
            answer = responder(unpinned(args))
            if answer is not None:
                return answer
        return CommandResult(0)

    def ran(self, *prefix: str) -> bool:
        return any(unpinned(c)[: len(prefix)] == list(prefix) for c in self.commands)

    def index_of(self, *prefix: str) -> int:
        for index, command in enumerate(self.commands):
            if unpinned(command)[: len(prefix)] == list(prefix):
                return index
        raise AssertionError(f"{prefix} was never run; ran {self.commands}")

    def issued(self, *prefix: str) -> list[str]:
        """The command exactly as issued, including any `-s <serial>`."""
        return self.commands[self.index_of(*prefix)]


def answers(prefix: Sequence[str], stdout: str = "", stderr: str = "", code: int = 0) -> Responder:
    def responder(args: list[str]) -> CommandResult | None:
        if args[: len(prefix)] == list(prefix):
            return CommandResult(code, stdout, stderr)
        return None

    return responder


def sequence(prefix: Sequence[str], *results: CommandResult) -> Responder:
    """Answers the command with each result in turn, repeating the last one."""
    remaining = list(results)

    def responder(args: list[str]) -> CommandResult | None:
        if args[: len(prefix)] != list(prefix):
            return None
        return remaining.pop(0) if len(remaining) > 1 else remaining[0]

    return responder


SILENT = "<no answer>"


def getvar(name: str, *values: str) -> Responder:
    """Answers `fastboot getvar name` with each value in turn; SILENT is a timeout."""
    return sequence(
        ["fastboot", "getvar", name],
        *(
            CommandResult(124, "", "timed out") if value == SILENT
            else CommandResult(0, "", f"{name}: {value}\nFinished.\n")
            for value in values
        ),
    )


ADB_READY = answers(["adb", "devices"], "List of devices attached\nR1SERIAL\tdevice\n")
ADB_NONE = answers(["adb", "devices"], "List of devices attached\n")
ADB_MODEL = answers(["adb", "shell", "getprop", "ro.product.model"], "R1\n")
FASTBOOT_READY = answers(["fastboot", "devices"], "R1SERIAL\tfastboot\n")
FASTBOOT_NONE = answers(["fastboot", "devices"], "")
PRODUCT = getvar("product", "r1")
UNLOCKED = getvar("unlocked", "yes")
LOCKED = getvar("unlocked", "no")
BOOTLOADER = getvar("is-userspace", "no")


class FakeConsole:
    def __init__(self, typed: Sequence[str] = (), confirm: bool = True, asked: str = "") -> None:
        self.messages: list[str] = []
        self.pauses: list[str] = []
        self.typed_prompts: list[tuple[str, str]] = []
        self.confirms: list[str] = []
        self._typed = list(typed)
        self._confirm = confirm
        self._asked = asked

    def phase(self, name: str, title: str) -> None:
        self.messages.append(f"phase:{name}")

    def info(self, message: str) -> None:
        self.messages.append(message)

    def warn(self, message: str) -> None:
        self.messages.append(f"WARNING: {message}")

    def command(self, argv: Sequence[str], *, dry_run: bool = False) -> None:
        pass

    def pause(self, message: str) -> None:
        self.pauses.append(message)

    def confirm(self, message: str) -> bool:
        self.confirms.append(message)
        return self._confirm

    def confirm_typed(self, message: str, word: str) -> bool:
        self.typed_prompts.append((message, word))
        return bool(self._typed) and self._typed.pop(0) == word

    def ask(self, message: str, default: str = "") -> str:
        return self._asked or default


class FakeDownloader:
    def __init__(self, payloads: dict[str, bytes] | None = None) -> None:
        self.payloads = payloads or {}
        self.fetched: list[str] = []

    def fetch(self, url: str, destination: Path) -> None:
        self.fetched.append(url)
        destination.write_bytes(self.payloads[url])


def raw_config(**overrides: Any) -> dict[str, Any]:
    raw = json.loads(SETUP_JSON.read_text(encoding="utf-8"))
    for dotted, value in overrides.items():
        node = raw
        *parents, leaf = dotted.split("__")
        for parent in parents:
            node = node[parent]
        node[leaf] = value
    return copy.deepcopy(raw)


def make_context(
    root: Path,
    *,
    runner: FakeRunner | None = None,
    console: FakeConsole | None = None,
    config: SetupConfig | None = None,
    downloader: FakeDownloader | None = None,
    options: Options | None = None,
    state: MemoryStateStore | None = None,
) -> Context:
    workspace = Workspace(root)
    workspace.create()
    return Context(
        config=config or parse_config(raw_config()),
        workspace=workspace,
        runner=runner or FakeRunner(),
        console=console or FakeConsole(),
        state=state or MemoryStateStore(),
        downloader=downloader or FakeDownloader(),
        options=options or Options(),
        sleep=lambda _seconds: None,
        host_os="linux",
    )
