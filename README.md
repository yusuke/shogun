# Shogun
Shogun is a GUI front end for [SDKMAN!](https://sdkman.io).
With Shogun, you can install JDKs, switch between JDKs at ease.
![Shogun](images/screenshot.png "Shogun at work")

## Supported platform
macOS (tested on Mojave 10.14.5)

## Launch Shogun
Download the latest binary from the [release page](https://github.com/yusuke/shogun/releases/), double-click the app icon to launch.
On macOS Mojave or later, you'll see a dialog from [Gatekeeper](https://support.apple.com/en-us/HT202491) saying nothing malicious was found. Click open to proceed. You won't see the dialog late on.
![Shogun](images/appIcon.png "APP Icon")
![Shogun](images/gatekeeper-alert.png "Alert from Gatekeeper")
 
## What does it offer?
Currently you can:
 - See the list of available Java distributions
 - Choose to make a specified distribution / version the default
 - Install or uninstall JDK, or any SDKs available from [SDKMAN!](https://sdkman.io)
 - Detect locally installed JDKs, register them with [SDKMAN!](https://sdkman.io)
 - Reveal specified JDK Home in Finder
  from OS Task tray.
  
## How to Build
Java 25 is required to build Shogun. Run `./gradlew build` to run the unit tests and build the executable JAR at `build/libs/shogun-1.0.11.jar`.

Integration tests are excluded by default. Run `./gradlew test -PintegrationTests` to include them.

To create a macOS application image, run `./gradlew packageApp`. `Shogun.app` will be located at `build/jpackage/`.
The bundled Java runtime is built with Jigsaw (`jlink`), includes only the required modules, and compresses runtime resources with `zip-6`.
The packaging task requires the JDK 25 `jpackage` tool. It defaults to an application image; on macOS, use `-PjpackageType=dmg` or `-PjpackageType=pkg` to request an installer package.

On Linux, the same task creates an application image at `build/jpackage/Shogun/`. Use `-PjpackageType=deb` to request a deb package (requires `fakeroot` and `binutils`). Packaging on Windows has not been verified.

To build a host-native executable, use GraalVM for JDK 25 with Native Image installed and run `GRAALVM_HOME=/path/to/graalvm ./gradlew nativeImage` (or pass `-PgraalvmHome=/path/to/graalvm`). The executable is written to `build/native-image/`; native executables are specific to the build OS and architecture. Native Image support for this AWT/SystemTray UI depends on GraalVM's platform support and is not guaranteed by a successful compilation.

On macOS, run `GRAALVM_HOME=/path/to/graalvm ./gradlew nativeApp` to create `build/native-app/Shogun.app`; `nativeImage` runs as a prerequisite. If you pass `-x nativeImage`, Gradle skips that build and `nativeApp` reuses the existing output in `build/native-image/`, failing with a rebuild hint if the executable is missing or no shared libraries are found. The app bundles the Native Image executable and its AWT shared libraries, and runs the macOS AWT event loop on the application main thread for menu-bar integration. The Quit menu stops this loop before exiting. Gradle output is ad-hoc signed for local use; `release/publish.py --native-image` applies Developer ID signing and notarization for a release.

## Updating Shogun

Shogun uses [sparkle4j](https://github.com/rygel/sparkle4j) to check a signed Sparkle appcast at startup, every 24 hours while the app is running, and when you click the enabled `Shogun <version>` menu item. The first periodic check occurs 24 hours after launch; checks do not run while the app is closed. Updates are disabled unless both an HTTPS appcast URL and an Ed25519 public key are configured at build time:

```shell
./gradlew packageApp \
  -PsparkleAppcastUrl=https://example.com/appcast.xml \
  -PsparklePublicKey=BASE64_ED25519_PUBLIC_KEY
```

The public key may be a raw 32-byte Ed25519 key or a Base64-encoded X.509 Ed25519 public key. Keep the corresponding private signing key out of the repository and out of the application; it is used only to sign release archives and their appcast entries. Missing or invalid settings fail closed and leave update checking disabled.

Automatic installation is supported for the macOS JVM app-image from `packageApp` and is implemented for the GraalVM Native Image app bundle from `nativeApp`. Both bundles include sparkle4j's updater helper and use a signed ZIP with a `macos` enclosure and its Ed25519 signature in the Sparkle appcast. Native Image updates are enabled only when the running executable is inside a macOS `.app` bundle with the helper present; an actual Native Image build and update application have not been verified in this environment. `dmg`/`pkg` and Windows/Linux installers are not supported for in-app updates. No release appcast or signing key is configured in this repository, so the feature remains disabled in default builds.

## Publishing a macOS release

Releases are built, notarized, and published locally to [GitHub Releases](https://github.com/yusuke/shogun/releases). The release workflow currently targets a single `arm64` feed; do not mix Intel and Apple Silicon items because sparkle4j selects by OS, not CPU architecture. See the [first-release and publishing guide](release/first-release.md) for credentials, signing-key setup, version/tag preparation, the initial appcast, and post-publication checks.

The default release is the JVM app-image. Add `--native-image` to build and publish the GraalVM Native Image app bundle instead; set `GRAALVM_HOME` to an arm64 GraalVM 25 installation with Native Image installed. For the first feed only, run `python3 release/publish.py --initial-appcast` (or add `--native-image` when the initial release should be native). Later releases use `python3 release/publish.py` or `python3 release/publish.py --native-image` to retain the published feed history. The script signs and notarizes the selected app bundle, signs its ZIP and appcast entry, then publishes both assets through a verified GitHub draft. It refuses to overwrite an existing release or mix architectures.

The appcast URL and public key are not provisioned in this repository. Until the maintainer configures the matching key and publishes the first feed, ordinary builds keep in-app updates disabled. Actual notarization, publication, and applying an update require the maintainer's Apple and GitHub credentials and a published release.