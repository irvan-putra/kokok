#!/usr/bin/env python3
"""What the instrumented run measured, printed on its own.

This is not the gate. The gate is tools/coverage-ratchet.py, it runs on the JVM report, and it is
exactly as strict as it was before this file existed. This prints the coverage a device run produced
so a file that only a device can execute is measured rather than asserted: a passing test is evidence
that the code ran, not a count of what it covered.

Usage:
    python3 tools/device-coverage.py [--report PATH]
"""

import argparse
import os
import sys
import xml.etree.ElementTree as ET

DEFAULT_REPORT = "app/build/reports/jacoco/deviceCoverage/deviceCoverage.xml"
SOURCE_ROOTS = ("app/src/main/java",)
MEASURES = (
    ("INSTRUCTION", "instructions"),
    ("BRANCH", "branches"),
    ("METHOD", "functions"),
    ("LINE", "lines"),
)


def own_source(pkg_name, file_name):
    return any(os.path.exists(os.path.join(root, pkg_name, file_name)) for root in SOURCE_ROOTS)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--report", default=DEFAULT_REPORT)
    args = ap.parse_args()
    if not os.path.exists(args.report):
        print(f"no device coverage report at {args.report}: the instrumented run produced nothing")
        return 1
    root = ET.parse(args.report).getroot()
    rows = []
    totals = {label: [0, 0] for _, label in MEASURES}
    for pkg in root.iter("package"):
        pkg_name = pkg.get("name", "")
        for sf in pkg.iter("sourcefile"):
            if not own_source(pkg_name, sf.get("name", "")):
                continue
            counts = {}
            for c in sf:
                if c.get("type") in dict(MEASURES):
                    counts[c.get("type")] = (int(c.get("missed") or 0), int(c.get("covered") or 0))
            # counts hold (missed, covered): read them in that order, not the other way round.
            missed, covered = counts.get("INSTRUCTION", (0, 0))
            if covered + missed == 0:
                continue
            rows.append((covered, covered + missed, pkg_name + "/" + sf.get("name")))
            for kind, label in MEASURES:
                if kind in counts:
                    totals[label][0] += counts[kind][0]
                    totals[label][1] += counts[kind][1]
    rows.sort(reverse=True)
    print("measured by the instrumented run on a device (not the gate):")
    for covered, total, name in rows:
        print(f"  {covered:>5}/{total:<5} instructions  {name}")
    print(
        "  "
        + ", ".join(
            f"{totals[label][1] - totals[label][0]}/{totals[label][1]} {label}"
            for _, label in MEASURES
        )
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
