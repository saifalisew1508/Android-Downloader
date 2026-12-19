"""Never publish a standalone APK for the wrong CPU."""
import os
import shutil
import zipfile
from pathlib import Path

expected = {"arm64-v8a", "armeabi-v7a", "x86", "x86_64"}
for apk in Path("app/build/outputs/apk/debug").glob("*.apk"):
    with zipfile.ZipFile(apk) as package:
        engines = [n for n in package.namelist() if n.endswith("/libxul.so")]
        if len(engines) != 1:
            raise ValueError(f"{apk}: expected one Gecko engine, got {engines}")
        abi = engines[0].split("/")[1]
        expected.remove(abi)
        destination = Path("devices", abi)
        destination.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(apk, destination / "app-debug.apk")
        print(f"{abi} debug APK: {apk.stat().st_size / 2**20:.1f} MiB", flush=True)
if expected:
    raise ValueError(f"Missing APKs: {expected}")
