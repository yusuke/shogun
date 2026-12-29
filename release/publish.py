#!/usr/bin/env python3
"""Build, notarize, sign, and publish a Shogun macOS app bundle release."""

from __future__ import annotations

import argparse
import base64
import datetime
import email.utils
import json
import os
import platform
import re
import shutil
import stat
import subprocess
import sys
import urllib.error
import urllib.request
import zipfile
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path


PROJECT_ROOT = Path(__file__).resolve().parents[1]
REPOSITORY = "yusuke/shogun"
APPCAST_URL = "https://github.com/yusuke/shogun/releases/latest/download/appcast.xml"
SPARKLE_NAMESPACE = "http://www.andymatuschak.org/xml-namespaces/sparkle"
SHOGUN_NAMESPACE = "https://github.com/yusuke/shogun/appcast"
MAX_APPCAST_BYTES = 5 * 1024 * 1024
ED25519_SPKI_PREFIX = bytes.fromhex("302a300506032b6570032100")
VERSION_PATTERN = re.compile(r"\A\d+\.\d+\.\d+\Z")

ET.register_namespace("sparkle", SPARKLE_NAMESPACE)
ET.register_namespace("shogun", SHOGUN_NAMESPACE)


class ReleaseError(Exception):
    pass


@dataclass(frozen=True)
class ReleaseConfig:
    public_key: str
    private_key_path: Path
    signing_identity: str
    team_id: str
    notary_profile: str
    openssl: str
    mac_architecture: str


def run_command(command: list[str], *, capture_output: bool = False, text: bool = True) -> subprocess.CompletedProcess:
    try:
        result = subprocess.run(
            command,
            cwd=PROJECT_ROOT,
            capture_output=capture_output,
            text=text,
            check=False,
        )
    except OSError as error:
        raise ReleaseError(f"Could not run {command[0]}: {error}") from error
    if result.returncode != 0:
        details = ""
        if capture_output:
            output = result.stdout or ""
            errors = result.stderr or ""
            details = (output + errors).strip()
        suffix = f"\n{details}" if details else ""
        raise ReleaseError(f"Command failed with exit code {result.returncode}: {command[0]}{suffix}")
    return result


def read_properties(path: Path) -> dict[str, str]:
    properties: dict[str, str] = {}
    try:
        lines = path.read_text(encoding="utf-8").splitlines()
    except OSError as error:
        raise ReleaseError(f"Cannot read release configuration {path}: {error}") from error
    for line_number, raw_line in enumerate(lines, start=1):
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        if "=" not in line:
            raise ReleaseError(f"Invalid release configuration at {path}:{line_number}; expected key=value.")
        key, value = (part.strip() for part in line.split("=", 1))
        if not key or key in properties:
            raise ReleaseError(f"Empty or duplicate release configuration key at {path}:{line_number}.")
        properties[key] = value
    return properties


def load_release_config(path: Path) -> ReleaseConfig:
    properties = read_properties(path)
    expected_keys = {
        "sparklePublicKey",
        "sparklePrivateKeyPath",
        "signingIdentity",
        "teamId",
        "notaryProfile",
        "opensslPath",
        "macArchitecture",
    }
    unknown_keys = set(properties) - expected_keys
    missing_keys = expected_keys - set(properties)
    if unknown_keys or missing_keys:
        raise ReleaseError(
            f"Invalid release configuration; missing={sorted(missing_keys)}, unknown={sorted(unknown_keys)}."
        )
    if not properties["sparklePublicKey"]:
        raise ReleaseError("sparklePublicKey must be set to the Base64 Ed25519 public key.")
    try:
        decoded_key = base64.b64decode(properties["sparklePublicKey"], validate=True)
    except ValueError as error:
        raise ReleaseError("sparklePublicKey must be valid Base64.") from error
    if len(decoded_key) != 32 and not (
        len(decoded_key) == len(ED25519_SPKI_PREFIX) + 32
        and decoded_key.startswith(ED25519_SPKI_PREFIX)
    ):
        raise ReleaseError("sparklePublicKey must encode a raw 32-byte or X.509 Ed25519 public key.")

    key_path = Path(properties["sparklePrivateKeyPath"])
    if not key_path.is_absolute():
        raise ReleaseError("sparklePrivateKeyPath must be an absolute path outside this checkout.")
    key_path = key_path.resolve()
    if not key_path.is_file():
        raise ReleaseError(f"Sparkle private key was not found at {key_path}.")
    if key_path.is_relative_to(PROJECT_ROOT.resolve()):
        raise ReleaseError("Keep the Sparkle private key outside the Shogun checkout.")
    if stat.S_IMODE(key_path.stat().st_mode) & 0o077:
        raise ReleaseError(f"Restrict permissions on {key_path} to the owner (for example: chmod 600).")

    openssl_setting = properties["opensslPath"]
    openssl = str(Path(openssl_setting)) if os.sep in openssl_setting else shutil.which(openssl_setting)
    if not openssl or not Path(openssl).is_file():
        raise ReleaseError(f"OpenSSL executable was not found: {openssl_setting}.")
    if properties["macArchitecture"] not in {"arm64", "x86_64"}:
        raise ReleaseError("macArchitecture must be arm64 or x86_64.")
    for key in ("signingIdentity", "teamId", "notaryProfile"):
        if not properties[key]:
            raise ReleaseError(f"{key} must not be empty.")
    return ReleaseConfig(
        public_key=properties["sparklePublicKey"],
        private_key_path=key_path,
        signing_identity=properties["signingIdentity"],
        team_id=properties["teamId"],
        notary_profile=properties["notaryProfile"],
        openssl=openssl,
        mac_architecture=properties["macArchitecture"],
    )


def verify_signing_key(public_key: str, private_key_path: Path, openssl: str) -> None:
    passphrase_args = []
    if os.environ.get("SPARKLE_PRIVATE_KEY_PASSPHRASE"):
        passphrase_args = ["-passin", "env:SPARKLE_PRIVATE_KEY_PASSPHRASE"]
    result = run_command(
        [openssl, "pkey", "-in", str(private_key_path), *passphrase_args, "-pubout", "-outform", "DER"],
        capture_output=True,
        text=False,
    )
    public_der = result.stdout
    configured_key = base64.b64decode(public_key, validate=True)
    raw_key = public_der[len(ED25519_SPKI_PREFIX):] if public_der.startswith(ED25519_SPKI_PREFIX) else b""
    if configured_key not in (public_der, raw_key):
        raise ReleaseError("Sparkle private key does not match sparklePublicKey in release.properties.")


def sign_archive(archive_path: Path, private_key_path: Path, openssl: str) -> str:
    passphrase_args = []
    if os.environ.get("SPARKLE_PRIVATE_KEY_PASSPHRASE"):
        passphrase_args = ["-passin", "env:SPARKLE_PRIVATE_KEY_PASSPHRASE"]
    result = run_command(
        [
            openssl,
            "pkeyutl",
            "-sign",
            "-inkey",
            str(private_key_path),
            *passphrase_args,
            "-rawin",
            "-in",
            str(archive_path),
        ],
        capture_output=True,
        text=False,
    )
    return base64.b64encode(result.stdout).decode("ascii")


def extract_changelog_section(markdown: str, version: str) -> tuple[str, str]:
    if not VERSION_PATTERN.fullmatch(version):
        raise ReleaseError(f"Release version must be stable SemVer (major.minor.patch): {version}.")
    heading = re.compile(rf"^## \[{re.escape(version)}\] - (\d{{4}}-\d{{2}}-\d{{2}})$")
    lines = markdown.splitlines()
    matches = [(index, heading.fullmatch(line)) for index, line in enumerate(lines)]
    matches = [(index, match) for index, match in matches if match]
    if len(matches) != 1:
        raise ReleaseError(f"CHANGELOG.md must contain exactly one '## [{version}] - YYYY-MM-DD' heading.")
    index, match = matches[0]
    release_date = match.group(1)
    try:
        datetime.date.fromisoformat(release_date)
    except ValueError as error:
        raise ReleaseError(f"Invalid changelog release date: {release_date}.") from error
    end = next((position for position in range(index + 1, len(lines)) if lines[position].startswith("## ")), len(lines))
    notes = "\n".join(lines[index + 1:end]).strip()
    if not notes:
        raise ReleaseError(f"CHANGELOG.md has no release notes for {version}.")
    return release_date, notes


def gradle_version() -> str:
    build_file = (PROJECT_ROOT / "build.gradle.kts").read_text(encoding="utf-8")
    match = re.search(r'^version\s*=\s*"([^"\n]+)"\s*$', build_file, re.MULTILINE)
    if not match:
        raise ReleaseError("Could not read the project version from build.gradle.kts.")
    return match.group(1)


def _sparkle_tag(name: str) -> str:
    return f"{{{SPARKLE_NAMESPACE}}}{name}"


def _shogun_tag(name: str) -> str:
    return f"{{{SHOGUN_NAMESPACE}}}{name}"


def generate_appcast(
    existing_xml: str | None,
    version: str,
    release_date: str,
    archive_url: str,
    archive_length: int,
    signature: str,
    notes: str,
    architecture: str,
) -> bytes:
    if not VERSION_PATTERN.fullmatch(version):
        raise ReleaseError(f"Invalid appcast version: {version}.")
    if architecture not in {"arm64", "x86_64"}:
        raise ReleaseError(f"Unsupported macOS architecture: {architecture}.")
    if not archive_url.startswith("https://") or archive_length <= 0 or not signature:
        raise ReleaseError("Appcast enclosure requires an HTTPS URL, positive length, and signature.")
    try:
        pub_date = email.utils.format_datetime(
            datetime.datetime.combine(
                datetime.date.fromisoformat(release_date),
                datetime.time.min,
                tzinfo=datetime.timezone.utc,
            )
        )
    except ValueError as error:
        raise ReleaseError(f"Invalid appcast release date: {release_date}.") from error

    if existing_xml is None:
        root = ET.Element("rss", {"version": "2.0"})
        channel = ET.SubElement(root, "channel")
        ET.SubElement(channel, "title").text = "Shogun"
        ET.SubElement(channel, "link").text = "https://github.com/yusuke/shogun/releases"
        ET.SubElement(channel, "description").text = "Shogun macOS application updates"
    else:
        try:
            root = ET.fromstring(existing_xml)
        except ET.ParseError as error:
            raise ReleaseError("The published appcast is not valid XML.") from error
        if root.tag != "rss":
            raise ReleaseError("The published appcast root element must be rss.")
        channels = root.findall("channel")
        if len(channels) != 1:
            raise ReleaseError("The published appcast must contain exactly one channel.")
        channel = channels[0]

    items = channel.findall("item")
    versions: set[str] = set()
    for item in items:
        version_elements = item.findall(_sparkle_tag("version"))
        if len(version_elements) != 1 or not version_elements[0].text:
            raise ReleaseError("Every existing appcast item must have exactly one sparkle:version.")
        old_version = version_elements[0].text
        if old_version in versions:
            raise ReleaseError(f"Existing appcast contains duplicate version {old_version}.")
        versions.add(old_version)
        enclosures = item.findall("enclosure")
        if len(enclosures) != 1 or enclosures[0].get(_shogun_tag("architecture")) != architecture:
            raise ReleaseError("Existing appcast architecture is missing or differs from this release build.")
        enclosure_os = enclosures[0].get(_sparkle_tag("os"))
        if enclosure_os not in {None, "macos"}:
            raise ReleaseError("Existing appcast contains a non-macOS enclosure.")
        enclosures[0].set(_sparkle_tag("os"), "macos")
    if version in versions:
        raise ReleaseError(f"Appcast already contains version {version}; refusing to replace a release.")

    item = ET.Element("item")
    ET.SubElement(item, "title").text = f"Shogun {version}"
    ET.SubElement(item, "pubDate").text = pub_date
    ET.SubElement(item, _sparkle_tag("version")).text = version
    ET.SubElement(item, _sparkle_tag("shortVersionString")).text = version
    ET.SubElement(item, _sparkle_tag("os")).text = "macos"
    ET.SubElement(item, _sparkle_tag("minimumJavaVersion")).text = "25"
    ET.SubElement(item, "description").text = notes
    ET.SubElement(
        item,
        "enclosure",
        {
            "url": archive_url,
            "length": str(archive_length),
            "type": "application/octet-stream",
            _sparkle_tag("edSignature"): signature,
            _sparkle_tag("os"): "macos",
            _shogun_tag("architecture"): architecture,
        },
    )
    first_item_index = next((index for index, child in enumerate(channel) if child.tag == "item"), len(channel))
    channel.insert(first_item_index, item)
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)


def fetch_existing_appcast(initial_appcast: bool) -> str | None:
    request = urllib.request.Request(APPCAST_URL, headers={"User-Agent": "Shogun-release"})
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            content = response.read(MAX_APPCAST_BYTES + 1)
    except urllib.error.HTTPError as error:
        if error.code == 404 and initial_appcast:
            return None
        if error.code == 404:
            raise ReleaseError("No appcast exists yet; pass --initial-appcast only for the first feed.") from error
        raise ReleaseError(f"Could not fetch the current appcast (HTTP {error.code}).") from error
    except urllib.error.URLError as error:
        raise ReleaseError(f"Could not fetch the current appcast: {error.reason}.") from error
    if initial_appcast:
        raise ReleaseError("An appcast already exists; omit --initial-appcast so its history is retained.")
    if len(content) > MAX_APPCAST_BYTES:
        raise ReleaseError("The current appcast exceeds the 5 MiB safety limit.")
    try:
        return content.decode("utf-8")
    except UnicodeDecodeError as error:
        raise ReleaseError("The current appcast is not UTF-8.") from error


def validate_repository_tag(version: str) -> str:
    tag = f"v{version}"
    status = run_command(["git", "status", "--porcelain"], capture_output=True).stdout
    if status.strip():
        raise ReleaseError("Commit and clean the checkout before preparing a release.")
    head = run_command(["git", "rev-parse", "HEAD"], capture_output=True).stdout.strip()
    try:
        tagged_commit = run_command(
            ["git", "rev-parse", "--verify", f"refs/tags/{tag}^{{commit}}"],
            capture_output=True,
        ).stdout.strip()
    except ReleaseError as error:
        raise ReleaseError(f"Create and push tag {tag} for the release commit before publishing.") from error
    if tagged_commit != head:
        raise ReleaseError(f"Local tag {tag} must point at the current clean HEAD.")
    return tag


def check_github_release_does_not_exist(tag: str) -> None:
    run_command(["gh", "auth", "status", "--hostname", "github.com"])
    result = run_command(
        ["gh", "release", "list", "--repo", REPOSITORY, "--limit", "1000", "--json", "tagName"],
        capture_output=True,
    )
    try:
        releases = json.loads(result.stdout)
    except json.JSONDecodeError as error:
        raise ReleaseError("Could not parse GitHub release list.") from error
    if any(release.get("tagName") == tag for release in releases):
        raise ReleaseError(f"GitHub release {tag} already exists; releases are never overwritten.")


def current_architecture() -> str:
    machine = platform.machine().lower()
    if machine in {"arm64", "aarch64"}:
        return "arm64"
    if machine in {"x86_64", "amd64"}:
        return "x86_64"
    raise ReleaseError(f"Unsupported macOS release architecture: {machine}.")


def release_build_command(native_image: bool, appcast_url: str, public_key: str) -> list[str]:
    task = "nativeApp" if native_image else "packageApp"
    return ["./gradlew", task, f"-PsparkleAppcastUrl={appcast_url}", f"-PsparklePublicKey={public_key}"]


def verify_codesign(app: Path, config: ReleaseConfig) -> None:
    run_command(["codesign", "--verify", "--deep", "--strict", "--verbose=2", str(app)])
    result = run_command(["codesign", "--display", "--verbose=4", str(app)], capture_output=True)
    details = (result.stdout or "") + (result.stderr or "")
    if f"Authority={config.signing_identity}" not in details or f"TeamIdentifier={config.team_id}" not in details:
        raise ReleaseError("The app bundle is not signed with the configured Developer ID identity and team.")


def verify_app_archive(archive_path: Path) -> None:
    try:
        with zipfile.ZipFile(archive_path) as archive:
            names = archive.namelist()
            if archive.testzip() is not None:
                raise ReleaseError("The release ZIP failed its CRC check.")
    except (OSError, zipfile.BadZipFile) as error:
        raise ReleaseError(f"Could not validate release ZIP {archive_path}.") from error
    top_level = {name.split("/", 1)[0] for name in names if name}
    if not top_level.issubset({"Shogun.app", "__MACOSX"}) or "Shogun.app" not in top_level:
        raise ReleaseError("Release ZIP must contain Shogun.app at its root; only __MACOSX metadata may accompany it.")
    if "Shogun.app/Contents/Info.plist" not in names:
        raise ReleaseError("Release ZIP does not contain Shogun.app/Contents/Info.plist.")


def verify_sparkle_helper(app_bundle: Path) -> None:
    helper = app_bundle / "Contents" / "MacOS" / "sparkle4j-updater"
    if not helper.is_file() or not os.access(helper, os.X_OK):
        raise ReleaseError(f"App bundle does not contain an executable Sparkle updater helper: {helper}.")


def prepare_and_publish(args: argparse.Namespace) -> None:
    if sys.platform != "darwin":
        raise ReleaseError("Release publishing is supported only on macOS.")
    version = gradle_version()
    release_date, notes = extract_changelog_section((PROJECT_ROOT / "CHANGELOG.md").read_text(encoding="utf-8"), version)
    config = load_release_config(args.config)
    architecture = current_architecture()
    if architecture != config.mac_architecture:
        raise ReleaseError(
            f"This feed is fixed to {config.mac_architecture}; refusing to publish a {architecture} build."
        )
    verify_signing_key(config.public_key, config.private_key_path, config.openssl)
    tag = validate_repository_tag(version)
    check_github_release_does_not_exist(tag)
    existing_appcast = fetch_existing_appcast(args.initial_appcast)

    release_directory = PROJECT_ROOT / "build" / "releases" / version
    if release_directory.exists():
        raise ReleaseError(f"Release staging directory already exists: {release_directory}.")
    release_directory.mkdir(parents=True)

    run_command(release_build_command(args.native_image, APPCAST_URL, config.public_key))
    app_directory = "native-app" if args.native_image else "jpackage"
    app = PROJECT_ROOT / "build" / app_directory / "Shogun.app"
    if not app.is_dir():
        raise ReleaseError(f"The selected release task did not create {app}.")
    verify_sparkle_helper(app)
    run_command(
        [
            "codesign",
            "--force",
            "--deep",
            "--options",
            "runtime",
            "--timestamp",
            "--entitlements",
            str(PROJECT_ROOT / "package" / "entitlement.plist"),
            "--sign",
            config.signing_identity,
            str(app),
        ]
    )
    verify_codesign(app, config)

    notary_archive = release_directory / f"Shogun-{version}-notarization.zip"
    run_command(["ditto", "-c", "-k", "--sequesterRsrc", "--keepParent", str(app), str(notary_archive)])
    run_command(
        [
            "xcrun",
            "notarytool",
            "submit",
            str(notary_archive),
            "--keychain-profile",
            config.notary_profile,
            "--wait",
        ]
    )
    run_command(["xcrun", "stapler", "staple", "--verbose", str(app)])
    run_command(["xcrun", "stapler", "validate", "--verbose", str(app)])
    run_command(["spctl", "--assess", "--type", "execute", "--verbose=4", str(app)])
    verify_codesign(app, config)

    archive_path = release_directory / f"Shogun-{version}-macos.zip"
    run_command(["ditto", "-c", "-k", "--sequesterRsrc", "--keepParent", str(app), str(archive_path)])
    verify_app_archive(archive_path)
    signature = sign_archive(archive_path, config.private_key_path, config.openssl)
    archive_url = f"https://github.com/{REPOSITORY}/releases/download/{tag}/{archive_path.name}"
    appcast = generate_appcast(
        existing_appcast,
        version,
        release_date,
        archive_url,
        archive_path.stat().st_size,
        signature,
        notes,
        architecture,
    )
    appcast_path = release_directory / "appcast.xml"
    appcast_path.write_bytes(appcast)
    notes_path = release_directory / "release-notes.md"
    notes_path.write_text(notes + "\n", encoding="utf-8")

    run_command(
        [
            "gh",
            "release",
            "create",
            tag,
            "--repo",
            REPOSITORY,
            "--verify-tag",
            "--draft",
            "--title",
            f"Shogun {version}",
            "--notes-file",
            str(notes_path),
            str(archive_path),
            str(appcast_path),
        ]
    )
    result = run_command(
        ["gh", "release", "view", tag, "--repo", REPOSITORY, "--json", "databaseId,isDraft,assets"],
        capture_output=True,
    )
    try:
        draft = json.loads(result.stdout)
    except json.JSONDecodeError as error:
        raise ReleaseError("Could not verify the GitHub draft release.") from error
    asset_names = {asset.get("name") for asset in draft.get("assets", [])}
    if not draft.get("isDraft") or not {archive_path.name, appcast_path.name}.issubset(asset_names):
        raise ReleaseError("GitHub draft is missing its required assets; it was left unpublished for inspection.")

    run_command(
        [
            "gh",
            "api",
            "--method",
            "PATCH",
            f"repos/{REPOSITORY}/releases/{draft['databaseId']}",
            "-F",
            "draft=false",
        ]
    )
    published = run_command(
        ["gh", "release", "view", tag, "--repo", REPOSITORY, "--json", "isDraft"],
        capture_output=True,
    )
    if json.loads(published.stdout).get("isDraft"):
        raise ReleaseError("GitHub release remains a draft; verify it and publish manually when ready.")
    print(f"Published {tag} with {archive_path.name} and appcast.xml.")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--config",
        type=Path,
        default=PROJECT_ROOT / "release" / "release.properties",
        help="Path to local release.properties (default: release/release.properties).",
    )
    parser.add_argument(
        "--initial-appcast",
        action="store_true",
        help="Start a feed only when the stable appcast URL returns HTTP 404; never replace an existing feed.",
    )
    parser.add_argument(
        "--native-image",
        action="store_true",
        help="Build and publish the GraalVM Native Image macOS app instead of the JVM app-image.",
    )
    args = parser.parse_args(argv)
    try:
        prepare_and_publish(args)
    except (OSError, ReleaseError) as error:
        print(f"Release failed: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())