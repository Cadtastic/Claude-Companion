from __future__ import annotations

import io
import sys
import tempfile
import unittest
from pathlib import Path

from r1setup.adapters import (
    DryRunRunner,
    JsonStateStore,
    MemoryStateStore,
    SubprocessRunner,
    TerminalConsole,
)
from r1setup.cli import main
from r1setup.errors import SetupError
from tests.fakes import FakeConsole


class RunnerTest(unittest.TestCase):
    def test_subprocess_runner_captures_and_checks(self) -> None:
        runner = SubprocessRunner(FakeConsole())
        result = runner.run([sys.executable, "-c", "import sys; sys.stderr.write('var: yes')"])
        self.assertIn("var: yes", result.output)
        with self.assertRaises(SetupError):
            runner.run([sys.executable, "-c", "raise SystemExit(3)"])
        self.assertEqual(
            runner.run([sys.executable, "-c", "raise SystemExit(3)"], check=False).returncode, 3
        )
        with self.assertRaises(SetupError):
            runner.run(["r1-setup-no-such-program"])
        slow = [sys.executable, "-c", "import time; time.sleep(5)"]
        self.assertFalse(runner.run(slow, check=False, timeout=0.2).ok)

    def test_dry_run_runner_runs_nothing(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            marker = Path(folder) / "ran"
            code = f"open({str(marker)!r}, 'w').close()"
            self.assertTrue(DryRunRunner(FakeConsole()).run([sys.executable, "-c", code]).ok)
            self.assertFalse(marker.exists())


class ConsoleTest(unittest.TestCase):
    def console(self, typed: str, dry_run: bool = False) -> TerminalConsole:
        return TerminalConsole(dry_run=dry_run, stdin=io.StringIO(typed), stdout=io.StringIO())

    def test_typed_confirmation_must_match_exactly(self) -> None:
        self.assertTrue(self.console("WIPE\n").confirm_typed("?", "WIPE"))
        self.assertFalse(self.console("wipe\n").confirm_typed("?", "WIPE"))
        self.assertFalse(self.console("y\n").confirm_typed("?", "WIPE"))
        self.assertFalse(self.console("\n").confirm("?"))

    def test_no_terminal_is_an_error_not_a_yes(self) -> None:
        with self.assertRaises(SetupError):
            self.console("").confirm_typed("?", "WIPE")

    def test_dry_run_never_reads_input(self) -> None:
        console = self.console("", dry_run=True)
        console.pause("step")
        self.assertEqual(console.ask("?", "default"), "default")


class StateTest(unittest.TestCase):
    def test_state_survives_a_restart(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "state.json"
            store = JsonStateStore(path)
            store.mark_done("backup")
            store.set("k", "v")
            again = JsonStateStore(path)
            self.assertTrue(again.is_done("backup"))
            self.assertEqual(again.get("k"), "v")
            again.clear("backup")
            self.assertFalse(JsonStateStore(path).is_done("backup"))
            snapshot = MemoryStateStore.snapshot_of(path)
            snapshot.mark_done("flash")
            self.assertFalse(JsonStateStore(path).is_done("flash"))

    def test_corrupt_state_is_reported(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "state.json"
            for content in (b"{", b"\xff\xfe\x00"):
                path.write_bytes(content)
                with self.assertRaises(SetupError):
                    JsonStateStore(path)
                self.assertFalse(MemoryStateStore.snapshot_of(path).is_done("backup"))

    def test_json_of_the_wrong_shape_is_reported(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "state.json"
            for content in ("[]", '{"phases": 5}', '{"values": [1]}', '"text"'):
                path.write_text(content, encoding="utf-8")
                with self.subTest(content=content):
                    with self.assertRaises(SetupError):
                        JsonStateStore(path)
                    self.assertFalse(MemoryStateStore.snapshot_of(path).is_done("backup"))


class CliTest(unittest.TestCase):
    def test_dry_run_creates_no_files(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            workdir = Path(folder) / "work"
            out = io.StringIO()
            real, sys.stdout = sys.stdout, out
            try:
                code = main(["--dry-run", "--workdir", str(workdir)])
            finally:
                sys.stdout = real
            self.assertEqual(code, 0)
            self.assertFalse(workdir.exists())
            self.assertIn("fastboot flash system", out.getvalue())

    def test_unknown_phase_fails(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            real, sys.stdout = sys.stdout, io.StringIO()
            try:
                code = main(["--dry-run", "--workdir", folder, "--only", "nope"])
            finally:
                sys.stdout = real
            self.assertEqual(code, 1)


if __name__ == "__main__":
    unittest.main()
