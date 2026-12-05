#!/usr/bin/env python3
"""Check APK ZIP, ELF LOAD, and RELRO alignment for 16 KiB page sizes."""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
from zipfile import ZipFile

PAGE_SIZE = 16 * 1024


def check_elf(library):
    headers = subprocess.check_output(["readelf", "-lW", library], text=True)
    loads = []
    relro = []
    for line in headers.splitlines():
        fields = line.split()
        if not fields or fields[0] not in ("LOAD", "GNU_RELRO"):
            continue
        address = int(fields[2], 16)
        size = int(fields[5], 16)
        if fields[0] == "GNU_RELRO":
            relro.append(address + size)
        else:
            loads.append((address, address + size, "W" in "".join(fields[6:-1]), int(fields[-1], 16)))

    if not loads:
        return "missing ELF LOAD segments"
    if any(alignment < PAGE_SIZE for _, _, _, alignment in loads):
        return "ELF LOAD alignment is smaller than 16 KiB"

    for end in relro:
        next_page = (end + PAGE_SIZE - 1) // PAGE_SIZE * PAGE_SIZE
        # A RELRO segment can end mid-page when no writable data shares its trailing page.
        if end != next_page and any(
            writable and start < next_page and stop > max(start, end)
            for start, stop, writable, _ in loads
        ):
            return f"GNU_RELRO ends at {end:#x} and shares its trailing 16 KiB page with writable data"
    return None


def check_apk(apk, zipalign):
    print(f"Checking {apk}", flush=True)
    result = subprocess.run([zipalign, "-c", "-P", "16", "4", apk], check=False)
    valid = result.returncode == 0
    if not valid:
        print("  APK ZIP alignment check failed", flush=True)

    with ZipFile(apk) as archive, tempfile.TemporaryDirectory() as temp_dir:
        library = Path(temp_dir) / "library.so"
        for entry in archive.namelist():
            if entry.startswith("lib/") and entry.endswith(".so"):
                library.write_bytes(archive.read(entry))
                error = check_elf(library)
                if error:
                    valid = False
                print(f"  {entry}: {error or 'aligned'}", flush=True)
    return valid


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", nargs="+", type=Path)
    args = parser.parse_args()

    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    tools = sorted(Path(sdk).glob("build-tools/*/zipalign")) if sdk else []
    zipalign = tools[-1] if tools else shutil.which("zipalign")
    if not zipalign:
        parser.error("Android SDK Build-Tools with zipalign must be installed")

    results = [check_apk(apk, zipalign) for apk in args.apk]
    return 0 if all(results) else 1


if __name__ == "__main__":
    raise SystemExit(main())
