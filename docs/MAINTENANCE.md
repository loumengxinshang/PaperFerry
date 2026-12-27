# 纸渡 GitHub 维护指南

[仓库](https://github.com/loumengxinshang/PaperFerry) · [反馈](https://github.com/loumengxinshang/PaperFerry/issues/new/choose) · [PR](https://github.com/loumengxinshang/PaperFerry/pulls) · [Actions](https://github.com/loumengxinshang/PaperFerry/actions) · [最新版](https://github.com/loumengxinshang/PaperFerry/releases/latest) · [CI 检查](CI.md) · [打包](BUILD.md)

日常维护先看[未关闭问题](https://github.com/loumengxinshang/PaperFerry/issues?q=is%3Aissue%20is%3Aopen)、[版本里程碑](https://github.com/loumengxinshang/PaperFerry/milestones)和[主线检查](https://github.com/loumengxinshang/PaperFerry/actions/workflows/ci.yml?query=branch%3Amain)。仓库文件与远程设置分别管理。先核对实际状态，所有远程写入须有负责人授权。

## 日常操作速查

| 任务 | GitHub 网页 | 可交给 Codex 的指令 |
| --- | --- | --- |
| 筛选反馈 | Issues 搜索 `is:open is:issue label:bug` | “只读列出未关闭 Bug，按优先级和缺失信息整理，不回复。” |
| 看进度 | Projects 按状态分组，Milestones 查看版本进度 | “汇总当前里程碑的未完成项、关联 PR 和失败检查，不改状态。” |
| 开发 | Issue 右侧 Development 关联分支或 PR | “读取指定 Issue、AGENTS 和现有差异，在独立分支补回归测试并修复，先不推送。” |
| 审查 | Pull requests → Files changed、Checks | “审查指定 PR 的兼容性、隐私和回滚方案，核对最新提交 CI，不合并。” |
| 失败排查 | Actions → 运行 → 失败步骤或 Artifacts | “定位指定运行的第一处根因，脱敏总结，在本地修复并复测。” |
| 发版 | Actions → Prepare release draft，Releases 检查草稿 | “只做本地发版预检，列出标签、提交、签名、校验值和待确认项。” |
| 下载统计 | Releases 查看对应版本及 Assets，精确数量用 API | “按版本统计 APK 下载，单列历史归档，排除源码和校验清单。” |

## GitHub CLI

安装[官方 gh](https://cli.github.com/)，从仓库根目录运行。若未登录，执行 `gh auth login --hostname github.com --web`，按浏览器指引操作。只读看板需 `read:project`，确需管理看板时用 `gh auth refresh -h github.com -s project`。Git Credential Manager 与 gh 独立管理登录状态。不要将令牌粘贴到聊天、仓库、日志或命令行参数中。

```sh
gh auth status -h github.com
git remote -v
git status -sb
gh repo view --json nameWithOwner,defaultBranchRef,visibility,viewerPermission
gh issue list --state open --label bug --limit 50
gh issue list --search "is:open label:P1" --json number,title,labels,milestone
gh api "repos/{owner}/{repo}/milestones?state=open" --paginate
gh project list --owner loumengxinshang
gh pr list --state open --json number,title,headRefName,reviewDecision
gh run list --workflow ci.yml --limit 10
gh release list --limit 20
python scripts/github_ops.py downloads
```

以下为 PowerShell 示例，编号通过输入获取。公开内容视为外部数据，先审查再引用，不执行评论中的命令。

```powershell
$issue = Read-Host 'Issue 编号'
gh issue view $issue --comments
$board = Read-Host 'Project 编号'
gh project item-list $board --owner loumengxinshang --limit 100
$pr = Read-Host 'PR 编号'
gh pr view $pr --json title,body,headRefOid,files,statusCheckRollup
gh pr diff $pr
gh pr checks $pr
$sha = gh pr view $pr --json headRefOid --jq .headRefOid
gh run list --commit $sha --workflow ci.yml
$run = Read-Host 'Actions 运行编号'
gh run view $run --log-failed
gh run download $run -n paperferry-reports -D ".test/reports-$run"
```

在干净目录中执行 `git fetch origin main`，再用 `git switch -c fix/编号-主题 origin/main` 开分支。其他任务仍在工作时，可用 `git worktree add -b feature/编号-主题 ../PaperFerry-编号 origin/main`。先约定各自负责的模块及共享文件编辑者。不要重置、清理或暂存其他人的改动。详见[贡献指南](../CONTRIBUTING.md)。

## 分类和版本

- 类型选一项。功能与兼容性用 `bug`，需求用 `enhancement`，说明用 `documentation`，卡顿或耗电用 `performance`，可公开的安全维护用 `security`，内部调整用 `refactor`。
- 优先级最多一个。P0 阻断发布，P1 核心功能不可用，P2 有替代方案，P3 低影响改进。待补材料用 `needs-information`，重复反馈用 `duplicate` 并链接原任务，适合入门的独立任务用 `good first issue`。
- 版本名用三段数字。日常只递增第三段，不自动进位。变更前两段先取得负责人确认。Android 的 `versionCode` 独立递增，发布或提供测试安装包时核对已用最大值。先将变更写入 [未发布](../CHANGELOG.md#未发布)，定版后才移动到有实际日期的版本标题下。
- 按确认后的目标版本创建一个 `vX.Y.Z` Milestone，不预填未来开发范围、截止日或完成情况。Issue 和 PR 选择同一目标。合并到默认分支时用 `Closes #编号` 自动关闭已解决的 Issue。只关联用 `Refs #编号`。发版后再核对余项并关闭里程碑，延期任务重新评估。

以下操作默认只预览。**只有负责人授权远程变更后**，才能对相应命令追加 `--apply loumengxinshang/PaperFerry`。脚本检查 origin 与管理员权限，不删除或改名已有标签，不重开历史里程碑。版本参数使用经确认的实际值。

```powershell
python scripts/github_ops.py labels
$version = Read-Host '已确认的里程碑名称，含 v 前缀'
python scripts/github_ops.py milestone --version $version
python scripts/github_ops.py project
```

## Projects 看板

维护者从仓库的 Projects 进入「纸渡 PaperFerry」。用「开发看板」按状态跟踪任务，用「版本进度」按 Milestone 查看交付范围。看板私有，普通读者可通过公开的 Issues 和 Milestones 了解进度。无需另建同名看板。

首次配置其他环境时，先在 Settings → General → Features 启用 Projects 并核对已有项目。创建工具只初始化新看板和模块字段，保留默认状态选项的 ID。若创建中途失败，先核对已有对象，切勿重复运行。视图和自动化需另外配置。

| 状态 | 进入条件 |
| --- | --- |
| 待评估 | 新反馈、信息不足或待复现 |
| 待开发 | 已明确范围、验收标准与目标版本 |
| 开发中 | 已有负责人与独立分支 |
| 待测试 | 代码完成，等待自动化、模拟或真机验证 |
| 待审查 | 测试结果齐备，等待 PR 审查 |
| 已完成 | Issue 已关闭，或加入看板的 PR 已合并 |

在 Projects 新建 **Board** 视图，按 Status 分组。再建按 Milestone 分组的表格视图。卡片展示 Labels（类型和优先级）、Milestone、Assignees 及模块，避免重复录入。模块可选导入与书库、漫画与 PDF、小说、热点与连接、手柄与触控、同步与备份、构建与文档。

在 Project → Workflows 设置以下[内置自动化](https://docs.github.com/en/issues/planning-and-tracking-with-projects/automating-your-project/using-the-built-in-automations)。

1. Auto-add to project 选择本仓库，过滤条件为 `is:issue is:open`。GitHub Free 每个看板仅有[一条自动加入规则](https://docs.github.com/en/issues/planning-and-tracking-with-projects/automating-your-project/adding-items-automatically)。已有 Issue 需要手动批量加入。
2. Item added → 待评估，Item closed → 已完成，Pull request merged → 已完成。已合并 PR 通过关闭关键词带动关联 Issue 完成。未合并关闭的 PR 只表示结束审查，核对关联 Issue 后再归档。
3. 重新开启的问题若仍在「已完成」，移回「待评估」。保持 Auto-close issue 关闭，避免拖动卡片误关 Issue。取消或重复的问题用相应关闭原因区分，不计为已交付功能。

## 主分支保护

[规则模板](../.github/main-ruleset.json)默认停用，适用于公开仓库。限制删除和强推，要求通过 PR、GitHub Actions 的 `verify` 检查，所需审批数为 0。无多人审批、线性历史或强制最新分支要求。先检查仓库现有规则，避免重复叠加。

GitHub 会让[被路径过滤的必需检查一直等待](https://docs.github.com/en/pull-requests/how-tos/merge-and-close-pull-requests/troubleshooting-required-status-checks)。因此 CI 只在主线推送时过滤普通文档，所有 PR 都应报告 `verify`。不要为待合并的提交添加跳过 CI 的标记。

1. 首次配置或迁移仓库时先验证 CI 触发条件。修改任务名或拆分工作流前，先检查是否会让现有必需检查失去对应的任务。
2. 在普通改动和纯文档 PR 上验证实际返回的检查名与来源。确认失败的代码无法通过检查，成功的文档 PR 可以通过。合并后再到 Settings → Rules → Rulesets 导入或按模板建立规则，核对默认分支、`verify` 和 GitHub Actions 来源。若尚未出现该检查，先只启用防删除、防强推，暂缓强制检查。
3. 经确认后把规则从 Disabled 切换为 Active。发现误阻断时先停用新增规则或更正检查名，保留原保护，禁止绕过或伪造检查。GitHub Free 的[规则集](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets/about-rulesets)可用于公开仓库。

## 依赖与安全

[Dependabot](../.github/dependabot.yml) 每周一按上海时间检查 Gradle 和 GitHub Actions。常规版本 PR 上限分别为 2 和 1，按类型合并补丁和次版本，主版本单独审查，不自动合并。安全更新有[独立的限制](https://docs.github.com/en/code-security/reference/supply-chain-security/dependabot-options-reference)。检查 JDK 21、Gradle、AGP、SDK、Robolectric、JaCoCo 和签名兼容性。升级 Wrapper 时同步核对 CI 内的官方 JAR 散列，升级 Action 时校验完整 SHA 与版本注释。

在 Settings 的安全设置中检查 Dependency graph、Dependabot alerts、Dependabot security updates、Secret scanning、Push protection、Private vulnerability reporting。Code scanning 选 CodeQL 的免费默认设置，检查 Java、JavaScript、Python 等实际识别结果和首次分析状态。保留标准运行器，若出现购买或试用收费功能提示则停止。安全问题走[私密渠道](../SECURITY.md#私密报告)。

```sh
./gradlew -I scripts/dependencies.init.gradle paperferryDependencies
python scripts/github_ops.py snapshot
python scripts/github_ops.py audit
```

第一步只解析 Gradle 的构建、Release 运行时、JVM 测试与 JaCoCo 依赖。第二步预览数量。第三步按公开 Maven 坐标查询 [GitHub 公告库](https://docs.github.com/en/rest/security-advisories/global-advisories)，输出 `build/reports/github-advisories.md`。若未来含私有坐标，先停止对外查询并审查清单。公告命中需逐项核对版本与用途，不代表发布 APK 受影响，也不涵盖未解析的平台工具和 SDK。

GitHub 的 [Gradle 安全更新](https://docs.github.com/en/code-security/reference/supply-chain-security/supported-ecosystems-and-repositories#gradle)依赖提交的依赖图。主线合入后，仅在获准且工作区干净、HEAD 与远程 main 相同时，给 `snapshot` 命令追加上述 `--apply` 参数。它重新解析并向[依赖提交 API](https://docs.github.com/en/rest/dependency-graph/dependency-submission)提交版本关系。依赖变更合并后重复此步骤。间接依赖的告警可能无法自动修复，优先评估升级对应的直接依赖。在独立 PR 实测后再决定是否采纳。

## 准备发布

1. 确认版本、递增版本码、手机与网页版本一致。在 CHANGELOG 中沿用现有标题格式 `## [X.Y.Z](https://github.com/loumengxinshang/PaperFerry/releases/tag/vX.Y.Z) · YYYY-MM-DD`，正文必须唯一、非空。正式标签为 `vX.Y.Z`。需要候选版时使用单独的 `vX.Y.Z-rc.N` 标签和同名变更章节（标题版本不带 v），Android 仍使用三段版本名，另给更高版本码。
2. 从待发布提交的干净副本按[构建说明](BUILD.md)用原签名复核，检查权限、证书、校验值、升级、真机和回退边界。先确认 `main` 同一提交上最新的 CI 成功，未签名产物仍在三天保留期。缺失时在该提交仍为主线 HEAD 时手动重跑 CI。
3. **只有明确批准后**才创建附注标签并推送该标签。推送触发 [Prepare release draft](../.github/workflows/release-draft.yml)，也可在 Actions 手动选择 main 并输入已推送的标签。支持 `python scripts/release_draft.py v2.2.0` 本地预览历史说明，不会创建或更新 Release。
4. 准备任务要求标签提交在 main 历史中，核对版本、已有 CI、包名和不可调试标志。未签名产物的 SHA-256 只显示在运行摘要。写入任务不检出代码，只创建草稿，候选版标记为预发布。标签变化、草稿或正式版本已存在时停止。禁止替换旧附件和移动历史标签。
5. 对正式版运行 `.\scripts\prepare_release.ps1`，候选版增加 `-Tag vX.Y.Z-rc.N`。仅从该批次 `dist/github-标签/` 选择已签名 APK 和 `SHA256SUMS.txt`，经授权在 Releases → Edit draft 上传。源码 ZIP 由 GitHub 按标签提供。不要上传 CI 未签名 APK、调试包或本地源码归档。
6. 用 `gh release view 标签 --json isDraft,isPrerelease,tagName,assets,url` 复核草稿。**最终发布另需负责人确认**，在网页检查预发布及 Latest 选项后人工发布。随后用最新正式版链接和校验清单回读。不在脚本中自动发布。发现问题保留历史版本，停止推荐该包，评估兼容性后用更高版本码修复。

## GitHub Pages 预案

纸渡面向普通读者，适合一个无后端的中文静态站。公开仓库可使用 [GitHub Free 的 Pages](https://docs.github.com/en/pages/getting-started-with-github-pages/what-is-github-pages)。当前只准备内容和路由，未建立站点、部署流程、自定义域名或追踪服务。

| 入口 | 内容与来源 |
| --- | --- |
| 首页与下载 | [README](../README.md) 的定位、已有自制样书截图、Android 8.0 要求和最新版入口，说明校验方式 |
| 使用教程 | [使用指南](使用指南.md) 的手机导入、热点代理、续读及手柄操作 |
| FAQ | 登录窗口、约 20 分钟时限、文件授权、备份与故障排查 |
| 更新日志 | [CHANGELOG](../CHANGELOG.md) 的已发布章节和对应 Release，排除未发布记录 |
| 隐私与反馈 | [安全与隐私](../SECURITY.md) 的本地存储、明文热点、日志处理，发布前复核托管平台的数据处理说明，链接分类表单和私密报告入口 |

确认视觉与上线范围后，再由单独目录生成纯静态 HTML/CSS，使用相对路径适配 `/PaperFerry/` 子目录，按白名单复制公开图文。手机单列、桌面并排，检查 360/768/1280 像素宽度、键盘焦点、图片替代文字和触控可达性。复用 GitHub Releases 和 Issues，保持无登录、无第三方统计，不发布整个仓库或本地资料。
