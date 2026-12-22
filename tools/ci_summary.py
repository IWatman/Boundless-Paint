"""Print aggregate build results for GITHUB_STEP_SUMMARY using only the standard library.

Run with `python3 tools/ci_summary.py >> "$GITHUB_STEP_SUMMARY"` in an always() step.
Only counts and fixed module names are printed, never test names, XML payloads or exceptions.
This informational report leaves the original build step responsible for its exit status.
"""

from pathlib import Path
import xml.etree.ElementTree as ET


def junit_counts(directory):
    """Return (status, counts), preserving missing/invalid reports as unavailable."""
    try:
        reports = sorted(directory.glob("*.xml"))
        if not reports:
            return "missing", None
        counts = [0, 0, 0, 0]  # tests, failures, errors, skipped
        for report in reports:
            root = ET.parse(report).getroot()
            if root.tag not in {"testsuite", "testsuites"}:
                return "invalid", None
            # Leaf suites prevent counting aggregate suite wrappers twice.
            suites = [suite for suite in root.iter("testsuite") if not suite.findall("testsuite")]
            if not suites:
                return "invalid", None
            for suite in suites:
                values = [int(suite.attrib[key]) for key in ("tests", "failures", "errors")]
                values.append(int(suite.get("skipped", "0")))
                if any(value < 0 for value in values) or sum(values[1:]) > values[0]:
                    return "invalid", None
                for index, value in enumerate(values):
                    counts[index] += value
    except (OSError, ET.ParseError, KeyError, ValueError, OverflowError):
        return "invalid", None
    tests, failures, errors, skipped = counts
    status = "failed" if failures or errors else "passed"
    if tests == 0:
        status = "empty"
    elif skipped == tests:
        status = "skipped"
    return status, counts


def lint_counts(report):
    try:
        if not report.is_file():
            return "missing", None
        root = ET.parse(report).getroot()
        if root.tag != "issues":
            return "invalid", None
        errors = warnings = informational = 0
        for issue in root.findall("issue"):
            severity = issue.get("severity", "").lower()
            if severity in {"fatal", "error"}:
                errors += 1
            elif severity == "warning":
                warnings += 1
            elif severity in {"information", "informational"}:
                informational += 1
            elif severity != "ignore":
                return "invalid", None
        status = "failed" if errors else "warnings" if warnings else "clean"
        return status, (errors, warnings, informational)
    except (OSError, ET.ParseError):
        return "invalid", None


def main():
    root = Path(__file__).resolve().parent.parent
    modules = [
        ("graphics", "graphics/build/test-results/test"),
        ("adjustments", "adjustments/build/test-results/test"),
        ("core", "core/build/test-results/test"),
        ("app", "app/build/test-results/testDebugUnitTest"),
    ]
    print("## Unit tests\n")
    print("| Module | Report | Tests | Passed | Failures | Errors | Skipped |")
    print("| --- | --- | ---: | ---: | ---: | ---: | ---: |")
    incomplete = False
    for module, directory in modules:
        status, counts = junit_counts(root / directory)
        if counts is None:
            incomplete = True
            print(f"| {module} | **{status}** | — | — | — | — | — |")
        else:
            tests, failures, errors, skipped = counts
            passed = tests - failures - errors - skipped
            print(f"| {module} | {status} | {tests} | {passed} | {failures} | {errors} | {skipped} |")
    print("\n## Android Lint\n")
    print("| Report | Errors | Warnings | Informational |")
    print("| --- | ---: | ---: | ---: |")
    status, counts = lint_counts(root / "app/build/reports/lint-results-debug.xml")
    if counts is None:
        incomplete = True
        print(f"| **{status}** | — | — | — |")
    else:
        errors, warnings, informational = counts
        print(f"| {status} | {errors} | {warnings} | {informational} |")
    if incomplete:
        print("\nSome reports are unavailable. This summary does not establish a successful build.")


if __name__ == "__main__":
    main()
