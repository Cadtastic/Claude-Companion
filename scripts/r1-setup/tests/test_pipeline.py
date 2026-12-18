from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

from r1setup.adapters import MemoryStateStore
from r1setup.errors import SetupError
from r1setup.pipeline import Pipeline, Selection
from tests.fakes import make_context


class Recording:
    def __init__(self, name: str, log: list[str], fail: bool = False) -> None:
        self.name = name
        self.title = name
        self._log = log
        self._fail = fail

    def run(self, ctx: object) -> None:
        if self._fail:
            raise SetupError("boom")
        self._log.append(self.name)


class PipelineTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self._tmp.cleanup)
        self.log: list[str] = []
        self.state = MemoryStateStore()
        self.ctx = make_context(Path(self._tmp.name), state=self.state)

    def pipeline(self, fail: str = "") -> Pipeline:
        return Pipeline([Recording(n, self.log, fail=n == fail) for n in ("a", "b", "c")])

    def test_runs_all_in_order_and_records_them(self) -> None:
        self.pipeline().run(self.ctx, Selection())
        self.assertEqual(self.log, ["a", "b", "c"])
        self.assertTrue(all(self.state.is_done(n) for n in "abc"))

    def test_resumes_after_a_failure(self) -> None:
        with self.assertRaises(SetupError):
            self.pipeline(fail="b").run(self.ctx, Selection())
        self.assertTrue(self.state.is_done("a"))
        self.assertFalse(self.state.is_done("b"))
        self.log.clear()
        self.pipeline().run(self.ctx, Selection())
        self.assertEqual(self.log, ["b", "c"])

    def test_from_only_and_redo(self) -> None:
        self.pipeline().run(self.ctx, Selection(start_from="b"))
        self.assertEqual(self.log, ["b", "c"])
        self.log.clear()
        self.pipeline().run(self.ctx, Selection(only=("c", "a"), redo=("c",)))
        self.assertEqual(self.log, ["a", "c"])

    def test_rejects_unknown_phase_and_conflicting_flags(self) -> None:
        with self.assertRaises(SetupError):
            self.pipeline().run(self.ctx, Selection(redo=("nope",)))
        with self.assertRaises(SetupError):
            self.pipeline().run(self.ctx, Selection(start_from="a", only=("b",)))
        self.assertEqual(self.log, [])


if __name__ == "__main__":
    unittest.main()
