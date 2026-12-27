"""Preview notes locally, or verify an existing main CI run for a draft. No remote writes."""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

REPO = "loumengxinshang/PaperFerry"
APK = "app-release-unsigned.apk"
TAG = re.compile(r"v((?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*))(-rc\.[1-9]\d*)?", re.ASCII)


def run(*cmd):
    return subprocess.check_output(cmd, encoding="utf-8").strip()


def require(condition, message):
    if not condition:
        raise ValueError(message)


def notes_for(tag, gradle, changelog):
    match = TAG.fullmatch(tag)
    require(match, "只接受 vX.Y.Z 或 vX.Y.Z-rc.N")
    versions = re.findall(r"""(?m)^\s*versionName\s+['"]([^'"]+)['"]\s*$""", gradle)
    codes = re.findall(r"(?m)^\s*versionCode\s+([1-9][0-9]*)\s*$", gradle)
    declarations = re.findall(r"(?m)^[ \t]*version(?:Code|Name)\b", gradle)
    require(len(declarations) == 2 and versions == [match[1]] and len(codes) == 1,
            "标签与 Android 版本不一致或存在多个版本声明")
    sections = re.split(r"(?m)^## ", changelog)
    prefix = f"[{tag[1:]}](https://github.com/{REPO}/releases/tag/{tag})"
    entries = [s.partition("\n")[2].strip() for s in sections[1:] if s.startswith(prefix)]
    require(len(entries) == 1 and entries[0], "CHANGELOG 对应版本必须存在且仅有一段非空正文")
    return codes[0], bool(match[2]), entries[0]


def select_run(runs, sha):
    matching = [r for r in runs if r["head_sha"] == sha and r["head_branch"] == "main"
                and r["event"] in ("push", "workflow_dispatch") and r["head_repository"]
                and r["head_repository"]["full_name"] == REPO]
    require(matching, "缺少同提交的 main CI，请先在 main 运行 PaperFerry CI")
    latest = max(matching, key=lambda r: r["id"])
    require(latest["status"] == "completed" and latest["conclusion"] == "success",
            "最新的同提交 CI 尚未成功，拒绝回退到更早的结果")
    return latest["id"]


def verify_apk(apk, version, code):
    require(apk.is_file() and not apk.is_symlink() and apk.name == APK, "缺少预期的 CI APK")
    binary = "aapt.exe" if os.name == "nt" else "aapt"
    tools = sorted((Path(os.environ["ANDROID_HOME"]) / "build-tools").glob("*/" + binary))
    require(tools, "需要 Android Build Tools 的 aapt")
    manifest = subprocess.check_output([tools[-1], "dump", "badging", APK], cwd=apk.parent,
                                       encoding="utf-8", errors="replace")
    expected = f"package: name='lab.ns2.browser' versionCode='{code}' versionName='{version}'"
    require(manifest.startswith(expected) and "application-debuggable" not in manifest,
            "包名、版本、版本码或调试开关不符")
    return hashlib.sha256(apk.read_bytes()).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tag")
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--from-ci", action="store_true")
    group.add_argument("--apk", type=Path, help="可选，本地检查未签名 CI 产物的清单")
    args = parser.parse_args()
    tag = args.tag
    require(TAG.fullmatch(tag), "无效版本标签")
    ref = "refs/tags/" + tag
    require(run("git", "cat-file", "-t", ref) == "tag", "需要已存在的附注标签")
    oid = run("git", "rev-parse", ref)
    sha = run("git", "rev-parse", ref + "^{commit}")
    subprocess.run(["git", "merge-base", "--is-ancestor", sha, "refs/remotes/origin/main"], check=True)
    code, preview, body = notes_for(tag, run("git", "show", sha + ":app/build.gradle"),
                                    run("git", "show", sha + ":CHANGELOG.md"))
    version = TAG.fullmatch(tag)[1]
    if not args.from_ci:
        print(f"{tag} ({code}) · {sha}\n\n{body}")
        if args.apk:
            print("CI APK SHA-256", verify_apk(args.apk, version, code))
        return

    require(os.environ["GITHUB_REPOSITORY"] == REPO, "仓库不匹配")
    if os.environ["GITHUB_EVENT_NAME"] == "push":
        require(os.environ["GITHUB_REF"] == ref and os.environ["GITHUB_SHA"] == sha, "标签已变化")
    endpoint = f"repos/{REPO}/actions/workflows/ci.yml/runs?branch=main&head_sha={sha}&per_page=100"
    runs = json.loads(run("gh", "api", endpoint))["workflow_runs"]
    run_id = select_run(runs, sha)
    with tempfile.TemporaryDirectory() as folder:
        subprocess.run(["gh", "run", "download", str(run_id), "--repo", REPO, "--name",
                        "paperferry-unsigned-apk", "--dir", folder], check=True)
        digest = verify_apk(Path(folder) / APK, version, code)
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
        summary.write(f"## {tag} · versionCode {code}\n\n提交 \x60{sha}\x60\n\n"
                      f"[已验证的 CI 构建](https://github.com/{REPO}/actions/runs/{run_id})\n\n"
                      f"仅供测试，未签名 APK 的 SHA-256 为 \x60{digest}\x60。\n\n"
                      "发布前须单独核对原签名 APK 和 SHA256SUMS.txt 并取得负责人确认。\n")
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as out:
        print(f"tag={tag}\noid={oid}\npreview={str(preview).lower()}", file=out)
        print("notes=" + base64.b64encode(body.encode()).decode("ascii"), file=out)


if __name__ == "__main__":
    main()
