"""Typed configuration, loaded from setup.json with optional local overrides."""

from __future__ import annotations

import json
import re
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Iterable, Mapping

from r1setup.apksig import normalise_fingerprint
from r1setup.errors import SetupError

_HEX = {"sha256": re.compile(r"^[0-9a-f]{64}$"), "sha1": re.compile(r"^[0-9a-f]{40}$")}
_NAMESPACES = ("global", "secure", "system")
_HOSTNAME = re.compile(r"^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$")
_PACKAGE = re.compile(r"^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$")
_SAFE_TOKEN = re.compile(r"^[A-Za-z0-9_.:\-]+$")
_FILE_NAME = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_.\-]*$")


@dataclass(frozen=True)
class Artifact:
    """A file to download and verify before it is used."""

    id: str
    name: str
    url: str
    file_name: str
    sha256: str
    sha1: str
    source_page: str
    unpack: str = "none"
    signing_cert_sha256: str = ""

    @property
    def pinned(self) -> bool:
        return bool(self.sha256 or self.sha1 or self.signing_cert_sha256)

    @property
    def is_apk(self) -> bool:
        return self.file_name.lower().endswith(".apk")

    @property
    def unpacked_name(self) -> str:
        return self.file_name[: -len(".gz")] if self.unpack == "gz" else self.file_name


@dataclass(frozen=True)
class DeviceSetting:
    namespace: str
    key: str
    value: str
    why: str


@dataclass(frozen=True)
class Hardening:
    settings: tuple[DeviceSetting, ...]
    private_dns_hostname: str
    bluetooth: str
    disable_packages: tuple[str, ...]


@dataclass(frozen=True)
class SetupConfig:
    density: int
    boot_timeout_minutes: int
    fastboot_products: tuple[str, ...]
    mtkclient_repo: str
    mtkclient_ref: str
    gsi: Artifact
    apps: tuple[Artifact, ...]
    launcher_package: str
    launcher_apk: str
    hardening: Hardening


def is_hostname(value: str) -> bool:
    return bool(_HOSTNAME.match(value.lower()))


def deep_merge(base: Mapping[str, Any], override: Mapping[str, Any]) -> dict[str, Any]:
    """Objects merge key by key; anything else (lists included) is replaced."""
    merged = dict(base)
    for key, value in override.items():
        if isinstance(value, Mapping) and isinstance(merged.get(key), Mapping):
            merged[key] = deep_merge(merged[key], value)
        else:
            merged[key] = value
    return merged


def load_config(paths: Iterable[Path]) -> SetupConfig:
    """Load the first file and merge each later one over it. Missing later files are skipped."""
    raw: dict[str, Any] = {}
    for index, path in enumerate(paths):
        if not path.is_file():
            if index == 0:
                raise SetupError(f"Configuration file not found: {path}")
            continue
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError) as error:
            raise SetupError(f"{path} cannot be read as JSON: {error}") from error
        if not isinstance(data, dict):
            raise SetupError(f"{path} must contain a JSON object.")
        raw = deep_merge(raw, data)
    return parse_config(raw)


def parse_config(raw: Mapping[str, Any]) -> SetupConfig:
    try:
        device = raw["device"]
        mtk = raw["mtkclient"]
        launcher = raw["launcher"]
        hardening = raw["hardening"]
        config = SetupConfig(
            density=int(device["density"]),
            boot_timeout_minutes=int(device["bootTimeoutMinutes"]),
            fastboot_products=tuple(
                str(item).strip().lower() for item in device.get("fastbootProducts", [])
            ),
            mtkclient_repo=str(mtk["repo"]),
            mtkclient_ref=str(mtk["ref"]),
            gsi=_artifact(raw["gsi"]),
            apps=tuple(_artifact(item) for item in raw["apps"]),
            launcher_package=str(launcher["package"]),
            launcher_apk=str(launcher.get("apk", "")),
            hardening=Hardening(
                settings=tuple(_setting(item) for item in hardening["settings"]),
                private_dns_hostname=str(hardening.get("privateDnsHostname", "")).strip(),
                bluetooth=str(hardening.get("bluetooth", "leave")),
                disable_packages=tuple(str(item) for item in hardening.get("disablePackages", [])),
            ),
        )
    except (KeyError, TypeError, ValueError) as error:
        raise SetupError(f"Configuration is missing or has a bad value: {error!r}") from error
    _validate(config)
    return config


def _artifact(raw: Mapping[str, Any]) -> Artifact:
    return Artifact(
        id=str(raw["id"]),
        name=str(raw["name"]),
        url=str(raw.get("url", "")).strip(),
        file_name=str(raw["fileName"]),
        sha256=str(raw.get("sha256", "")).strip().lower(),
        sha1=str(raw.get("sha1", "")).strip().lower(),
        source_page=str(raw.get("sourcePage", "")),
        unpack=str(raw.get("unpack", "none")),
        signing_cert_sha256=normalise_fingerprint(str(raw.get("signingCertSha256", ""))),
    )


def _setting(raw: Mapping[str, Any]) -> DeviceSetting:
    return DeviceSetting(
        namespace=str(raw["namespace"]),
        key=str(raw["key"]),
        value=str(raw["value"]),
        why=str(raw.get("why", "")),
    )


def _validate(config: SetupConfig) -> None:
    if not 120 <= config.density <= 480:
        raise SetupError("device.density must be between 120 and 480.")
    if config.boot_timeout_minutes < 1:
        raise SetupError("device.bootTimeoutMinutes must be at least 1.")
    if not config.mtkclient_repo.startswith("https://"):
        raise SetupError("mtkclient.repo must be an https:// URL.")
    for product in config.fastboot_products:
        if not _SAFE_TOKEN.match(product):
            raise SetupError("device.fastbootProducts must be a list of simple product names.")
    if not _SAFE_TOKEN.match(config.mtkclient_ref) or config.mtkclient_ref.startswith("-"):
        raise SetupError("mtkclient.ref must be a commit hash or tag.")
    if not _PACKAGE.match(config.launcher_package):
        raise SetupError("launcher.package is not a valid Android package name.")

    seen: set[str] = set()
    for artifact in (config.gsi, *config.apps):
        label = f"Artifact '{artifact.id}'"
        if artifact.id in seen:
            raise SetupError(f"{label} is listed twice.")
        seen.add(artifact.id)
        if not _SAFE_TOKEN.match(artifact.id):
            raise SetupError(f"{label}: id may only contain letters, digits and . _ : -")
        if not _FILE_NAME.match(artifact.file_name):
            raise SetupError(f"{label}: fileName must be a plain file name, not a path.")
        if artifact.url and not artifact.url.startswith("https://"):
            raise SetupError(f"{label}: url must start with https://")
        if artifact.unpack not in ("none", "gz"):
            raise SetupError(f"{label}: unpack must be 'none' or 'gz'.")
        if artifact.unpack == "gz" and not artifact.file_name.endswith(".gz"):
            raise SetupError(f"{label}: unpack is 'gz' but fileName does not end in .gz")
        for kind in ("sha256", "sha1"):
            value = getattr(artifact, kind)
            if value and not _HEX[kind].match(value):
                raise SetupError(f"{label}: {kind} is not a valid hex digest.")
        if artifact.signing_cert_sha256:
            if not _HEX["sha256"].match(artifact.signing_cert_sha256):
                raise SetupError(f"{label}: signingCertSha256 is not a SHA-256 fingerprint.")
            if not artifact.is_apk:
                raise SetupError(f"{label}: signingCertSha256 only applies to .apk files.")

    hardening = config.hardening
    for setting in hardening.settings:
        if setting.namespace not in _NAMESPACES:
            raise SetupError(f"Setting {setting.key}: namespace must be one of {_NAMESPACES}.")
        if not _SAFE_TOKEN.match(setting.key) or not _SAFE_TOKEN.match(setting.value):
            raise SetupError(f"Setting {setting.key}: key and value must be simple tokens.")
    if hardening.private_dns_hostname and not is_hostname(hardening.private_dns_hostname):
        raise SetupError("hardening.privateDnsHostname is not a valid host name.")
    if hardening.bluetooth not in ("off", "leave"):
        raise SetupError("hardening.bluetooth must be 'off' or 'leave'.")
    for package in hardening.disable_packages:
        if not _PACKAGE.match(package):
            raise SetupError(f"hardening.disablePackages: '{package}' is not a package name.")
