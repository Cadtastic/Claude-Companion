"""Install the verified apps and the Companion launcher, and make it the home screen."""

from __future__ import annotations

from pathlib import Path

from r1setup.artifacts import file_digests
from r1setup.context import Context
from r1setup.errors import SetupError
from r1setup.phases.base import artifact_store, require_adb

_LAUNCHER_KEY = "launcher.apk"
_LAUNCHER_HASH_KEY = "launcher.sha256"
_FDROID_STEPS = (
    "Finish the apps on the R1:\n"
    "  1. Open F-Droid and let it update its repositories.\n"
    "  2. Install Sunup (UnifiedPush distributor) and a text-to-speech engine\n"
    "     (RHVoice or eSpeak NG); download a voice and make it the preferred engine.\n"
    "  3. In IronFox, turn on UnifiedPush, open https://claude.ai/duet, sign in and allow\n"
    "     notifications for claude.ai only.\n"
    "Do not install the official Claude or Duet apps; see docs/flashing.md, section 7."
)


class Apps:
    name = "apps"
    title = "Install apps and the Companion launcher"

    def run(self, ctx: Context) -> None:
        require_adb(ctx)
        store = artifact_store(ctx)
        for artifact in ctx.config.apps:
            ctx.console.info(f"Installing {artifact.name}...")
            ctx.adb.install(store.verified_usable_path(artifact))
        self._install_launcher(ctx)
        ctx.console.pause(_FDROID_STEPS)

    def _install_launcher(self, ctx: Context) -> None:
        apk = self._launcher_apk(ctx)
        if apk is None:
            ctx.console.warn(
                "No launcher APK given, so the Companion launcher was not installed.\n"
                "Download the 'companion-debug-apk' artifact from the newest green CI run "
                "on main (or build it, see docs/development.md), then run:\n"
                "  r1-setup --only apps --redo apps --launcher-apk <path-to-apk>"
            )
            return
        ctx.console.info(f"Installing the Companion launcher from {apk}...")
        ctx.adb.install(apk)
        package = ctx.config.launcher_package
        component = self._home_component(ctx, package)
        if component is None:
            ctx.console.warn(
                "Could not find the launcher's home screen activity. Press Home on the R1 "
                "and choose Companion, Always."
            )
            return
        ctx.adb.shell("cmd", "package", "set-home-activity", component)

    @staticmethod
    def _launcher_apk(ctx: Context) -> Path | None:
        """The launcher APK you named now, or the one from an earlier run if it is unchanged.

        A path you give is trusted as yours: it is your own build or CI download. Its
        SHA-256 is recorded so that a later run cannot silently install a different file.
        """
        given = ctx.options.launcher_apk or ctx.config.launcher_apk
        chosen = given or ctx.state.get(_LAUNCHER_KEY)
        if not chosen:
            return None
        apk = Path(chosen).expanduser().resolve()
        if ctx.dry_run:
            return apk
        if not apk.is_file():
            raise SetupError(f"Launcher APK not found: {apk}")
        digest = file_digests(apk)["sha256"]
        if not given and digest != ctx.state.get(_LAUNCHER_HASH_KEY):
            raise SetupError(
                f"{apk} changed since it was last installed. Pass --launcher-apk again to "
                "confirm this is the file you want."
            )
        ctx.state.set(_LAUNCHER_KEY, str(apk))
        ctx.state.set(_LAUNCHER_HASH_KEY, digest)
        ctx.console.info(f"Launcher APK SHA-256 {digest}")
        return apk

    @staticmethod
    def _home_component(ctx: Context, package: str) -> str | None:
        if ctx.dry_run:
            return f"{package}/<its home activity>"
        answer = ctx.adb.query(
            "cmd", "package", "resolve-activity", "--brief",
            "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME", package,
        )
        last = answer.splitlines()[-1].strip() if answer else ""
        return last if last.startswith(f"{package}/") else None
