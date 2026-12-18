"""Apply the security and battery settings that adb can set."""

from __future__ import annotations

from r1setup.config import DeviceSetting, is_hostname
from r1setup.context import Context
from r1setup.phases.base import require_adb


class Harden:
    name = "harden"
    title = "Apply security and battery settings"

    def run(self, ctx: Context) -> None:
        require_adb(ctx)
        hardening = ctx.config.hardening
        failed = [s for s in hardening.settings if not self._apply(ctx, s)]
        self._private_dns(ctx, hardening.private_dns_hostname)
        if hardening.bluetooth == "off":
            if not ctx.adb.shell("svc", "bluetooth", "disable", check=False).ok:
                ctx.console.warn("Could not turn Bluetooth off; do it in quick settings.")
        for package in hardening.disable_packages:
            result = ctx.adb.shell("pm", "disable-user", "--user", "0", package, check=False)
            if not result.ok:
                ctx.console.warn(f"Could not disable {package}: {result.output.strip()}")
        if failed:
            keys = ", ".join(setting.key for setting in failed)
            ctx.console.warn(
                f"These settings did not stick on this build: {keys}. "
                "Set them by hand using docs/security.md and docs/battery.md."
            )

    @staticmethod
    def _apply(ctx: Context, setting: DeviceSetting) -> bool:
        if ctx.adb.get_setting(setting.namespace, setting.key) == setting.value:
            ctx.console.info(f"  already set: {setting.key} = {setting.value}")
            return True
        ctx.console.info(f"{setting.why} ({setting.key} = {setting.value})")
        ctx.adb.put_setting(setting.namespace, setting.key, setting.value)
        return ctx.dry_run or ctx.adb.get_setting(setting.namespace, setting.key) == setting.value

    @staticmethod
    def _private_dns(ctx: Context, configured: str) -> None:
        host = configured or ctx.console.ask(
            "Private DNS host name of an encrypted DNS provider you trust "
            "(for example dns.quad9.net). Leave empty to skip",
            "",
        ).strip().lower()
        if not host:
            ctx.console.info("Private DNS left unchanged.")
            return
        if not is_hostname(host):
            ctx.console.warn(f"'{host}' is not a valid host name. Private DNS left unchanged.")
            return
        for key, value in (("private_dns_specifier", host), ("private_dns_mode", "hostname")):
            if not Harden._apply(ctx, DeviceSetting("global", key, value, "Private DNS")):
                ctx.console.warn("Private DNS did not stick; set it in Settings > Network.")
                return
