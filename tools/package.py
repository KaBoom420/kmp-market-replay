#!/usr/bin/env python3
"""Stage public application bundles without a JDK, local source maps or test state."""
import argparse
import hashlib
from pathlib import Path
import re
import shutil
import stat
import tempfile
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parents[1]
VERSION = "0.1.2"
PREFIX = f"kmp-market-replay-{VERSION}"


def license_files(target):
    for name in ("NOTICE", "LICENSE", "THIRD-PARTY-NOTICES.txt", "TRADEMARKS.md"):
        shutil.copyfile(ROOT / name, target / name)


def stage_web(target):
    compiled = ROOT / "build/dist/wasmJs/productionExecutable"
    if not (compiled / "replay.js").is_file():
        raise SystemExit("Run ./gradlew wasmJsBrowserDistribution first.")
    target.mkdir()
    for name in ("about.html", "index.html", "icon.svg", "boot.js", "replay.js.LICENSE.txt"):
        shutil.copyfile(compiled / name, target / name)
    # Webpack can inline the local build path into Skiko's import.meta.url fallback.
    # Resolve relative to the deployed document, including a GitHub Pages subpath.
    js = (compiled / "replay.js").read_text(encoding="utf-8")
    js = re.sub(r"""["']file://[^"'\r\n]+/kotlin/skiko\.mjs["']""",
                'new URL("skiko.mjs",document.baseURI).href', js)
    js = re.sub(r"(?m)^//# sourceMappingURL=.*$", "", js)
    if "file:///" in js or str(ROOT) in js:
        raise ValueError("A local path is embedded in the web binary")
    (target / "replay.js").write_text(js.rstrip() + "\n", encoding="utf-8")
    modules = [path for path in compiled.glob("*.wasm") if path.name in js]
    if len(modules) < 2:
        raise ValueError("Missing WebAssembly module")
    for path in modules:
        shutil.copyfile(path, target / path.name)
    shutil.copytree(compiled / "composeResources", target / "composeResources")
    (target / ".nojekyll").touch()
    license_files(target)


def stage_linux(target):
    image = ROOT / "build/compose/binaries/main/app/MarketReplay/lib"
    compiled = image / "app"
    native = "libskiko-linux-x64.so"
    if not (compiled / native).is_file():
        raise SystemExit("Run ./gradlew createDistributable on x86-64 Linux first.")
    target.mkdir()
    lib = target / "lib"
    lib.mkdir()
    classpath = []
    for line in (compiled / "MarketReplay.cfg").read_text(encoding="utf-8").splitlines():
        if line.startswith("app.classpath="):
            name = line.removeprefix("app.classpath=$APPDIR/")
            if not name.endswith(".jar") or Path(name).name != name or ":" in name:
                raise ValueError("Unexpected classpath entry")
            shutil.copyfile(compiled / name, lib / name)
            classpath.append(name)
    if not any(n.startswith("kmp-market-replay-jvm") for n in classpath):
        raise ValueError("Missing application JAR")
    (lib / "classpath.txt").write_text("\n".join(classpath) + "\n", encoding="utf-8")
    for name in (native, native + ".sha256"):
        shutil.copyfile(compiled / name, lib / name)
    shutil.copyfile(image / "MarketReplay.png", target / "MarketReplay.png")
    shutil.copytree(compiled / "resources", lib / "resources")
    shutil.copyfile(ROOT / "tools/MarketReplay", target / "MarketReplay")
    (target / "MarketReplay").chmod(0o755)
    (target / "START-HERE.txt").write_text(
        "Market Replay " + VERSION + " for x86-64 Linux\n\n"
        "Install Java 21 or later with desktop support. No Java runtime is bundled.\n"
        "From this directory run ./MarketReplay (chmod +x MarketReplay if needed).\n"
        "The generated sample runs offline. No exchange credentials are required.\n"
        "The program only simulates orders. Leave it open during forward tests.\n"
        "Guide and source: https://github.com/KaBoom420/kmp-market-replay\n", encoding="utf-8")
    license_files(target)


def bundle(folder, dest, prefix=""):
    with ZipFile(dest, mode="x", compression=ZIP_DEFLATED, compresslevel=8) as z:
        for path in sorted(folder.rglob("*")):
            if path.is_symlink():
                raise ValueError(f"Refusing a symbolic link at {path}")
            if not path.is_file():
                continue
            name = prefix + path.relative_to(folder).as_posix()
            header = ZipInfo(name, (2026, 1, 1, 0, 0, 0))
            header.create_system = 3
            header.external_attr = (stat.S_IFREG | (0o755 if name.endswith("/MarketReplay") else 0o644)) << 16
            z.writestr(header, path.read_bytes(), compress_type=ZIP_DEFLATED)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=ROOT / "build/archives")
    parser.add_argument("--web-only", action="store_true")
    args = parser.parse_args()
    args.out.mkdir(exist_ok=True, parents=True)
    names = ["web"] if args.web_only else ["linux-x64", "web"]
    files = [args.out / f"{PREFIX}-{name}.zip" for name in names]
    checksum = args.out / "SHA256SUMS"
    if any(f.exists() for f in files + [checksum]):
        raise SystemExit("Choose an empty output folder with --out")
    with tempfile.TemporaryDirectory(dir=args.out) as folder:
        work = Path(folder)
        for name, file in zip(names, files):
            if name == "web":
                stage_web(work / name)
            else:
                stage_linux(work / name)
            bundle(work / name, work / file.name, "MarketReplay/" if name == "linux-x64" else "")
        lines = []
        for f in files:
            (work / f.name).rename(f)
            lines.append(f"{hashlib.sha256(f.read_bytes()).hexdigest()}  {f.name}")
        checksum.write_text("\n".join(lines) + "\n", encoding="utf-8")
        print(checksum.read_text(encoding="utf-8"), end="")


if __name__ == "__main__":
    main()
