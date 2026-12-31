"""Verify a signed, single APK on an empty disposable Android emulator."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.roadpulse.app"
SIGNER = "da0ad61eda62d5044d2233b4c5f1437ac40aa7a9613129b715a1fbde23865b72"


def run(*args, timeout=90):
    result = subprocess.run(args, capture_output=True, text=True, encoding="utf-8",
                            errors="replace", timeout=timeout)
    if result.returncode:
        raise RuntimeError(result.stdout + result.stderr)
    return result.stdout.strip()


def check(args):
    tools = args.sdk / "build-tools" / "36.1.0"
    apk = args.apk.resolve()
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    if args.sha256 and args.sha256.lower() != digest:
        raise ValueError("APK checksum mismatch")
    cert = run(args.java, "-jar", tools / "lib/apksigner.jar", "verify", "--print-certs", apk)
    if re.findall(r"Signer #\d+ certificate SHA-256 digest: (\w+)", cert) != [SIGNER]:
        raise ValueError("Unexpected signing identity")
    run(tools / "zipalign.exe", "-c", "-P", "16", "4", apk)
    metadata = run(tools / "aapt.exe", "dump", "badging", apk)
    expected = f"name='{PACKAGE}' versionCode='{args.code}' versionName='{args.version}'"
    if expected not in metadata.splitlines()[0] or "split='" in metadata.splitlines()[0] or "application-debuggable" in metadata:
        raise ValueError("Expected the complete release build: " + expected)
    print("Signed and aligned:", expected, digest, flush=True)

    def adb(*cmd):
        return run(args.sdk / "platform-tools/adb.exe", "-s", args.serial, *cmd, timeout=240 if cmd[0]=="install" else 90)

    if not args.serial.startswith("emulator-") or adb("emu", "avd", "name").splitlines()[0] != args.avd:
        raise ValueError("Use the named disposable emulator")
    if adb("shell", "getprop", "sys.boot_completed") != "1":
        raise RuntimeError("Android is still booting")
    if adb("shell", "pm", "list", "packages", "-u", PACKAGE):
        raise RuntimeError("Use a fresh emulator with no RoadPulse installation or stored package data")
    adb("shell", "input", "keyevent", "82")
    print("No previous installation. Installing this APK alone.", flush=True)
    if "Success" not in adb("install", "--no-streaming", str(apk)):
        raise RuntimeError("Installation failed")
    try:
        paths = adb("shell", "pm", "path", PACKAGE).splitlines()
        if len(paths) != 1 or not paths[0].endswith("/base.apk"):
            raise RuntimeError("Expected one installed base APK")
        launch = adb("shell", "am", "start", "-W", "-n", PACKAGE + "/.MainActivity")
        print(launch, flush=True)
        if "Status: ok" not in launch:
            raise RuntimeError("Activity did not start")
        for _ in range(14):
            time.sleep(3)
            try:
                adb("shell","uiautomator","dump","/sdcard/rp-check.xml")
                ui=ET.fromstring(adb("shell","cat","/sdcard/rp-check.xml"))
            except (RuntimeError,ET.ParseError):
                continue
            labels = {n.get("text") for n in ui.iter() if n.get("package") == PACKAGE}
            if {"Username", "Password", "v" + args.version} <= labels and any("sign in" in s.lower() for s in labels if s):
                break
        else:
            raise RuntimeError("The expected sign-in or registration page did not appear")
        if not adb("shell", "pidof", PACKAGE):
            raise RuntimeError("App stopped during startup")
        print("Clean launch passed on API", adb("shell", "getprop", "ro.build.version.sdk"),
              "with visible account fields and version", args.version, flush=True)
    finally:
        if adb("emu", "avd", "name").splitlines()[0] == args.avd:
            adb("uninstall", PACKAGE)
    if args.output:
        args.output.mkdir(parents=True, exist_ok=True)
        target = args.output / f"RoadPulse_v{args.version}_release.apk"
        if target.exists() and hashlib.sha256(target.read_bytes()).hexdigest() != digest:
            raise FileExistsError("A different APK is already staged at " + str(target))
        if not target.exists():
            shutil.copyfile(apk, target)
        if hashlib.sha256(target.read_bytes()).hexdigest() != digest:
            raise RuntimeError("Staged file changed")
        target.with_suffix(".apk.sha256").write_text(f"{digest}  {target.name}\n", encoding="ascii")
        print("Staged", target)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--version", required=True)
    parser.add_argument("--code", required=True, type=int)
    parser.add_argument("--sha256")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--avd", required=True)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--sdk", type=Path, default=os.environ.get("ANDROID_HOME", str(Path.home() / "AppData/Local/Android/Sdk")))
    parser.add_argument("--java", default="java")
    check(parser.parse_args())
