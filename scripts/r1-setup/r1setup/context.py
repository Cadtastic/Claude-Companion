"""Everything a phase needs, wired once by the command line."""

from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path
from typing import Callable

from r1setup.config import SetupConfig
from r1setup.device import Adb, Fastboot, Mtk
from r1setup.ports import CommandRunner, Console, Downloader, StateStore


@dataclass(frozen=True)
class Workspace:
    """Folders the script writes to. Keep this outside any git repository."""

    root: Path

    @property
    def downloads(self) -> Path:
        return self.root / "downloads"

    @property
    def tools(self) -> Path:
        return self.root / "tools"

    @property
    def backup(self) -> Path:
        return self.root / "r1-stock-backup"

    @property
    def state_file(self) -> Path:
        return self.root / "state.json"

    @property
    def log_file(self) -> Path:
        return self.root / "r1-setup.log"

    @property
    def keycodes_file(self) -> Path:
        return self.root / "keycodes.txt"

    def create(self) -> None:
        for folder in (self.root, self.downloads, self.tools):
            folder.mkdir(parents=True, exist_ok=True)


@dataclass(frozen=True)
class Options:
    keep_data: bool = False
    launcher_apk: Path | None = None


@dataclass
class Context:
    config: SetupConfig
    workspace: Workspace
    runner: CommandRunner
    console: Console
    state: StateStore
    downloader: Downloader
    options: Options
    sleep: Callable[[float], None]
    host_os: str
    adb: Adb = field(init=False)
    fastboot: Fastboot = field(init=False)
    mtk: Mtk = field(init=False)

    def __post_init__(self) -> None:
        self.adb = Adb(self.runner, self.sleep)
        self.fastboot = Fastboot(self.runner, self.sleep)
        self.mtk = Mtk(self.runner, self.workspace.tools / "mtkclient", self.host_os)

    @property
    def dry_run(self) -> bool:
        return self.runner.dry_run
