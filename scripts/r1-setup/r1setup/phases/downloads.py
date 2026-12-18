"""Download and verify the system image and the apps."""

from __future__ import annotations

from r1setup.context import Context
from r1setup.phases.base import artifact_store


class Downloads:
    name = "downloads"
    title = "Download and verify the system image and apps"

    def run(self, ctx: Context) -> None:
        store = artifact_store(ctx)
        for artifact in (ctx.config.gsi, *ctx.config.apps):
            path = store.obtain(artifact)
            ctx.console.info(f"Ready: {path}")
