# Build and run

[Home](../README.md) · [Platform matrix](feature-matrix.md) · [Test record](testing.md)

## Linux download

Download [the x86-64 ZIP and SHA256SUMS](https://github.com/KaBoom420/kmp-market-replay/releases/tag/v0.1.2) into one folder. Use a Java 21 installation with desktop modules. The portable ZIP contains the Linux native rendering library and application dependencies. You provide the Java runtime.

```sh
sha256sum --check --ignore-missing SHA256SUMS
unzip kmp-market-replay-0.1.2-linux-x64.zip
./MarketReplay/MarketReplay
```

Check that the Linux filename appears with `OK`. If your extractor drops the executable flag, run `chmod +x MarketReplay/MarketReplay`. Use a path without a colon. Set `JAVA_HOME` to select a different Java installation. The same launcher accepts `--help`, `--prepare` and [`--mcp`](mcp.md).

## Start from a clean checkout

Use JDK 21, Python 3.9+ and the checked-in Gradle wrapper. The first dependency resolution needs internet access. This project uses Kotlin 2.5.0, Compose Multiplatform 1.13.0 and Android Gradle Plugin 9.4.1. If your Gradle environment configures Android targets, set `ANDROID_HOME` to an installed SDK with Android API 37.2.

```sh
git clone --branch v0.1.2 https://github.com/KaBoom420/kmp-market-replay.git
cd kmp-market-replay
python3 tools/bootstrap.py
./gradlew jvmTest run
```

When updating from 0.1.0, move the previous chart cache aside with `mv .market-deps/compose-market-chart .market-deps/compose-market-chart-0.1.0` before running the bootstrap script. Skip this step on a clean checkout.

The bootstrap step downloads three public starter ZIPs. It checks each release SHA-256, extracts the Maven-format repositories under `.market-deps/` and verifies their file inventories on subsequent runs. For offline installation of these three dependencies, put the original ZIPs together in a folder and use `python3 tools/bootstrap.py --archives /absolute/path/to/archives`. Other Gradle dependencies must still be cached. No GitHub token, publication to Maven Local or sibling repository is required.

The Kotlin compiler has a 4 GiB maximum heap for large Wasm linking tasks. When building on a memory-constrained host, run one target at a time and add `--max-workers=1`. The app and compiler have separate memory settings.

## Desktop image with runtime

```sh
./gradlew createDistributable
./build/compose/binaries/main/app/MarketReplay/bin/MarketReplay
```

The second command is the Linux path. This build creates a local application image with a Java runtime. Native installers use the host OS toolchain. The downloadable desktop bundle in this release targets Linux x86-64. macOS and Windows desktop users can build from source. These desktop targets have not received the same release validation.

## Android

Install Android SDK platform 37.2, compatible build tools and platform tools. Use an API 26+ device or emulator. Open the root project in Android Studio and choose `androidApp`, or run

```sh
./gradlew :androidApp:assembleDebug
./gradlew :androidApp:installDebug
```

The debug APK is under `androidApp/build/outputs/apk/debug/`. The project includes no distribution signing keys.

## iOS

Use an Apple Silicon Mac with Xcode, the desired iOS simulator runtime, [XcodeGen](https://github.com/yonaskolb/XcodeGen) and the shared prerequisites above. Make sure the Xcode build environment can find JDK 21. Bootstrap dependencies from the repository root, then run

```sh
cd iosApp
xcodegen generate
open MarketReplay.xcodeproj
```

Choose the **MarketReplay** scheme and an arm64 iPhone or iPad simulator. Run the app or the UI test. A build phase invokes Gradle to create the shared `MarketReplayKit` framework. The deployment target is iOS 15. For physical hardware, select your signing team and a unique bundle identifier. Generated Xcode project files are disposable. Edit [project.yml](../iosApp/project.yml) to change the project definition.

## Browser

The [public demo](https://kaboom420.github.io/kmp-market-replay/) runs entirely in a WebAssembly GC capable browser. For local development, run `./gradlew wasmJsBrowserDevelopmentRun`. For a production build, run `./gradlew wasmJsBrowserDistribution`. To generate both release archives on Linux x86-64, use a fresh output directory.

```sh
./gradlew createDistributable wasmJsBrowserDistribution
python3 tools/package.py --out build/public-release
mkdir -p build/site/kmp-market-replay
unzip build/public-release/kmp-market-replay-0.1.2-web.zip -d build/site/kmp-market-replay
python3 -m http.server 8080 --bind 127.0.0.1 --directory build/site
```

Open [the local subpath](http://127.0.0.1:8080/kmp-market-replay/). On other hosts, package just the static site after the web build with `python3 tools/package.py --web-only --out build/public-web`. The release packager drops source maps, normalizes build-machine paths and includes the required WebAssembly modules, fonts, notices and `.nojekyll`. Serve the extracted ZIP over HTTPS or loopback HTTP. Serve `.wasm` as `application/wasm`. Keep relative paths intact. Files opened directly from disk will lack browser capabilities.

Public history and WebSockets depend on network availability and regional restrictions at the data source. There is no proxy. The page has a content security policy restricting connections to its own origin and public Binance data hosts. [Privacy and storage](https://kaboom420.github.io/kmp-market-replay/about.html)

## Preload history

The following example downloads completed days for one month. Its UTC end date is exclusive.

```sh
./MarketReplay --prepare BTCUSDT,ETHUSDT 2026-11-01 2026-12-01 --funding --filters
./MarketReplay --prepare BTCUSDT,ETHUSDT 2026-11-01 2026-12-01 --offline --funding --filters
```

The launcher above is the executable inside the extracted application folder. The source equivalent is `./gradlew prepareHistory --args="BTCUSDT 2026-11-01 2026-12-01 --funding --filters"`. Funding history is cached for the requested period. Prepare the exact period you intend to run offline.

## Local data

| Target | Location |
| --- | --- |
| Desktop Linux | `$XDG_DATA_HOME/market-replay` or `~/.local/share/market-replay` |
| Desktop macOS | `~/Library/Application Support/MarketReplay` |
| Desktop Windows | `%LOCALAPPDATA%/MarketReplay` |
| Android | Application files directory. Exports use Downloads on API 29+ and app-specific storage on older versions. |
| iOS | Application Support inside the app container. Exports go to Documents with file sharing enabled. |
| Web | Per-origin browser storage and Cache Storage. Exports are browser downloads. |

On desktop, `MARKET_REPLAY_HOME` overrides the root. Subdirectories include `strategies`, `paper-v1`, `rounds`, `cache` and `reports`. Optional speech and CLI sign-in use `voice` and `codex`. Keep the latter private. Back up your strategies and journals independently of downloads. Never publish your data directory.

[Download installer code](../tools/bootstrap.py) · [Packaging code](../tools/package.py) · [Testing](testing.md)
