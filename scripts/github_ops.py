"""PaperFerry repository setup. Only --apply with the explicit repository name writes."""
import argparse
import json
import os
import re
import subprocess
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urlencode

OWNER = "loumengxinshang"
REPO = OWNER + "/PaperFerry"
TITLE = "纸渡 PaperFerry"
STATUS = ["待评估", "待开发", "开发中", "待测试", "待审查", "已完成"]
MODULES = ["导入与书库", "漫画与 PDF", "小说", "热点与连接", "手柄与触控", "同步与备份", "构建与文档"]
LABELS = {
    "bug": ("d73a4a", "功能异常或设备兼容性问题"),
    "enhancement": ("a2eeef", "新增能力或体验改进"),
    "documentation": ("0075ca", "文档、示例或使用指南"),
    "performance": ("d4c5f9", "卡顿、耗电、内存和传输效率"),
    "security": ("b60205", "可公开的安全维护任务，漏洞细节走私密渠道"),
    "refactor": ("5319e7", "不改变对外行为的内部调整"),
    "P0": ("b60205", "阻断发布，数据丢失或严重安全风险"),
    "P1": ("d93f0b", "核心功能不可用，优先处理"),
    "P2": ("fbca04", "有替代办法，按版本安排"),
    "P3": ("c2e0c6", "低影响改进，可延期"),
    "duplicate": ("cfd3d7", "重复反馈，指向原任务"),
    "needs-information": ("fef2c0", "等待脱敏复现条件或补充信息"),
    "good first issue": ("7057ff", "范围清楚且适合首次参与"),
}


def gh(*args, data=None):
    raw = subprocess.check_output(["gh", *args], encoding="utf-8",
                                  input=None if data is None else json.dumps(data))
    return json.loads(raw) if raw.strip() else None


def rows(endpoint):
    pages = gh("api", "--hostname", "github.com", "--paginate", "--slurp",
               f"repos/{REPO}/{endpoint}")
    return [row for page in pages for row in page]


def create(endpoint, **data):
    return gh("api", "--hostname", "github.com", "--method", "POST", f"repos/{REPO}/{endpoint}",
              "--input", "-", data=data)


def components():
    path = Path("build/reports/gradle-manifests.json")
    if not path.is_file():
        raise SystemExit("先运行 ./gradlew -I scripts/dependencies.init.gradle paperferryDependencies")
    manifests = json.loads(path.read_text(encoding="utf-8"))
    if set(manifests) != {"build.gradle", "app/build.gradle"}:
        raise SystemExit("Gradle 清单与本项目不匹配")
    packages = sorted({key for item in manifests.values() for key in item["resolved"]})
    if not packages or any(not re.fullmatch(r"pkg:maven/[\w.-]+/[\w.-]+@[\w.+-]+", p) for p in packages):
        raise SystemExit("发现未知坐标，请检查清单")
    return manifests, packages


def audit():
    # Public coordinates only. Do not run against a build with private dependencies.
    _, packages = components()
    coordinates = [p.removeprefix("pkg:maven/").replace("/", ":") for p in packages]
    found = {}
    for start in range(0, len(coordinates), 20):
        query = urlencode(dict(ecosystem="maven", affects=",".join(coordinates[start:start + 20]), per_page=100))
        for page in gh("api", "--hostname", "github.com", "--paginate", "--slurp", "advisories?" + query):
            for item in page:
                if not item.get("withdrawn_at"):
                    found[item["ghsa_id"]] = item
    summary = f"查询 {len(packages)} 个 Maven 坐标，需核对 {len(found)} 条公告。"
    report = ["# Gradle 依赖公告初筛", "", datetime.now(timezone.utc).date().isoformat(), "", summary,
              "仅列与本地同名的组件。逐条核对版本范围、依赖路径和实际用途，不能直接推断 APK 受影响。",
              "", "| 严重性 | 相关 Maven 包 | GitHub 公告 |", "| --- | --- | --- |"]
    for level in ("critical", "high", "medium", "low", "unknown"):
        group = [v for v in found.values() if v["severity"] == level]
        print(level, len(group))
        for item in group:
            names = {v["package"]["name"] for v in item["vulnerabilities"]}
            matches = sorted(p for p in coordinates if p.partition("@")[0] in names)
            report.append(f'| {level} | {", ".join(matches)} | [{item["ghsa_id"]}]({item["html_url"]}) |')
    path = Path("build/reports/github-advisories.md")
    path.write_text("\n".join(report) + "\n", encoding="utf-8")
    print(summary, path)


def submit_snapshot():
    sha = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    remote = gh("api", "--hostname", "github.com", f"repos/{REPO}/commits/main")
    if sha != remote["sha"] or subprocess.check_output(["git", "status", "--porcelain"]):
        raise SystemExit("仅允许从与远端 main 完全一致的干净工作区提交")
    wrapper = str(Path("gradlew.bat").absolute()) if os.name == "nt" else "./gradlew"
    subprocess.run([wrapper, "-I", "scripts/dependencies.init.gradle", "paperferryDependencies"], check=True)
    manifests, _ = components()
    result = create("dependency-graph/snapshots", version=0, ref="refs/heads/main", sha=sha,
                    scanned=datetime.now(timezone.utc).isoformat(), manifests=manifests,
                    detector=dict(name="PaperFerry Gradle", version="1", url=f"https://github.com/{REPO}"),
                    job=dict(id=sha, correlator="paperferry-gradle-main"))
    print(result["result"])


def print_downloads(releases):
    print("标签\t当前文件名的 APK\t历史归档 APK\t类型")
    total = 0
    for release in releases:
        if release["draft"]:
            continue
        tag = release["tag_name"]
        current = archived = 0
        for asset in release["assets"]:
            if asset["name"] == f"PaperFerry-{tag}.apk":
                current += asset["download_count"]
            elif asset["name"].lower().endswith(".apk"):
                archived += asset["download_count"]
        total += current + archived
        print(tag, current, archived, "预发布" if release["prerelease"] else "正式", sep="\t")
    print(f"APK 下载合计（含归档） {total}")


def create_project():
    # Never rewrite a live board's options. Preserve the IDs referenced by built-in workflows.
    listing = gh("project", "list", "--owner", OWNER, "--closed", "--limit", "100", "--format", "json")
    if listing["totalCount"] > len(listing["projects"]) or any(
            p["title"] == TITLE for p in listing["projects"]):
        raise SystemExit("请先核对已有看板，停止自动创建或重配。")
    project = gh("project", "create", "--owner", OWNER, "--title", TITLE, "--format", "json")
    number = str(project["number"])
    print("新看板编号", number)
    args = [number, "--owner", OWNER]
    fields = gh("project", "field-list", *args, "--format", "json")["fields"]
    status = next(f for f in fields if f["name"] == "Status")
    old = status["options"]
    if [option["name"].casefold() for option in old] != ["todo", "in progress", "done"]:
        raise SystemExit("新看板默认状态不同，请在网页核对，勿重复创建。")
    options = [dict(name=name, color=color, description=name)
               for name, color in zip(STATUS, ["GRAY", "BLUE", "YELLOW", "PURPLE", "ORANGE", "GREEN"])]
    for option, target in zip(old, [1, 2, 5]):
        options[target]["id"] = option["id"]
    query = """mutation($input:UpdateProjectV2FieldInput!) {
      updateProjectV2Field(input:$input) { projectV2Field { ... on ProjectV2SingleSelectField { id } } }
    }"""
    gh("api", "graphql", "--hostname", "github.com", "--input", "-",
       data={"query": query, "variables": {"input": {"fieldId": status["id"], "singleSelectOptions": options}}})
    gh("project", "field-create", *args, "--name", "模块", "--data-type", "SINGLE_SELECT",
       "--single-select-options", ",".join(MODULES), "--format", "json")
    subprocess.run(["gh", "project", "link", *args, "--repo", REPO], check=True)
    print("请在网页检查六列顺序，设置 Board 视图和内置自动化。")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("operation", choices=["downloads", "labels", "milestone", "project", "audit", "snapshot"])
    parser.add_argument("--version", help="已确认的里程碑，例如 vX.Y.Z")
    parser.add_argument("--apply", metavar="OWNER/REPO", help="明确授权后才传入目标仓库")
    args = parser.parse_args()
    if args.operation in ("downloads", "audit"):
        if args.apply is not None:
            parser.error("只读查询不接受 --apply")
        if args.operation == "audit":
            audit()
            return
        print_downloads(rows("releases?per_page=100"))
        return
    if args.operation == "milestone" and not re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", args.version or ""):
        parser.error("请提供已确认的 --version vX.Y.Z")
    if args.apply is None:
        print("本地预览。不会修改远程仓库。")
        if args.operation == "labels":
            for label, (_, description) in LABELS.items():
                print(label, description)
        elif args.operation == "snapshot":
            print(f"Gradle 依赖图包含 {len(components()[1])} 个 Maven 坐标")
        elif args.operation == "project":
            print(TITLE, " → ".join(STATUS), " / ".join(MODULES), sep="\n")
        else:
            print(args.version)
        return
    if args.apply != REPO or os.getenv("GH_HOST", "github.com") != "github.com":
        parser.error("目标仓库不匹配")
    origin = subprocess.check_output(["git", "remote", "get-url", "origin"], encoding="utf-8").strip()
    if origin not in (f"https://github.com/{REPO}.git", f"git@github.com:{REPO}.git"):
        parser.error("origin 不匹配")
    repo = gh("api", "--hostname", "github.com", f"repos/{REPO}")
    if repo["full_name"] != REPO or not repo["permissions"]["admin"]:
        parser.error("需要仓库管理权限")
    if args.operation == "snapshot":
        submit_snapshot()
    elif args.operation == "labels":
        existing = {row["name"].casefold() for row in rows("labels?per_page=100")}
        for name, (color, description) in LABELS.items():
            if name.casefold() not in existing:
                create("labels", name=name, color=color, description=description)
                print("已新增", name)
    elif args.operation == "milestone":
        if not any(m["title"].lstrip("v") == args.version[1:] for m in rows("milestones?state=all&per_page=100")):
            print(create("milestones", title=args.version)["html_url"])
    elif args.operation == "project":
        if not repo["has_projects"]:
            parser.error("请先在仓库设置中启用 Projects 入口")
        create_project()


if __name__ == "__main__":
    main()
