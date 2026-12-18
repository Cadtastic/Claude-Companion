"""Check the computer's tools and prepare mtkclient at a pinned commit."""

from __future__ import annotations

import shutil
import sys

from r1setup.context import Context
from r1setup.errors import SetupError

_INSTALL_HINTS = {
    "adb": {
        "windows": "winget install Google.PlatformTools (or unzip platform-tools and add it to Path)",
        "darwin": "brew install --cask android-platform-tools",
        "linux": "install your distribution's android platform-tools package",
    },
    "git": {
        "windows": "winget install Git.Git",
        "darwin": "xcode-select --install",
        "linux": "install git with your package manager",
    },
}
_INSTALL_HINTS["fastboot"] = _INSTALL_HINTS["adb"]

_WINDOWS_DRIVERS = (
    "Windows needs three drivers that this script cannot install or check for you:\n"
    "  - Google USB Driver (adb and fastboot)\n"
    "  - MediaTek Preloader USB VCOM driver (Flash Tool and mtkclient)\n"
    "  - UsbDk (mtkclient)\n"
    "Download links are in the table in docs/flashing.md, section 0."
)
_LINUX_UDEV = (
    "Linux: copy mtkclient's Setup/Linux/*.rules to /etc/udev/rules.d/ and add yourself "
    "to the plugdev and dialout groups, or mtkclient will not see the R1."
)


_MACOS_USB = (
    "macOS: mtkclient needs libusb, and macFUSE for some features: "
    "brew install libusb openssl macfuse"
)


class Preflight:
    name = "preflight"
    title = "Check tools and prepare mtkclient"

    def run(self, ctx: Context) -> None:
        if sys.version_info < (3, 10):
            raise SetupError("Python 3.10 or newer is required.")
        missing = [tool for tool in ("adb", "fastboot", "git") if shutil.which(tool) is None]
        if missing:
            hints = "\n".join(
                f"  {tool}: {_INSTALL_HINTS[tool].get(ctx.host_os, 'install it')}" for tool in missing
            )
            message = f"Missing tools on PATH:\n{hints}"
            if not ctx.dry_run:
                raise SetupError(f"{message}\nInstall them, then run again.")
            ctx.console.warn(f"{message}\nA real run stops here until they are installed.")
        else:
            ctx.console.info("adb, fastboot and git found.")
        self._prepare_mtkclient(ctx)
        if ctx.host_os == "windows":
            ctx.console.pause(_WINDOWS_DRIVERS + "\nInstall any you are missing.")
        elif ctx.host_os == "linux":
            ctx.console.info(_LINUX_UDEV)
        elif ctx.host_os == "darwin":
            ctx.console.info(_MACOS_USB)

    def _prepare_mtkclient(self, ctx: Context) -> None:
        mtk = ctx.mtk
        config = ctx.config
        if not (mtk.folder / ".git").exists() or ctx.dry_run:
            ctx.runner.run(
                ["git", "clone", "--no-checkout", config.mtkclient_repo, str(mtk.folder)],
                timeout=900.0,
            )
        # Detached checkout of the pinned commit: an upstream change cannot slip in unnoticed.
        ctx.runner.run(
            ["git", "-C", str(mtk.folder), "fetch", "origin", config.mtkclient_ref], timeout=900.0
        )
        ctx.runner.run(
            ["git", "-C", str(mtk.folder), "checkout", "--detach", "FETCH_HEAD"], timeout=300.0
        )
        if not mtk.python.exists() or ctx.dry_run:
            ctx.runner.run([sys.executable, "-m", "venv", str(mtk.venv)], timeout=600.0)
        ctx.runner.run(
            [str(mtk.python), "-m", "pip", "install", "--disable-pip-version-check", "-r",
             "requirements.txt"],
            cwd=mtk.folder,
            timeout=1800.0,
            stream=True,
        )
        ctx.console.info(f"mtkclient ready at {mtk.folder} ({config.mtkclient_ref}).")
