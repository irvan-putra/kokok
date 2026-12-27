#!/usr/bin/env python3
"""Prove tools/device_ready.py can fail, not only pass.

A guard that cannot tell the difference between a booted emulator with the app up and an empty
answer would let the device job report coverage for code that never ran. Each case below runs the
real script against a stub adb that answers like the failure it stands for, and requires the
matching refusal.
"""
import os
import stat
import subprocess
import sys
import tempfile
import textwrap
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
SCRIPT = os.path.join(HERE, "device_ready.py")

STUB = """#!/usr/bin/env python3
import sys
args = sys.argv[1:]
{body}
"""

BODIES = {
    "silent": "print('')\n",
    "no_package": textwrap.dedent(
        """
        if args[:2] == ['shell', 'getprop']:
            print('1')
        elif args[:2] == ['shell', 'pm']:
            print('')
        else:
            print('Status: ok')
        """
    ),
    "activity_fails": textwrap.dedent(
        """
        if args[:2] == ['shell', 'getprop']:
            print('1')
        elif args[:2] == ['shell', 'pm']:
            print('package:/data/app/base.apk')
        else:
            print('Error: Activity class {com.vanipy.kokok/.MainActivity} does not exist.')
        """
    ),
    "all_good": textwrap.dedent(
        """
        if args[:2] == ['shell', 'getprop']:
            print('1')
        elif args[:2] == ['shell', 'pm']:
            print('package:/data/app/base.apk')
        else:
            print('Status: ok')
            print('Activity: com.vanipy.kokok/.MainActivity')
        """
    ),
}


class DeviceReadyTest(unittest.TestCase):
    def adb(self, body):
        directory = tempfile.mkdtemp()
        path = os.path.join(directory, "adb")
        with open(path, "w") as handle:
            handle.write(STUB.format(body=body))
        os.chmod(path, os.stat(path).st_mode | stat.S_IEXEC | stat.S_IXGRP | stat.S_IXOTH)
        return path

    def run_check(self, body, timeout="5"):
        return subprocess.run(
            [sys.executable, SCRIPT, "--adb", self.adb(body), "--package", "com.vanipy.kokok",
             "--activity", ".MainActivity", "--timeout", timeout],
            capture_output=True, text=True, cwd=REPO,
        )

    def test_a_silent_adb_is_a_failed_boot(self):
        p = self.run_check(BODIES["silent"])
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("sys.boot_completed", p.stderr)

    def test_a_missing_package_is_refused(self):
        p = self.run_check(BODIES["no_package"])
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("not installed", p.stderr)

    def test_an_activity_that_does_not_come_up_is_refused(self):
        p = self.run_check(BODIES["activity_fails"])
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("did not come up", p.stderr)

    def test_a_booted_emulator_with_the_app_up_passes(self):
        p = self.run_check(BODIES["all_good"])
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("came up", p.stdout)


if __name__ == "__main__":
    unittest.main()
