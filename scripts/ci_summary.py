"""Summarize the local reports or write the same results to GitHub's job summary."""
import os
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

BUILD = Path(__file__).resolve().parents[1] / "app/build"
REPORTS = BUILD / "reports"


def tests(files):
    cases = [case for path in files for case in ET.parse(path).iter("testcase")]
    if not cases:
        raise ValueError("没有找到测试结果")
    failed = sum(any(child.tag in ("failure", "error") for child in case) for case in cases)
    skipped = sum(case.find("skipped") is not None for case in cases)
    return f"共 {len(cases)} 项，失败 {failed}，跳过 {skipped}", failed == skipped == 0


def lint():
    issues = list(ET.parse(REPORTS / "lint-results-release.xml").iter("issue"))
    errors = sum(i.get("severity") in ("Error", "Fatal") for i in issues)
    warnings = sum(i.get("severity") == "Warning" for i in issues)
    return f"错误 {errors}，警告 {warnings}", errors == 0


def coverage():
    root = ET.parse(REPORTS / "jacoco/debugCoverage/debugCoverage.xml").getroot()
    metrics = []
    for kind, name in (("LINE", "行"), ("BRANCH", "分支")):
        counter = root.find(f"counter[@type='{kind}']")
        if counter is None or int(counter.attrib["covered"]) == 0:
            raise ValueError(f"{name}覆盖率数据为空，请检查 JaCoCo 配置")
        covered = int(counter.attrib["covered"])
        total = covered + int(counter.attrib["missed"])
        metrics.append(f"{name} {covered / total:.2%} ({covered}/{total})")
    return "，".join(metrics), True


def main():
    checks = {
        "JVM": lambda: tests((BUILD / "test-results/testDebugUnitTest").glob("TEST-*.xml")),
        "JavaScript": lambda: tests([REPORTS / "web/junit.xml"]),
        "Android Lint": lint,
        "JaCoCo (Java)": coverage,
    }
    lines = ["## PaperFerry CI", "", "| 检查 | 结果 |", "| --- | --- |"]
    success = True
    for name, check in checks.items():
        try:
            text, ok = check()
        except (OSError, ET.ParseError, KeyError, ValueError) as exc:
            print(f"{name} — {exc}", file=sys.stderr)
            text, ok = "缺少有效报告，请检查对应步骤日志", False
        success &= ok
        lines.append(f"| {name} | {'✅' if ok else '❌'} {text} |")
    markdown = "\n".join(lines) + "\n"
    print(markdown)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as output:
            output.write(markdown)
    return 0 if success else 1


if __name__ == "__main__":
    sys.exit(main())
