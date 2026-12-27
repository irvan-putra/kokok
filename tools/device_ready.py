#!/usr/bin/env python3
"""Refuse to run the device tests unless the emulator is up and this app comes up on it.

The instrumented run is the only place the phone-only code is measured, so a device job that
"passes" without a booted emulator or without the app launching would report coverage for code
that never ran. This checks the three things that make the run real, and names the one that failed:

  1. the emulator reports sys.boot_completed=1
  2. the app package is installed
  3. MainActivity reaches the resumed state when started with am start -W

Exit 0 only when all three hold. --adb exists so the self-test can point it at a stub that reports
nothing, which proves the check can fail instead of trusting that it would.
"""
import argparse
import subprocess
import sys
import time


def run(adb, *args, timeout=90):
    return subprocess.run([adb] + list(args), capture_output=True, text=True, timeout=timeout)


def fail(message):
    print("device_ready: " + message, file=sys.stderr)
    return 1


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--adb", default="adb")
    ap.add_argument("--package", required=True)
    ap.add_argument("--activity", required=True, help="activity name relative to the package, e.g. .MainActivity")
    ap.add_argument("--timeout", type=int, default=180)
    args = ap.parse_args()

    deadline = time.time() + args.timeout
    booted = False
    while time.time() < deadline:
        try:
            p = run(args.adb, "shell", "getprop", "sys.boot_completed")
        except (OSError, subprocess.TimeoutExpired) as exc:
            return fail(f"could not ask the emulator whether it booted: {exc}")
        if p.returncode == 0 and p.stdout.strip() == "1":
            booted = True
            break
        time.sleep(3)
    if not booted:
        return fail("the emulator never reported sys.boot_completed=1")
    print("device_ready: the emulator reports a completed boot")

    p = run(args.adb, "shell", "pm", "path", args.package)
    if p.returncode != 0 or "package:" not in p.stdout:
        return fail(f"{args.package} is not installed on the emulator")
    print(f"device_ready: {args.package} is installed")

    p = run(args.adb, "shell", "am", "start", "-W", "-n", f"{args.package}/{args.activity}")
    output = (p.stdout or "") + (p.stderr or "")
    if p.returncode != 0 or "Status: ok" not in output or "Error:" in output:
        return fail(f"{args.package}/{args.activity} did not come up: " + " ".join(output.split())[:400])
    print(f"device_ready: {args.package}/{args.activity} came up")
    return 0


if __name__ == "__main__":
    sys.exit(main())
