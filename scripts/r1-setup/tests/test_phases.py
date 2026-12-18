from __future__ import annotations

import hashlib
import tempfile
import unittest
from pathlib import Path

from r1setup.adapters import MemoryStateStore
from r1setup.config import parse_config
from r1setup.context import Context, Options
from r1setup.errors import Aborted, SetupError
from r1setup.phases import all_phases
from r1setup.phases.apps import Apps
from r1setup.phases.backup import Backup
from r1setup.phases.finish import Finish
from r1setup.phases.flash import Flash
from r1setup.phases.harden import Harden
from r1setup.phases.unlock import Unlock
from r1setup.pipeline import Pipeline, Selection
from r1setup.ports import CommandResult
from tests.fakes import (
    ADB_READY,
    FASTBOOT_READY,
    LOCKED,
    UNLOCKED,
    FakeConsole,
    FakeRunner,
    answers,
    make_context,
    raw_config,
)

BOOTLOADER = answers(["fastboot", "getvar", "is-userspace"], stderr="is-userspace: no\n")
MUTATING_FASTBOOT = ("-w", "flash", "flashing", "erase", "format")


def mutating(runner: FakeRunner) -> list[list[str]]:
    return [c for c in runner.commands if c[0] == "fastboot" and c[1] in MUTATING_FASTBOOT]


class PhaseTestCase(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self._tmp.cleanup)
        self.root = Path(self._tmp.name)

    def context(self, runner: FakeRunner, console: FakeConsole, **kwargs: object) -> Context:
        return make_context(self.root, runner=runner, console=console, **kwargs)  # type: ignore[arg-type]

    def write_backup(self, ctx: Context) -> None:
        ctx.workspace.backup.mkdir(parents=True, exist_ok=True)
        for name in ("vbmeta_a.bin", "boot_a.bin", "sha256-manifest.json"):
            (ctx.workspace.backup / name).write_bytes(b"x")

    def prepare_artifact(self, ctx: Context, artifact: object) -> Path:
        path = ctx.workspace.downloads / artifact.unpacked_name  # type: ignore[attr-defined]
        path.write_bytes(b"image")
        key = f"artifact.{artifact.id}:{artifact.file_name}.usableSha256"  # type: ignore[attr-defined]
        ctx.state.set(key, hashlib.sha256(b"image").hexdigest())
        return path


class FlashTest(PhaseTestCase):
    def ready(self, console: FakeConsole, userspace: list[str], **kwargs: object):
        def is_userspace(args: list[str]) -> CommandResult | None:
            if args[:3] == ["fastboot", "getvar", "is-userspace"]:
                return CommandResult(0, "", f"is-userspace: {userspace.pop(0)}\n")
            return None

        runner = FakeRunner(FASTBOOT_READY, UNLOCKED, is_userspace)
        ctx = self.context(runner, console, **kwargs)
        self.write_backup(ctx)
        image = self.prepare_artifact(ctx, ctx.config.gsi)
        return runner, ctx, image

    def test_declined_wipe_changes_nothing(self) -> None:
        runner, ctx, _ = self.ready(FakeConsole(typed=["wipe"]), ["no"])
        with self.assertRaises(Aborted):
            Flash().run(ctx)
        self.assertEqual(runner.commands, [])

    def test_wipe_flashes_in_the_documented_order(self) -> None:
        console = FakeConsole(typed=["WIPE"])
        runner, ctx, image = self.ready(console, ["no", "yes"])
        ctx.state.mark_done("harden")
        Flash().run(ctx)
        self.assertEqual(console.typed_prompts[0][1], "WIPE")
        order = [
            runner.index_of("fastboot", "-w"),
            runner.index_of("fastboot", "flash", "--disable-verity", "--disable-verification",
                            "vbmeta", str(ctx.workspace.backup / "vbmeta_a.bin")),
            runner.index_of("fastboot", "reboot-fastboot"),
            runner.index_of("fastboot", "flash", "system", str(image)),
            runner.index_of("fastboot", "reboot"),
        ]
        self.assertEqual(order, sorted(order))
        self.assertFalse(ctx.state.is_done("harden"), "a wipe must make later phases run again")

    def test_keep_data_never_wipes(self) -> None:
        console = FakeConsole(typed=["FLASH"])
        runner, ctx, image = self.ready(console, ["no", "yes"], options=Options(keep_data=True))
        ctx.state.mark_done("harden")
        Flash().run(ctx)
        self.assertEqual(mutating(runner), [["fastboot", "flash", "system", str(image)]])
        self.assertTrue(ctx.state.is_done("harden"))

    def test_refuses_a_locked_bootloader(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, LOCKED, BOOTLOADER)
        ctx = self.context(runner, FakeConsole(typed=["WIPE"]))
        self.write_backup(ctx)
        self.prepare_artifact(ctx, ctx.config.gsi)
        with self.assertRaises(SetupError):
            Flash().run(ctx)
        self.assertEqual(mutating(runner), [])

    def test_refuses_without_backup_or_verified_image(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, UNLOCKED, BOOTLOADER)
        ctx = self.context(runner, FakeConsole(typed=["WIPE"]))
        with self.assertRaises(SetupError):
            Flash().run(ctx)
        self.prepare_artifact(ctx, ctx.config.gsi)
        with self.assertRaises(SetupError):
            Flash().run(ctx)
        self.assertEqual(runner.commands, [])

    def test_refuses_an_image_that_changed_after_verification(self) -> None:
        runner, ctx, image = self.ready(FakeConsole(typed=["WIPE"]), ["no"])
        image.write_bytes(b"tampered")
        with self.assertRaises(SetupError):
            Flash().run(ctx)
        self.assertEqual(runner.commands, [])

    def test_refuses_when_two_devices_are_attached(self) -> None:
        two = answers(["fastboot", "devices"], "R1SERIAL\tfastboot\nPHONE\tfastboot\n")
        runner = FakeRunner(two, UNLOCKED, BOOTLOADER)
        ctx = self.context(runner, FakeConsole(typed=["WIPE"]))
        self.write_backup(ctx)
        self.prepare_artifact(ctx, ctx.config.gsi)
        with self.assertRaises(SetupError):
            Flash().run(ctx)
        self.assertEqual(mutating(runner), [])


class UnlockTest(PhaseTestCase):
    def test_needs_a_backup_first(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, LOCKED)
        with self.assertRaises(SetupError):
            Unlock().run(self.context(runner, FakeConsole(typed=["UNLOCK"])))
        self.assertEqual(runner.commands, [])

    def test_already_unlocked_is_left_alone(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, UNLOCKED)
        ctx = self.context(runner, FakeConsole())
        self.write_backup(ctx)
        Unlock().run(ctx)
        self.assertEqual(mutating(runner), [])

    def test_declined_unlock_changes_nothing(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, LOCKED)
        ctx = self.context(runner, FakeConsole(typed=[""]))
        self.write_backup(ctx)
        with self.assertRaises(Aborted):
            Unlock().run(ctx)
        self.assertEqual(mutating(runner), [])

    def test_unlocks_and_checks_the_result(self) -> None:
        replies = ["no", "yes"]

        def unlocked(args: list[str]) -> CommandResult | None:
            if args[:3] == ["fastboot", "getvar", "unlocked"]:
                return CommandResult(0, "", f"unlocked: {replies.pop(0)}\n")
            return None

        runner = FakeRunner(FASTBOOT_READY, unlocked)
        ctx = self.context(runner, FakeConsole(typed=["UNLOCK"]))
        self.write_backup(ctx)
        Unlock().run(ctx)
        self.assertEqual(mutating(runner), [["fastboot", "flashing", "unlock"]])


class BackupTest(PhaseTestCase):
    def test_existing_backup_is_not_read_again(self) -> None:
        runner = FakeRunner()
        ctx = self.context(runner, FakeConsole())
        self.write_backup(ctx)
        Backup().run(ctx)
        self.assertEqual(runner.commands, [])

    def test_incomplete_backup_stops_the_run(self) -> None:
        runner = FakeRunner()
        ctx = self.context(runner, FakeConsole())
        with self.assertRaises(SetupError):
            Backup().run(ctx)

    def test_writes_a_manifest(self) -> None:
        backup = self.root / "r1-stock-backup"

        def fake_mtk(args: list[str]) -> CommandResult | None:
            if "mtk.py" in args:
                backup.mkdir()
                for name in ("vbmeta_a.bin", "boot_a.bin"):
                    (backup / name).write_bytes(b"data")
            return None

        ctx = self.context(FakeRunner(fake_mtk), FakeConsole())
        Backup().run(ctx)
        self.assertEqual(ctx.workspace.backup, backup)
        self.assertTrue((backup / "sha256-manifest.json").is_file())
        self.assertEqual(len(ctx.console.pauses), 1)  # type: ignore[attr-defined]


class HardenTest(PhaseTestCase):
    def test_only_changes_settings_that_differ(self) -> None:
        values = {"mobile_data_always_on": "0"}

        def settings(args: list[str]) -> CommandResult | None:
            if args[:3] == ["adb", "shell", "settings"]:
                if args[3] == "get":
                    return CommandResult(0, values.get(args[5], "null") + "\n")
                values[args[5]] = args[6]
            return None

        runner = FakeRunner(ADB_READY, settings)
        ctx = self.context(runner, FakeConsole(asked="dns.quad9.net"))
        Harden().run(ctx)
        puts = [c for c in runner.commands if c[:4] == ["adb", "shell", "settings", "put"]]
        self.assertNotIn("mobile_data_always_on", [c[5] for c in puts])
        self.assertEqual(values["screen_off_timeout"], "30000")
        self.assertEqual(values["private_dns_specifier"], "dns.quad9.net")
        self.assertEqual(values["private_dns_mode"], "hostname")
        self.assertTrue(runner.ran("adb", "shell", "svc", "bluetooth", "disable"))

        before = len(puts)
        Harden().run(ctx)
        puts = [c for c in runner.commands if c[:4] == ["adb", "shell", "settings", "put"]]
        self.assertEqual(len(puts), before, "a second run changes nothing")

    def test_bad_dns_answer_is_not_sent_to_the_device(self) -> None:
        runner = FakeRunner(ADB_READY)
        Harden().run(self.context(runner, FakeConsole(asked="x; reboot")))
        self.assertFalse(runner.ran("adb", "shell", "settings", "put", "global", "private_dns_mode"))

    def test_settings_that_do_not_stick_are_reported(self) -> None:
        console = FakeConsole()
        Harden().run(self.context(FakeRunner(ADB_READY), console))
        self.assertTrue(any("did not stick" in m for m in console.messages))


class AppsTest(PhaseTestCase):
    def test_installs_verified_apps_and_sets_home(self) -> None:
        resolve = answers(["adb", "shell", "cmd", "package", "resolve-activity"],
                          "priority=0\ndev.companion.launcher/dev.companion.app.MainActivity\n")
        runner = FakeRunner(ADB_READY, resolve)
        apk = self.root / "launcher.apk"
        apk.write_bytes(b"apk")
        ctx = self.context(runner, FakeConsole(), options=Options(launcher_apk=apk))
        paths = [self.prepare_artifact(ctx, app) for app in ctx.config.apps]
        Apps().run(ctx)
        for path in paths:
            self.assertTrue(runner.ran("adb", "install", "-r", str(path)))
        self.assertTrue(runner.ran("adb", "install", "-r", str(apk.resolve())))
        self.assertTrue(runner.ran("adb", "shell", "cmd", "package", "set-home-activity",
                                   "dev.companion.launcher/dev.companion.app.MainActivity"))

    def test_unverified_app_is_not_installed(self) -> None:
        runner = FakeRunner(ADB_READY)
        with self.assertRaises(SetupError):
            Apps().run(self.context(runner, FakeConsole()))
        self.assertFalse(runner.ran("adb", "install"))

    def test_missing_launcher_is_a_warning(self) -> None:
        runner = FakeRunner(ADB_READY)
        console = FakeConsole()
        config = parse_config(raw_config(apps=[]))
        Apps().run(self.context(runner, console, config=config))
        self.assertFalse(runner.ran("adb", "install"))
        self.assertTrue(any("No launcher APK" in m for m in console.messages))


class FinishTest(PhaseTestCase):
    def test_usb_debugging_stays_on_unless_confirmed(self) -> None:
        runner = FakeRunner()
        Finish().run(self.context(runner, FakeConsole(confirm=False)))
        self.assertEqual(runner.commands, [])
        Finish().run(self.context(runner, FakeConsole(confirm=True)))
        self.assertTrue(runner.ran("adb", "shell", "settings", "put", "global", "adb_enabled", "0"))


class DryRunTest(PhaseTestCase):
    def test_full_dry_run_reaches_the_end_without_writing(self) -> None:
        runner = FakeRunner(dry_run=True)
        state = MemoryStateStore()
        ctx = self.context(runner, FakeConsole(typed=["UNLOCK", "WIPE"]), state=state)
        before = sorted(p.name for p in self.root.rglob("*"))
        Pipeline(all_phases()).run(ctx, Selection(start_from="downloads"))
        self.assertEqual(sorted(p.name for p in self.root.rglob("*")), before)
        self.assertTrue(runner.ran("fastboot", "flash", "system"))
        self.assertTrue(state.is_done("finish"))


if __name__ == "__main__":
    unittest.main()
