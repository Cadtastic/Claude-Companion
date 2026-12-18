"""Chooses which phases run and records the ones that finish."""

from __future__ import annotations

from dataclasses import dataclass
from typing import Sequence

from r1setup.context import Context
from r1setup.errors import SetupError
from r1setup.phases import Phase


@dataclass(frozen=True)
class Selection:
    start_from: str | None = None
    only: tuple[str, ...] = ()
    redo: tuple[str, ...] = ()


class Pipeline:
    def __init__(self, phases: Sequence[Phase]) -> None:
        self._phases = tuple(phases)
        self._names = tuple(phase.name for phase in self._phases)

    @property
    def phases(self) -> tuple[Phase, ...]:
        return self._phases

    def select(self, selection: Selection) -> tuple[Phase, ...]:
        for name in (selection.start_from, *selection.only, *selection.redo):
            if name is not None and name not in self._names:
                raise SetupError(f"Unknown phase '{name}'. Phases: {', '.join(self._names)}")
        if selection.only and selection.start_from:
            raise SetupError("Use either --from or --only, not both.")
        if selection.only:
            return tuple(phase for phase in self._phases if phase.name in selection.only)
        first = self._names.index(selection.start_from) if selection.start_from else 0
        return self._phases[first:]

    def run(self, ctx: Context, selection: Selection) -> None:
        chosen = self.select(selection)
        for name in selection.redo:
            ctx.state.clear(name)
        for phase in chosen:
            ctx.console.phase(phase.name, phase.title)
            if ctx.state.is_done(phase.name):
                ctx.console.info(f"Already done. Use --redo {phase.name} to run it again.")
                continue
            phase.run(ctx)
            ctx.state.mark_done(phase.name)
