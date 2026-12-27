#!/usr/bin/env python3
"""Prove tools/coverage-gate.py fails on a line nothing ran, and passes only when nothing is missed.

The gate is the only thing standing between "the device tests ran" and "the figure is honest", so
the gate itself is checked the way any other mechanism is: with a report it must reject and one it
must accept. A gate that printed 100 for anything would pass this repository's red runs too.

The fixture names a real file this repository writes (Sync.kt), because the gate counts only files
that exist on disk; a made-up name would be skipped as a library body and the test would prove
nothing.
"""
import os
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
GATE = os.path.join(HERE, "coverage-gate.py")

TEMPLATE = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<report name="fixture">
  <package name="com/vanipy/kokok">
    <sourcefile name="{name}">
{lines}
      <counter type="INSTRUCTION" missed="{mi}" covered="{ci}"/>
      <counter type="BRANCH" missed="0" covered="0"/>
      <counter type="LINE" missed="{mi}" covered="{ci}"/>
      <counter type="METHOD" missed="0" covered="1"/>
    </sourcefile>
  </package>
</report>
"""


def report(directory, name, lines, missed, covered):
    body = "\n".join(
        f'      <line nr="{nr}" mi="{mi}" ci="{ci}"/>' for nr, mi, ci in lines
    )
    path = os.path.join(directory, "report.xml")
    with open(path, "w") as handle:
        handle.write(TEMPLATE.format(name=name, lines=body, mi=missed, ci=covered))
    return path


class CoverageGateTest(unittest.TestCase):
    def gate(self, path):
        return subprocess.run(
            [sys.executable, GATE, "--report", path], capture_output=True, text=True, cwd=REPO
        )

    def test_a_line_no_test_reached_fails_the_gate_and_is_named(self):
        with tempfile.TemporaryDirectory() as directory:
            path = report(directory, "Sync.kt", [(1, 0, 4), (2, 6, 0)], 1, 1)
            p = self.gate(path)
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("coverage gate FAILED", p.stdout)
        self.assertIn("Sync.kt", p.stdout)
        self.assertIn("2", p.stdout)

    def test_everything_covered_passes(self):
        with tempfile.TemporaryDirectory() as directory:
            path = report(directory, "Sync.kt", [(1, 0, 4), (2, 0, 6)], 0, 2)
            p = self.gate(path)
        self.assertEqual(p.returncode, 0, p.stdout + p.stderr)
        self.assertIn("coverage gate ok", p.stdout)

    def test_a_file_this_repository_does_not_write_is_not_counted(self):
        with tempfile.TemporaryDirectory() as directory:
            path = report(directory, "LazyDsl.kt", [(1, 9, 0)], 1, 0)
            p = self.gate(path)
        self.assertEqual(p.returncode, 0, p.stdout + p.stderr)
        self.assertIn("not this repository's code", p.stdout)


if __name__ == "__main__":
    unittest.main()
