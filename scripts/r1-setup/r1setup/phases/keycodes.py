"""Record the raw key events of the PTT button and the scroll wheel."""

from __future__ import annotations

from r1setup.context import Context
from r1setup.phases.base import require_adb

_SECONDS = 20


class KeyCodes:
    name = "keycodes"
    title = "Capture hardware key codes"

    def run(self, ctx: Context) -> None:
        require_adb(ctx)
        ctx.console.pause(
            f"After you press Enter you have {_SECONDS} seconds. On the R1: press the side "
            "button, scroll the wheel up, scroll it down, then press the wheel."
        )
        events = ctx.adb.capture_events(_SECONDS)
        if ctx.dry_run:
            return
        if not events:
            ctx.console.warn("No key events were captured. Run '--redo keycodes' to try again.")
            return
        target = ctx.workspace.keycodes_file
        target.write_text(events + "\n", encoding="utf-8")
        ctx.console.info(
            f"Saved {len(events.splitlines())} lines to {target}. Put the KEY_* names in your "
            "key map (docs/configuration.md, Hardware key map)."
        )
