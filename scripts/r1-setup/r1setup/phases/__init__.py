"""The phases, in the order they run."""

from __future__ import annotations

from r1setup.phases.apps import Apps
from r1setup.phases.backup import Backup
from r1setup.phases.base import Phase
from r1setup.phases.downloads import Downloads
from r1setup.phases.finish import Finish
from r1setup.phases.firstboot import FirstBoot
from r1setup.phases.flash import Flash
from r1setup.phases.harden import Harden
from r1setup.phases.keycodes import KeyCodes
from r1setup.phases.preflight import Preflight
from r1setup.phases.unlock import Unlock


def all_phases() -> tuple[Phase, ...]:
    return (
        Preflight(),
        Downloads(),
        Backup(),
        Unlock(),
        Flash(),
        FirstBoot(),
        Harden(),
        Apps(),
        KeyCodes(),
        Finish(),
    )


__all__ = ["Phase", "all_phases"]
