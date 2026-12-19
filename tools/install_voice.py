#!/usr/bin/env python3
"""Opt-in desktop dictation. Python 3.12+, CMake and a C++ compiler. No API credentials."""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import tempfile
from urllib.request import HTTPRedirectHandler, build_opener

VERSION = "1.9.6"
COMMIT = "96ec4d9823e9d0211944172da35f9f29134af990"
SOURCE = (f"https://codeload.github.com/ggml-org/whisper.cpp/tar.gz/{COMMIT}",
          "4d46e659151f31535b3947e322a58b0c604d3cbe93dfb284294e989a19d25ad7", 10_070_481)
MODEL = ("https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo-q5_0.bin",
         "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2", 574_041_195)


class SecureRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if not newurl.startswith("https://"):
            raise ValueError("An HTTPS download was redirected to an insecure URL")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def root():
    if os.environ.get("MARKET_REPLAY_HOME"):
        return Path(os.environ["MARKET_REPLAY_HOME"])
    if sys.platform == "darwin":
        return Path.home() / "Library/Application Support/MarketReplay"
    if sys.platform == "win32":
        return Path(os.environ.get("LOCALAPPDATA") or Path.home() / "AppData/Local") / "MarketReplay"
    return Path(os.environ.get("XDG_DATA_HOME") or Path.home() / ".local/share") / "market-replay"


def fetch(package, filename, local=None):
    url, digest, size = package
    sha = hashlib.sha256()
    print(f"Checking {filename.name}  ({size / 1e6:.1f} MB)", flush=True)
    stream = local.open("rb") if local else build_opener(SecureRedirect()).open(url, timeout=120)
    with stream, filename.open("xb") as target:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            if target.tell() + len(chunk) > size:
                raise ValueError("Unexpected download size")
            target.write(chunk)
            sha.update(chunk)
    if filename.stat().st_size != size or sha.hexdigest() != digest:
        raise ValueError(f"SHA-256 or size mismatch for {filename.name}")


def install(home: Path, source=None, model=None):
    if sys.version_info < (3, 12):
        raise SystemExit("Use Python 3.12 or newer for safe archive extraction.")
    if not shutil.which("cmake"):
        raise SystemExit("Install CMake and a C++ compiler first.")
    dest = home / "voice"
    if dest.exists() or dest.is_symlink():
        raise SystemExit(f"Leaving existing installation untouched at {dest}")
    home.mkdir(mode=0o700, parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=home) as local:
        work = Path(local)
        package = work / "source.tar.gz"
        fetch(SOURCE, package, source)
        with tarfile.open(package, "r:gz") as archive:
            archive.extractall(work, filter="data")
        src = work / f"whisper.cpp-{COMMIT}"
        build = work / "build"
        subprocess.run(["cmake", "-S", src, "-B", build, "-DCMAKE_BUILD_TYPE=Release",
                        "-DGGML_NATIVE=OFF", "-DGGML_CUDA=OFF", "-DGGML_METAL=OFF", "-DBUILD_SHARED_LIBS=OFF",
                        "-DWHISPER_BUILD_TESTS=OFF", "-DWHISPER_BUILD_EXAMPLES=ON", "-DWHISPER_CURL=OFF"],
                       check=True)
        subprocess.run(["cmake", "--build", build, "--config", "Release", "--parallel", "4", "--target",
                        "whisper-cli"], check=True)
        name = "whisper-cli.exe" if sys.platform == "win32" else "whisper-cli"
        executable = next(build.rglob(name))
        stage = work / "voice"
        stage.mkdir(mode=0o700)
        shutil.copyfile(executable, stage / name)
        (stage / name).chmod(0o700)
        shutil.copyfile(src / "LICENSE", stage / "WHISPER-LICENSE")
        fetch(MODEL, stage / "model.bin", model)
        (stage / "model.bin").chmod(0o600)
        if dest.exists() or dest.is_symlink():
            raise SystemExit("Another voice installation appeared during setup.")
        stage.rename(dest)
        print(f"Installed whisper.cpp {VERSION} and the multilingual turbo model in {dest}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, help="Local copy of the exact source archive instead of downloading")
    parser.add_argument("--model", type=Path, help="Local copy of the pinned GGML file instead of downloading")
    args = parser.parse_args()
    install(root(), args.source, args.model)
