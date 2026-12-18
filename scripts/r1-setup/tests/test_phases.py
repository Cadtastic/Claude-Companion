from __future__ import annotations

import hashlib
import json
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
from r1setup.phases.base import ADB_SERIAL_KEY, FASTBOOT_SERIAL_KEY
from r1setup.phases.finish import Finish
from r1setup.phases.firstboot import FirstBoot
from r1setup.phases.flash import Flash
from r1setup.phases.harden import Harden
from r1setup.phases.unlock import Unlock
from r1setup.pipeline import Pipeline, Selection
from r1setup.ports import CommandResult
from tests.fakes import (
    ADB_MODEL,
    ADB_NONE,
    ADB_READY,
    BOOTLOADER,
    FASTBOOT_NONE,
    FASTBOOT_READY,
    LOCKED,
    PRODUCT,
    SILENT,
    UNLOCKED,
    FakeConsole,
    FakeRunner,
    answers,
    getvar,
    make_context,
    raw_config,
    sequence,
    unpinned,
)

CHANGING = {"-w", "flash", "flashing", "erase", "format", "reboot", "reboot-fastboot"}
VBMETA_BYTES = b"AVB0" + b"\0" * 60


def changing(runner: FakeRunner) -> list[list[str]]:
    """Every fastboot or adb command that changes the device, without `-s <serial>`."""
    commands = [unpinned(c) for c in runner.commands]
    return [
        c for c in commands
        if (c[0] == "fastboot" and c[1] in CHANGING) or c[:2] == ["adb", "reboot"]
    ]


class PhaseTestCase(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self._tmp.cleanup)
        self.root = Path(self._tmp.name)

    def context(self, runner: FakeRunner, console: FakeConsole, **kwargs: object) -> Context:
        return make_context(self.root, runner=runner, console=console, **kwargs)  # type: ignore[arg-type]

    def write_backup(self, ctx: Context, vbmeta: bytes = VBMETA_BYTES) -> None:
        folder = ctx.workspace.backup
        folder.mkdir(parents=True, exist_ok=True)
        files = {"vbmeta_a.bin": vbmeta, "boot_a.bin": b"ANDROID!"}
        for name, data in files.items():
            (folder / name).write_bytes(data)
        manifest = {name: hashlib.sha256(data).hexdigest() for name, data in files.items()}
        (folder / "sha256-manifest.json").write_text(json.dumps(manifest), encoding="utf-8")

    def prepare_artifact(self, ctx: Context, artifact: object) -> Path:
        path = ctx.workspace.downloads / artifact.unpacked_name  # type: ignore[attr-defined]
        path.write_bytes(b"image")
        key = f"artifact.{artifact.id}:{artifact.file_name}.usableSha256"  # type: ignore[attr-defined]
        ctx.state.set(key, hashlib.sha256(b"image").hexdigest())
        return path

    def flashable(self, runner: FakeRunner, console: FakeConsole, **kwargs: object):
        ctx = self.context(runner, console, **kwargs)
        self.write_backup(ctx)
        return ctx, self.prepare_artifact(ctx, ctx.config.gsi)


class FlashTest(PhaseTestCase):
    def in_bootloader(self, *extra):
        return FakeRunner(*extra, FASTBOOT_READY, PRODUCT, UNLOCKED, getvar("is-userspace", "no", "yes"))

    def test_declined_wipe_changes_nothing(self) -> None:
        runner = self.in_bootloader()
        ctx, _ = self.flashable(runner, FakeConsole(typed=["wipe"]))
        with self.assertRaises(Aborted):
            Flash().run(ctx)
        self.assertEqual(changing(runner), [])

    def test_prompt_names_the_device_and_comes_before_any_change(self) -> None:
        console = FakeConsole(typed=["WIPE"])
        runner = self.in_bootloader()
        ctx, _ = self.flashable(runner, console)
        Flash().run(ctx)
        message, word = console.typed_prompts[0]
        self.assertEqual(word, "WIPE")
        self.assertIn("'r1', serial R1SERIAL", message)
        self.assertEqual(ctx.state.get(FASTBOOT_SERIAL_KEY), "R1SERIAL")

    def test_wipe_flashes_in_the_documented_order_pinned_to_the_serial(self) -> None:
        runner = self.in_bootloader()
        ctx, image = self.flashable(runner, FakeConsole(typed=["WIPE"]))
        ctx.state.mark_done("harden")
        Flash().run(ctx)
        vbmeta = str(ctx.workspace.backup / "vbmeta_a.bin")
        self.assertEqual(changing(runner), [
            ["fastboot", "-w"],
            ["fastboot", "flash", "--disable-verity", "--disable-verification", "vbmeta", vbmeta],
            ["fastboot", "reboot-fastboot"],
            ["fastboot", "flash", "system", str(image)],
            ["fastboot", "reboot"],
        ])
        for command in runner.commands:
            if unpinned(command) in changing(runner):
                self.assertEqual(command[1:3], ["-s", "R1SERIAL"], command)
        self.assertFalse(ctx.state.is_done("harden"), "a wipe must make later phases run again")

    def test_failure_after_the_wipe_still_resets_later_phases(self) -> None:
        fails = answers(["fastboot", "reboot-fastboot"], code=1)

        class Failing(FakeRunner):
            def run(self, argv, **kwargs):  # type: ignore[no-untyped-def]
                result = super().run(argv, **kwargs)
                if not result.ok and kwargs.get("check", True):
                    raise SetupError("command failed")
                return result

        runner = Failing(fails, FASTBOOT_READY, PRODUCT, UNLOCKED, BOOTLOADER)
        ctx, _ = self.flashable(runner, FakeConsole(typed=["WIPE"]))
        ctx.state.mark_done("harden")
        ctx.state.set(ADB_SERIAL_KEY, "R1SERIAL")
        with self.assertRaises(SetupError):
            Flash().run(ctx)
        self.assertTrue(runner.ran("fastboot", "-w"))
        self.assertFalse(ctx.state.is_done("harden"))
        self.assertIsNone(ctx.state.get(ADB_SERIAL_KEY))

    def test_unreadable_manifest_is_an_error_not_a_crash(self) -> None:
        for content in (b"[]", b"{", b"\xff\xfe\x00"):
            with self.subTest(content=content):
                runner = self.in_bootloader()
                ctx, _ = self.flashable(runner, FakeConsole(typed=["WIPE"]))
                (ctx.workspace.backup / "sha256-manifest.json").write_bytes(content)
                with self.assertRaises(SetupError):
                    Flash().run(ctx)
                self.assertEqual(runner.commands, [])

    def test_keep_data_never_wipes(self) -> None:
        console = FakeConsole(typed=["FLASH"])
        runner = self.in_bootloader()
        ctx, image = self.flashable(runner, console, options=Options(keep_data=True))
        ctx.state.mark_done("harden")
        Flash().run(ctx)
        self.assertEqual(changing(runner), [
            ["fastboot", "reboot-fastboot"],
            ["fastboot", "flash", "system", str(image)],
            ["fastboot", "reboot"],
        ])
        self.assertTrue(ctx.state.is_done("harden"))

    def test_keep_data_still_needs_a_backup(self) -> None:
        runner = self.in_bootloader()
        ctx = self.context(runner, FakeConsole(typed=["FLASH"]), options=Options(keep_data=True))
        self.prepare_artifact(ctx, ctx.config.gsi)
        with self.assertRaises(SetupError):
            Flash().run(ctx)
        self.assertEqual(runner.commands, [])

    def test_leaves_fastbootd_for_the_bootloader_first(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, PRODUCT, UNLOCKED,
                            getvar("is-userspace", "yes", "no", "yes"))
        ctx, _ = self.flashable(runner, FakeConsole(typed=["WIPE"]))
        Flash().run(ctx)
        self.assertEqual(changing(runner)[0], ["fastboot", "reboot", "bootloader"])
        self.assertTrue(any("'r1', serial R1SERIAL is in fastbootd" in m for m in ctx.console.messages))  # type: ignore[attr-defined]
        self.assertLess(runner.index_of("fastboot", "reboot", "bootloader"),
                        runner.index_of("fastboot", "-w"))

    def test_refuses_a_locked_bootloader(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, PRODUCT, LOCKED, BOOTLOADER)
        ctx, _ = self.flashable(runner, FakeConsole(typed=["WIPE"]))
        with self.assertRaises(SetupError):
            Flash().run(ctx)
        self.assertEqual(changing(runner), [])

    def test_refuses_without_backup_or_verified_image(self) -> None:
        runner = self.in_bootloader()
        ctx = self.context(runner, FakeConsole(typed=["WIPE"]))
        with self.assertRaises(SetupError):
            Flash().run(ctx)
        self.write_backup(ctx)
        with self.assertRaises(SetupError):
            Flash().run(ctx)
        self.assertEqual(runner.commands, [])

    def test_refuses_a_vbmeta_that_is_not_a_vbmeta_image(self) -> None:
        runner = self.in_bootloader()
        ctx = self.context(runner, FakeConsole(typed=["WIPE"]))
        self.write_backup(ctx, vbmeta=b"\0" * 64)
        self.prepare_artifact(ctx, ctx.config.gsi)
        with self.assertRaises(SetupError):
            Flash().run(ctx)
        self.assertEqual(runner.commands, [])

    def test_refuses_files_that_changed_after_verification(self) -> None:
        for victim in ("vbmeta", "image"):
            with self.subTest(victim=victim):
                runner = self.in_bootloader()
                ctx, image = self.flashable(runner, FakeConsole(typed=["WIPE"]))
                if victim == "image":
                    image.write_bytes(b"tampered")
                else:
                    (ctx.workspace.backup / "vbmeta_a.bin").write_bytes(b"AVB0tampered")
                with self.assertRaises(SetupError):
                    Flash().run(ctx)
                self.assertEqual(runner.commands, [])

    def test_refuses_when_two_devices_are_in_fastboot(self) -> None:
        two = answers(["fastboot", "devices"], "R1SERIAL\tfastboot\nPHONE\tfastboot\n")
        runner = FakeRunner(two, PRODUCT, UNLOCKED, BOOTLOADER)
        ctx, _ = self.flashable(runner, FakeConsole(typed=["WIPE"]))
        with self.assertRaises(SetupError):
            Flash().run(ctx)
        self.assertEqual(changing(runner), [])

    def test_refuses_a_product_outside_the_configured_list(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, getvar("product", "pixel"), UNLOCKED, BOOTLOADER)
        config = parse_config(raw_config(device__fastbootProducts=["r1"]))
        console = FakeConsole(typed=["WIPE"])
        ctx, _ = self.flashable(runner, console, config=config)
        with self.assertRaises(SetupError):
            Flash().run(ctx)
        self.assertEqual(console.typed_prompts, [])
        self.assertEqual(changing(runner), [])

    def changes_serial(self):
        devices = sequence(["fastboot", "devices"],
                           *[CommandResult(0, "R1SERIAL\tfastboot\n")] * 3,
                           CommandResult(0, "OTHER\tfastboot\n"))
        return FakeRunner(devices, getvar("product", "r1", "other"), UNLOCKED,
                          getvar("is-userspace", "no", "yes"))

    def test_a_different_serial_after_the_mode_switch_needs_the_word_again(self) -> None:
        runner = self.changes_serial()
        console = FakeConsole(typed=["WIPE"])
        ctx, _ = self.flashable(runner, console)
        with self.assertRaises(Aborted):
            Flash().run(ctx)
        self.assertIn("'other', serial OTHER", console.typed_prompts[1][0])
        self.assertFalse(runner.ran("fastboot", "flash", "system"))
        self.assertEqual(changing(runner)[-1], ["fastboot", "reboot-fastboot"])

    def test_a_confirmed_serial_change_is_followed_but_not_remembered(self) -> None:
        runner = self.changes_serial()
        ctx, _ = self.flashable(runner, FakeConsole(typed=["WIPE", "WIPE"]))
        Flash().run(ctx)
        self.assertEqual(runner.issued("fastboot", "flash", "system")[1:3], ["-s", "OTHER"])
        self.assertEqual(ctx.state.get(FASTBOOT_SERIAL_KEY), "R1SERIAL")

    def test_same_serial_with_another_product_after_the_switch_needs_the_word(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, getvar("product", "r1", "something-else"), UNLOCKED,
                            getvar("is-userspace", "no", "yes"))
        console = FakeConsole(typed=["WIPE"])
        ctx, _ = self.flashable(runner, console)
        with self.assertRaises(Aborted):
            Flash().run(ctx)
        self.assertIn("'something-else', serial R1SERIAL", console.typed_prompts[1][0])
        self.assertFalse(runner.ran("fastboot", "flash", "system"))

    def test_waits_for_fastbootd_itself_not_just_for_a_device(self) -> None:
        # The bootloader is still listed for two polls after reboot-fastboot.
        runner = FakeRunner(FASTBOOT_READY, PRODUCT, UNLOCKED,
                            getvar("is-userspace", "no", "no", "no", "yes"))
        ctx, _ = self.flashable(runner, FakeConsole(typed=["WIPE"]))
        Flash().run(ctx)
        self.assertTrue(runner.ran("fastboot", "flash", "system"))

    def test_unread_products_never_count_as_the_same_device(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, getvar("product", SILENT), UNLOCKED,
                            getvar("is-userspace", "no", "yes"))
        console = FakeConsole(typed=["WIPE"])
        ctx, _ = self.flashable(runner, console)
        with self.assertRaises(Aborted):
            Flash().run(ctx)
        self.assertIn("'unknown product'", console.typed_prompts[0][0])
        self.assertEqual(len(console.typed_prompts), 2, "asked again after the mode switch")
        self.assertFalse(runner.ran("fastboot", "flash", "system"))

    def test_a_listed_device_that_does_not_answer_is_not_taken_for_the_bootloader(self) -> None:
        # Leaving fastbootd: still listed but silent for two polls, then the bootloader.
        runner = FakeRunner(FASTBOOT_READY, PRODUCT, UNLOCKED,
                            getvar("is-userspace", "yes", SILENT, SILENT, "no", "yes"))
        ctx, _ = self.flashable(runner, FakeConsole(typed=["WIPE"]))
        Flash().run(ctx)
        polls = [c for c in runner.commands if unpinned(c)[:3] == ["fastboot", "getvar", "is-userspace"]]
        self.assertEqual(len(polls), 5)
        self.assertEqual(ctx.state.get(FASTBOOT_SERIAL_KEY), "R1SERIAL")

    def test_never_reaching_fastbootd_stops_before_the_system_flash(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, PRODUCT, UNLOCKED, BOOTLOADER)
        ctx, _ = self.flashable(runner, FakeConsole(typed=["WIPE"]))
        with self.assertRaisesRegex(SetupError, "fastbootd"):
            Flash().run(ctx)
        self.assertFalse(runner.ran("fastboot", "flash", "system"))

    def test_two_devices_sharing_one_serial_are_refused(self) -> None:
        twins = answers(["fastboot", "devices"],
                        "0123456789ABCDEF\tfastboot\n0123456789ABCDEF\tfastboot\n")
        runner = FakeRunner(twins, PRODUCT, UNLOCKED, BOOTLOADER)
        console = FakeConsole(typed=["WIPE"])
        ctx, _ = self.flashable(runner, console)
        with self.assertRaisesRegex(SetupError, "2 devices"):
            Flash().run(ctx)
        self.assertEqual(console.typed_prompts, [])
        self.assertEqual(changing(runner), [])

    def test_warns_when_the_serial_differs_from_last_time(self) -> None:
        console = FakeConsole(typed=["nope"])
        runner = self.in_bootloader()
        ctx, _ = self.flashable(runner, console)
        ctx.state.set(FASTBOOT_SERIAL_KEY, "OTHERSERIAL")
        with self.assertRaises(Aborted):
            Flash().run(ctx)
        self.assertIn("NOT the device", console.typed_prompts[0][0])

    def phone_only(self):
        """The R1 is off; a different phone is attached with USB debugging on."""
        fastboot = sequence(["fastboot", "devices"], CommandResult(0, ""),
                            CommandResult(0, "PHONESERIAL\tfastboot\n"))
        adb = answers(["adb", "devices"], "List of devices attached\nPHONESERIAL\tdevice\n")
        model = answers(["adb", "shell", "getprop", "ro.product.model"], "Pixel 8\n")
        return FakeRunner(fastboot, adb, model, getvar("product", "shiba"), UNLOCKED, BOOTLOADER)

    def test_another_phone_is_not_rebooted_or_wiped_when_declined(self) -> None:
        runner = self.phone_only()
        console = FakeConsole(typed=["WIPE"], confirm=False)
        ctx, _ = self.flashable(runner, console)
        with self.assertRaises(Aborted):
            Flash().run(ctx)
        self.assertIn("'Pixel 8', serial PHONESERIAL", console.confirms[0])
        self.assertEqual(changing(runner), [])
        self.assertEqual(console.typed_prompts, [])

    def test_wipe_prompt_shows_the_other_phone_even_if_adb_was_confirmed(self) -> None:
        runner = self.phone_only()
        console = FakeConsole(typed=[], confirm=True)
        ctx, _ = self.flashable(runner, console)
        with self.assertRaises(Aborted):
            Flash().run(ctx)
        self.assertEqual(changing(runner), [["adb", "reboot", "bootloader"]])
        self.assertEqual(runner.issued("adb", "reboot", "bootloader")[1:3], ["-s", "PHONESERIAL"])
        self.assertIn("'shiba', serial PHONESERIAL", console.typed_prompts[0][0])


class UnlockTest(PhaseTestCase):
    def test_needs_a_backup_first(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, PRODUCT, LOCKED, BOOTLOADER)
        with self.assertRaises(SetupError):
            Unlock().run(self.context(runner, FakeConsole(typed=["UNLOCK"])))
        self.assertEqual(runner.commands, [])

    def test_already_unlocked_is_left_alone(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, PRODUCT, UNLOCKED, BOOTLOADER)
        console = FakeConsole()
        ctx = self.context(runner, console)
        self.write_backup(ctx)
        Unlock().run(ctx)
        self.assertEqual(changing(runner), [])
        self.assertEqual(console.typed_prompts, [])

    def test_declined_unlock_changes_nothing(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, PRODUCT, LOCKED, BOOTLOADER)
        ctx = self.context(runner, FakeConsole(typed=[""]))
        self.write_backup(ctx)
        with self.assertRaises(Aborted):
            Unlock().run(ctx)
        self.assertEqual(changing(runner), [])

    def test_unlocks_the_named_device_and_checks_the_result(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, PRODUCT, getvar("unlocked", "no", "yes"), BOOTLOADER)
        console = FakeConsole(typed=["UNLOCK"])
        ctx = self.context(runner, console)
        self.write_backup(ctx)
        Unlock().run(ctx)
        self.assertEqual(changing(runner), [["fastboot", "flashing", "unlock"]])
        self.assertEqual(runner.issued("fastboot", "flashing", "unlock")[1:3], ["-s", "R1SERIAL"])
        self.assertIn("'r1', serial R1SERIAL", console.typed_prompts[0][0])
        self.assertTrue(any("Watch the R1" in m for m in console.messages))

    def test_leaves_fastbootd_before_unlocking(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, PRODUCT, getvar("unlocked", "no", "yes"),
                            getvar("is-userspace", "yes", "no"))
        ctx = self.context(runner, FakeConsole(typed=["UNLOCK"]))
        self.write_backup(ctx)
        Unlock().run(ctx)
        self.assertEqual(changing(runner), [["fastboot", "reboot", "bootloader"],
                                            ["fastboot", "flashing", "unlock"]])

    def test_a_different_device_after_the_unlock_is_not_queried_as_the_r1(self) -> None:
        devices = sequence(["fastboot", "devices"],
                           *[CommandResult(0, "R1SERIAL\tfastboot\n")] * 2,
                           CommandResult(0, "OTHER\tfastboot\n"))
        runner = FakeRunner(devices, PRODUCT, LOCKED, BOOTLOADER)
        ctx = self.context(runner, FakeConsole(typed=["UNLOCK"]))
        self.write_backup(ctx)
        with self.assertRaisesRegex(SetupError, "no longer reports"):
            Unlock().run(ctx)

    def test_an_unreadable_product_after_the_unlock_is_not_an_error(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, getvar("product", "r1", SILENT),
                            getvar("unlocked", "no", "yes"), BOOTLOADER)
        ctx = self.context(runner, FakeConsole(typed=["UNLOCK"]))
        self.write_backup(ctx)
        Unlock().run(ctx)
        self.assertTrue(any("Bootloader unlocked" in m for m in ctx.console.messages))  # type: ignore[attr-defined]

    def test_reports_an_unlock_that_did_not_take(self) -> None:
        runner = FakeRunner(FASTBOOT_READY, PRODUCT, LOCKED, BOOTLOADER)
        ctx = self.context(runner, FakeConsole(typed=["UNLOCK"]))
        self.write_backup(ctx)
        with self.assertRaises(SetupError):
            Unlock().run(ctx)


class BackupTest(PhaseTestCase):
    def test_existing_backup_is_not_read_again(self) -> None:
        runner = FakeRunner()
        ctx = self.context(runner, FakeConsole())
        self.write_backup(ctx)
        Backup().run(ctx)
        self.assertEqual(runner.commands, [])

    def fake_mtk(self, vbmeta: bytes):
        backup = self.root / "r1-stock-backup"

        def responder(args: list[str]) -> CommandResult | None:
            if "mtk.py" in args:
                backup.mkdir(exist_ok=True)
                (backup / "vbmeta_a.bin").write_bytes(vbmeta)
                (backup / "boot_a.bin").write_bytes(b"ANDROID!")
            return None

        return backup, responder

    def test_incomplete_or_corrupt_backup_stops_the_run(self) -> None:
        with self.assertRaises(SetupError):
            Backup().run(self.context(FakeRunner(), FakeConsole()))
        backup, responder = self.fake_mtk(vbmeta=b"\0\0\0\0garbage")
        with self.assertRaises(SetupError):
            Backup().run(self.context(FakeRunner(responder), FakeConsole()))
        self.assertFalse((backup / "sha256-manifest.json").exists())

    def test_writes_a_manifest(self) -> None:
        backup, responder = self.fake_mtk(vbmeta=VBMETA_BYTES)
        console = FakeConsole()
        Backup().run(self.context(FakeRunner(responder), console))
        manifest = json.loads((backup / "sha256-manifest.json").read_text(encoding="utf-8"))
        self.assertEqual(manifest["vbmeta_a.bin"], hashlib.sha256(VBMETA_BYTES).hexdigest())
        self.assertEqual(len(console.pauses), 1)


class AdbTargetTest(PhaseTestCase):
    def test_asks_once_then_remembers_and_pins_the_serial(self) -> None:
        runner = FakeRunner(ADB_READY, ADB_MODEL)
        console = FakeConsole()
        ctx = self.context(runner, console)
        Finish().run(ctx)  # does not need adb until the person agrees
        Harden().run(ctx)
        Harden().run(ctx)
        asked = [m for m in console.confirms if "Is this your R1" in m]
        self.assertEqual(len(asked), 1)
        self.assertIn("'R1', serial R1SERIAL", asked[0])
        self.assertEqual(runner.issued("adb", "shell", "svc")[1:3], ["-s", "R1SERIAL"])

    def test_same_serial_with_another_model_is_asked_about_again(self) -> None:
        state = MemoryStateStore()
        first = FakeConsole()
        Harden().run(self.context(FakeRunner(ADB_READY, ADB_MODEL), first, state=state))
        other = answers(["adb", "shell", "getprop", "ro.product.model"], "Some phone\n")
        second = FakeConsole(confirm=False)
        with self.assertRaises(Aborted):
            Harden().run(self.context(FakeRunner(ADB_READY, other), second, state=state))
        self.assertIn("'Some phone'", second.confirms[0])

    def test_declining_the_device_changes_nothing(self) -> None:
        runner = FakeRunner(ADB_READY, ADB_MODEL)
        with self.assertRaises(Aborted):
            Harden().run(self.context(runner, FakeConsole(confirm=False)))
        self.assertFalse(runner.ran("adb", "shell", "settings", "put"))

    def test_two_adb_devices_stop_the_run(self) -> None:
        for listing in ("A\tdevice\nB\tdevice\n", "SAME\tdevice\nSAME\tdevice\n"):
            with self.subTest(listing=listing):
                two = answers(["adb", "devices"], "List of devices attached\n" + listing)
                runner = FakeRunner(two)
                with self.assertRaises(SetupError):
                    Harden().run(self.context(runner, FakeConsole()))
                self.assertFalse(runner.ran("adb", "shell", "settings", "put"))

    def test_no_device_pauses_then_fails(self) -> None:
        console = FakeConsole()
        with self.assertRaises(SetupError):
            Harden().run(self.context(FakeRunner(ADB_NONE), console))
        self.assertEqual(len(console.pauses), 1)


class FirstBootTest(PhaseTestCase):
    def test_shows_the_steps_before_waiting_and_sets_density(self) -> None:
        devices = sequence(
            ["adb", "devices"],
            CommandResult(0, "List of devices attached\n"),
            CommandResult(0, "List of devices attached\nR1SERIAL\tunauthorized\n"),
            CommandResult(0, "List of devices attached\nR1SERIAL\tdevice\n"),
        )
        booted = answers(["adb", "shell", "getprop", "sys.boot_completed"], "1\n")
        runner = FakeRunner(devices, booted, ADB_MODEL)
        console = FakeConsole()
        FirstBoot().run(self.context(runner, console))
        self.assertIn("USB debugging", console.messages[0])
        self.assertEqual(console.pauses, [])
        self.assertEqual(runner.issued("adb", "shell", "wm"),
                         ["adb", "-s", "R1SERIAL", "shell", "wm", "density", "180"])

    def test_gives_up_with_a_clear_error(self) -> None:
        with self.assertRaises(SetupError):
            FirstBoot().run(self.context(FakeRunner(ADB_NONE), FakeConsole()))


class HardenTest(PhaseTestCase):
    def test_only_changes_settings_that_differ(self) -> None:
        values = {"mobile_data_always_on": "0"}

        def settings(args: list[str]) -> CommandResult | None:
            if args[:3] == ["adb", "shell", "settings"]:
                if args[3] == "get":
                    return CommandResult(0, values.get(args[5], "null") + "\n")
                values[args[5]] = args[6]
            return None

        def puts() -> list[list[str]]:
            return [c for c in map(unpinned, runner.commands)
                    if c[:4] == ["adb", "shell", "settings", "put"]]

        runner = FakeRunner(ADB_READY, ADB_MODEL, settings)
        ctx = self.context(runner, FakeConsole(asked="dns.quad9.net"))
        Harden().run(ctx)
        self.assertNotIn("mobile_data_always_on", [c[5] for c in puts()])
        self.assertEqual(values["screen_off_timeout"], "30000")
        self.assertEqual(values["private_dns_specifier"], "dns.quad9.net")
        self.assertEqual(values["private_dns_mode"], "hostname")
        self.assertTrue(runner.ran("adb", "shell", "svc", "bluetooth", "disable"))

        before = len(puts())
        Harden().run(ctx)
        self.assertEqual(len(puts()), before, "a second run changes nothing")

    def test_bad_dns_answer_is_not_sent_to_the_device(self) -> None:
        runner = FakeRunner(ADB_READY, ADB_MODEL)
        Harden().run(self.context(runner, FakeConsole(asked="x; reboot")))
        self.assertFalse(runner.ran("adb", "shell", "settings", "put", "global", "private_dns_mode"))

    def test_settings_that_do_not_stick_are_reported(self) -> None:
        console = FakeConsole()
        Harden().run(self.context(FakeRunner(ADB_READY, ADB_MODEL), console))
        self.assertTrue(any("did not stick" in m for m in console.messages))


RESOLVE = answers(["adb", "shell", "cmd", "package", "resolve-activity"],
                  "priority=0\ndev.companion.launcher/dev.companion.app.MainActivity\n")


class AppsTest(PhaseTestCase):
    def test_installs_verified_apps_and_sets_home(self) -> None:
        runner = FakeRunner(ADB_READY, ADB_MODEL, RESOLVE)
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
        runner = FakeRunner(ADB_READY, ADB_MODEL)
        with self.assertRaises(SetupError):
            Apps().run(self.context(runner, FakeConsole()))
        self.assertFalse(runner.ran("adb", "install"))

    def test_missing_launcher_is_a_warning(self) -> None:
        runner = FakeRunner(ADB_READY, ADB_MODEL)
        console = FakeConsole()
        config = parse_config(raw_config(apps=[]))
        Apps().run(self.context(runner, console, config=config))
        self.assertFalse(runner.ran("adb", "install"))
        self.assertTrue(any("No launcher APK" in m for m in console.messages))

    def test_remembered_launcher_must_be_unchanged(self) -> None:
        apk = self.root / "launcher.apk"
        apk.write_bytes(b"apk")
        config = parse_config(raw_config(apps=[]))
        state = MemoryStateStore()
        first = FakeRunner(ADB_READY, ADB_MODEL, RESOLVE)
        Apps().run(self.context(first, FakeConsole(), config=config, state=state,
                                options=Options(launcher_apk=apk)))
        again = FakeRunner(ADB_READY, ADB_MODEL, RESOLVE)
        Apps().run(self.context(again, FakeConsole(), config=config, state=state))
        self.assertTrue(again.ran("adb", "install", "-r", str(apk.resolve())))

        apk.write_bytes(b"something else")
        changed = FakeRunner(ADB_READY, ADB_MODEL, RESOLVE)
        with self.assertRaises(SetupError):
            Apps().run(self.context(changed, FakeConsole(), config=config, state=state))
        self.assertFalse(changed.ran("adb", "install"))


class FinishTest(PhaseTestCase):
    def test_usb_debugging_stays_on_unless_confirmed(self) -> None:
        runner = FakeRunner(ADB_READY, ADB_MODEL)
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
