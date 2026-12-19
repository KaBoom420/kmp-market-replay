#!/usr/bin/env python3
"""Install the public, version-pinned Maven artifacts. Python 3.9+, no packages required."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import tempfile
import urllib.parse
import urllib.request
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
PINS = [
    ("binance-kmp-connector", "0.2.0", "24eadfd81e2fdd9eb022dba2f644cb8704dcaa3e9b838f56d1105e811631348a"),
    ("kmp-market-indicators", "0.1.0", "1db66ab63276ce3e0f8917f9e7e1ae6af7743287cb902db8d7715460555384ad"),
    ("compose-market-chart", "0.1.0", "9d9b18b67cb91256db288a1dad240ef7e3a8492ba8cb70bcbfa5a46d4359ce43"),
]


def sha(file):
    digest = hashlib.sha256()
    with file.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


class HttpsOnly(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if urllib.parse.urlparse(newurl).scheme != "https":
            raise ValueError("An HTTPS release download was redirected to a different protocol")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def fetch(url, target):
    opener = urllib.request.build_opener(HttpsOnly())
    with opener.open(url, timeout=90) as response, target.open("xb") as file:
        for chunk in iter(lambda: response.read(1024 * 1024), b""):
            if file.tell() + len(chunk) > 250 * 1024 * 1024:
                raise ValueError("Unexpectedly large starter")
            file.write(chunk)


def inventory(root):
    return {f.relative_to(root).as_posix(): sha(f) for f in sorted(root.rglob("*"))
            if f.is_file() and f != root / ".pin.json"}


def install(name, version, expected, local):
    title = f"{name}-{version}"
    folder = ROOT / ".market-deps"
    folder.mkdir(exist_ok=True)
    target = folder / name
    pin = target / ".pin.json"
    if target.exists():
        if pin.is_file() and not target.is_symlink():
            record = json.loads(pin.read_text(encoding="utf-8"))
            if (record.get("sha256") == expected and record.get("files") and
                    inventory(target) == record["files"]):
                print(f"Verified {title} in .market-deps")
                return
        raise SystemExit(f"Move {target} aside to replace an unverified or outdated installation.")
    filename = f"{title}-starter.zip"
    url = f"https://github.com/KaBoom420/{name}/releases/download/v{version}/{filename}"
    with tempfile.TemporaryDirectory(dir=folder) as temp:
        cache = Path(temp)
        archive = (local or cache) / filename
        if not local:
            print(f"Downloading {url}", flush=True)
            fetch(url, archive)
        if sha(archive) != expected:
            raise SystemExit(f"SHA-256 mismatch for {filename}. No files were installed.")
        dest = cache / "maven"
        prefix = f"{title}/build/staging/"
        with ZipFile(archive) as release:
            for entry in release.infolist():
                if not entry.filename.startswith(prefix) or entry.is_dir():
                    continue
                path = entry.filename[len(prefix):]
                if (not path.startswith(f"io/github/kaboom420/{name}") or
                        not re.fullmatch(r"[a-z0-9._/-]+", path) or
                        any(not p or p.startswith(".") for p in path.split("/"))):
                    raise ValueError(f"Unexpected Maven entry {path}")
                output = dest / path
                output.parent.mkdir(exist_ok=True, parents=True)
                with release.open(entry) as source, output.open("xb") as file:
                    shutil.copyfileobj(source, file)
        if not (dest / f"io/github/kaboom420/{name}/{version}/{title}.pom").is_file():
            raise SystemExit("Starter lacks the root POM")
        record = {"version": version, "sha256": expected, "files": inventory(dest)}
        (dest / ".pin.json").write_text(json.dumps(record, sort_keys=True), encoding="utf-8")
        dest.rename(target)
        print(f"Verified {title} · {len(record['files'])} files in .market-deps")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--archives", type=Path, help="Use manually downloaded starter ZIPs in this folder")
    args = parser.parse_args()
    for package in PINS:
        install(*package, args.archives)
