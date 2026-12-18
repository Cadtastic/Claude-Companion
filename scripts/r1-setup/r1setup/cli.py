"""Command line entry point: parses arguments and wires the adapters together."""

from __future__ import annotations

import argparse
import platform
import sys
import time
from pathlib import Path
from typing import Sequence

from r1setup import __version__
from r1setup.adapters import (
    DryRunRunner,
    HttpsDownloader,
    JsonStateStore,
    MemoryStateStore,
    SubprocessRunner,
    TerminalConsole,
)
from r1setup.config import load_config
from r1setup.context import Context, Options, Workspace
from r1setup.errors import Aborted, SetupError
from r1setup.phases import all_phases
from r1setup.pipeline import Pipeline, Selection

_HERE = Path(__file__).resolve().parent.parent
_DEFAULT_CONFIG = _HERE / "setup.json"
_LOCAL_CONFIG = _HERE / "setup.local.json"
_HOSTS = {"Windows": "windows", "Darwin": "darwin", "Linux": "linux"}


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="r1-setup",
        description="Back up, unlock, flash and harden a Rabbit R1, one resumable phase at a time.",
        epilog="Run with --dry-run first. Details: docs/setup-script.md",
    )
    parser.add_argument("--dry-run", action="store_true",
                        help="print every command and prompt without running or changing anything")
    parser.add_argument("--list", action="store_true", help="list the phases and which are done")
    parser.add_argument("--workdir", type=Path, default=Path.home() / "r1-setup",
                        help="folder for downloads, tools, the backup and state (default: ~/r1-setup)")
    parser.add_argument("--config", type=Path, action="append", default=[],
                        help="extra JSON file merged over setup.json (repeatable)")
    parser.add_argument("--from", dest="start_from", metavar="PHASE",
                        help="start at this phase and continue to the end")
    parser.add_argument("--only", action="append", default=[], metavar="PHASE",
                        help="run only this phase (repeatable)")
    parser.add_argument("--redo", action="append", default=[], metavar="PHASE",
                        help="forget that this phase finished, so it runs again (repeatable)")
    parser.add_argument("--launcher-apk", type=Path, metavar="APK",
                        help="Companion launcher APK to install in the 'apps' phase")
    parser.add_argument("--keep-data", action="store_true",
                        help="flash only the system image without wiping (monthly updates)")
    parser.add_argument("--version", action="version", version=f"r1-setup {__version__}")
    return parser


def main(argv: Sequence[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    # Device output can hold bytes the terminal's encoding cannot print (Windows code pages).
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(errors="replace")
    workspace = Workspace(args.workdir.expanduser().resolve())
    pipeline = Pipeline(all_phases())
    writes = not args.dry_run and not args.list
    console = TerminalConsole(
        dry_run=args.dry_run, log_path=workspace.log_file if writes else None
    )
    try:
        if writes:
            workspace.create()
        state = (
            JsonStateStore(workspace.state_file)
            if writes
            else MemoryStateStore.snapshot_of(workspace.state_file)
        )
        if args.list:
            for phase in pipeline.phases:
                mark = "done" if state.is_done(phase.name) else "    "
                console.info(f"[{mark}] {phase.name:<10} {phase.title}")
            return 0
        config = load_config([_DEFAULT_CONFIG, _LOCAL_CONFIG, *args.config])
        runner = DryRunRunner(console) if args.dry_run else SubprocessRunner(console)
        ctx = Context(
            config=config,
            workspace=workspace,
            runner=runner,
            console=console,
            state=state,
            downloader=HttpsDownloader(console),
            options=Options(keep_data=args.keep_data, launcher_apk=args.launcher_apk),
            sleep=time.sleep,
            host_os=_HOSTS.get(platform.system(), "linux"),
        )
        if args.dry_run:
            console.info("DRY RUN: nothing is downloaded, run or changed.")
        pipeline.run(
            ctx,
            Selection(args.start_from, tuple(args.only), tuple(args.redo)),
        )
    except Aborted as error:
        console.info(f"\nStopped: {error}")
        return 2
    except SetupError as error:
        console.info(f"\nERROR: {error}\n\nRun the same command again to resume.")
        return 1
    except OSError as error:
        console.info(f"\nERROR: {error}\n\nRun the same command again to resume.")
        return 1
    except KeyboardInterrupt:
        console.info("\nInterrupted. Run the same command again to resume.")
        return 130
    return 0
