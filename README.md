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

On macOS, run `GRAALVM_HOME=/path/to/graalvm ./gradlew nativeApp` to create `build/native-app/Shogun.app`; `nativeImage` runs as a prerequisite. If you pass `-x nativeImage`, Gradle skips that build and `nativeApp` reuses the existing output in `build/native-image/`, failing with a rebuild hint if the executable is missing or no shared libraries are found. The app bundles the Native Image executable and its AWT shared libraries, and runs the macOS AWT event loop on the application main thread for menu-bar integration. The Quit menu stops this loop before exiting. The bundle is ad-hoc signed for local use; it is not Developer ID signed or notarized.