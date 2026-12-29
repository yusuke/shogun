import base64
import shutil
import subprocess
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

from publish import (
    ReleaseError,
    extract_changelog_section,
    generate_appcast,
    release_build_command,
    sign_archive,
    verify_sparkle_helper,
    verify_signing_key,
)


class ReleasePublishingTest(unittest.TestCase):
    def test_extracts_notes_for_requested_version(self):
        changelog = """# Changelog

## [2.0.0] - 2026-12-28
- Update checks every 24 hours.
- Sign & notarize app images.

## [1.0.0] - 2025-01-01
- Previous release.
"""

        release_date, notes = extract_changelog_section(changelog, "2.0.0")

        self.assertEqual("2026-12-28", release_date)
        self.assertIn("Sign & notarize", notes)
        self.assertNotIn("Previous release", notes)

    def test_rejects_missing_or_empty_changelog_entry(self):
        with self.assertRaises(ReleaseError):
            extract_changelog_section("# Changelog\n", "2.0.0")
        with self.assertRaises(ReleaseError):
            extract_changelog_section("## [2.0.0] - 2026-12-28\n\n## [1.0.0] - 2025-01-01\n- Old\n", "2.0.0")
        with self.assertRaises(ReleaseError):
            extract_changelog_section("## [2.0.0] - 2026-02-31\n- Notes\n", "2.0.0")

    def test_generates_escaped_appcast_and_keeps_old_release(self):
        old_appcast = """<?xml version="1.0"?>
<rss version="2.0" xmlns:sparkle="http://www.andymatuschak.org/xml-namespaces/sparkle"
     xmlns:shogun="https://github.com/yusuke/shogun/appcast">
  <channel><title>Shogun</title><link>https://github.com/yusuke/shogun/releases</link>
    <item><title>Shogun 1.9.0</title><sparkle:version>1.9.0</sparkle:version>
      <enclosure url="https://example.test/old.zip" length="10" sparkle:edSignature="old"
                 shogun:architecture="arm64" />
    </item>
  </channel>
</rss>"""

        result = generate_appcast(
            old_appcast,
            "2.0.0",
            "2026-12-28",
            "https://github.com/yusuke/shogun/releases/download/v2.0.0/Shogun-2.0.0-macos.zip",
            123,
            "signed-value",
            "Fix SDKMAN! & update <safety>.",
            "arm64",
        )
        root = ET.fromstring(result)
        channel = root.find("channel")
        items = channel.findall("item")

        self.assertEqual(["2.0.0", "1.9.0"], [item.find("{http://www.andymatuschak.org/xml-namespaces/sparkle}version").text for item in items])
        self.assertEqual("Fix SDKMAN! & update <safety>.", items[0].find("description").text)
        self.assertEqual("signed-value", items[0].find("enclosure").get("{http://www.andymatuschak.org/xml-namespaces/sparkle}edSignature"))
        self.assertEqual("macos", items[0].find("enclosure").get("{http://www.andymatuschak.org/xml-namespaces/sparkle}os"))
        self.assertEqual("macos", items[1].find("enclosure").get("{http://www.andymatuschak.org/xml-namespaces/sparkle}os"))
        self.assertIn(b"&amp;", result)
        self.assertIn(b"&lt;safety&gt;", result)

    def test_selects_jvm_or_native_image_release_task(self):
        self.assertEqual(
            ["./gradlew", "packageApp", "-PsparkleAppcastUrl=feed", "-PsparklePublicKey=key"],
            release_build_command(False, "feed", "key"),
        )
        self.assertEqual(
            ["./gradlew", "nativeApp", "-PsparkleAppcastUrl=feed", "-PsparklePublicKey=key"],
            release_build_command(True, "feed", "key"),
        )

    def test_requires_executable_sparkle_helper_in_release_bundle(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            app_bundle = Path(temporary_directory) / "Shogun.app"
            helper = app_bundle / "Contents" / "MacOS" / "sparkle4j-updater"
            helper.parent.mkdir(parents=True)

            with self.assertRaises(ReleaseError):
                verify_sparkle_helper(app_bundle)

            helper.touch()
            with self.assertRaises(ReleaseError):
                verify_sparkle_helper(app_bundle)

            helper.chmod(0o755)
            verify_sparkle_helper(app_bundle)

    def test_refuses_duplicate_version_and_architecture_mix(self):
        existing = generate_appcast(
            None,
            "1.9.0",
            "2026-01-01",
            "https://example.test/old.zip",
            10,
            "old-signature",
            "Old notes",
            "arm64",
        ).decode("utf-8")
        with self.assertRaises(ReleaseError):
            generate_appcast(existing, "1.9.0", "2026-01-01", "https://example.test/new.zip", 10, "sig", "notes", "arm64")
        with self.assertRaises(ReleaseError):
            generate_appcast(existing, "2.0.0", "2026-01-01", "https://example.test/new.zip", 10, "sig", "notes", "x86_64")

    def test_ed25519_key_match_and_archive_signature(self):
        openssl = shutil.which("openssl")
        if openssl is None:
            self.skipTest("OpenSSL is required for local release signing tests.")
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = Path(temporary_directory)
            private_key = directory / "private.pem"
            other_private_key = directory / "other-private.pem"
            public_key_pem = directory / "public.pem"
            archive = directory / "archive.zip"
            signature_file = directory / "signature.bin"
            subprocess.run([openssl, "genpkey", "-algorithm", "ED25519", "-out", str(private_key)], check=True)
            subprocess.run([openssl, "genpkey", "-algorithm", "ED25519", "-out", str(other_private_key)], check=True)
            private_key.chmod(0o600)
            other_private_key.chmod(0o600)
            public_der = subprocess.run(
                [openssl, "pkey", "-in", str(private_key), "-pubout", "-outform", "DER"],
                check=True,
                capture_output=True,
            ).stdout
            public_key = base64.b64encode(public_der).decode("ascii")
            archive.write_bytes(b"notarized app image archive")

            verify_signing_key(public_key, private_key, openssl)
            verify_signing_key(base64.b64encode(public_der[-32:]).decode("ascii"), private_key, openssl)
            with self.assertRaises(ReleaseError):
                verify_signing_key(public_key, other_private_key, openssl)
            signature = sign_archive(archive, private_key, openssl)
            signature_file.write_bytes(base64.b64decode(signature))
            subprocess.run(
                [openssl, "pkey", "-in", str(private_key), "-pubout", "-out", str(public_key_pem)],
                check=True,
            )
            subprocess.run(
                [
                    openssl,
                    "pkeyutl",
                    "-verify",
                    "-pubin",
                    "-inkey",
                    str(public_key_pem),
                    "-rawin",
                    "-in",
                    str(archive),
                    "-sigfile",
                    str(signature_file),
                ],
                check=True,
            )


if __name__ == "__main__":
    unittest.main()