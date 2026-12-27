# 纸渡自动化测试与 GitHub Actions

[工作流](../.github/workflows/ci.yml) · [运行记录](https://github.com/loumengxinshang/PaperFerry/actions/workflows/ci.yml) · [构建环境](BUILD.md) · [开发规范](../AGENTS.md)

## 本地复现

在仓库根目录运行。需要 JDK 21、Android SDK Platform 35、Build Tools 34.0.0、Node.js 22 和 Python 3.10 以上。设置 `JAVA_HOME` 和 `ANDROID_HOME`，将 JDK 的 bin 放入 PATH。Gradle Wrapper 使用 8.9，Android Gradle Plugin 为 8.7.3。网页测试和报告汇总只用标准库，无需 npm 或 pip 安装。

### 常规检查

```sh
./gradlew --continue :app:assembleRelease :app:lintRelease :app:testDebugUnitTest
node scripts/check_web.cjs
python3 -B -m unittest discover -s scripts -p test_maintenance.py -v
python3 scripts/ci_summary.py
```

Windows PowerShell 用 `.\gradlew.bat` 和 `python -X utf8` 替换 `./gradlew` 和 `python3`。逐条检查退出状态。首次运行需下载 Gradle、Android 构建依赖、JaCoCo 和 Robolectric 的 API 34、35 运行库。提前备齐后可给 Gradle 加 `--offline`，Robolectric 自行解析的运行库也须在本机 Maven 缓存中。

### 完整检查与单项调试

```sh
./gradlew --continue -PfullTests=true :app:assembleRelease :app:lintRelease :app:testDebugUnitTest
node scripts/check_web.cjs
python3 -B -m unittest discover -s scripts -p test_maintenance.py -v
python3 scripts/ci_summary.py
```

两种模式都跑全部测试类。完整模式将双端并发写入从 4 轮提高到 300 轮，将固定种子的乱序计时样本从 150 个提高到 20,000 个。Gradle 把这个开关作为测试输入。要在输入不变时重复执行测试，可在 `:app:testDebugUnitTest` 后加 `--rerun`。

调试单个场景可以运行 `./gradlew :app:testDebugUnitTest --tests lab.ns2.ShelfHttpTest` 或 `node scripts/shelf_test.cjs`。筛选后 JVM 报告仅反映本次选择，提交前重新执行常规检查。汇总脚本读取已有文件，不会启动测试。

两种模式还会在独立步骤执行 `python3 -B -m unittest discover -s scripts -p test_maintenance.py -v`，离线验证看板、标签、分支规则和发布预检。测试结果显示在该步骤的日志中，失败会阻止合并。

Windows 如果在含中文的路径报 `GradleWorkerMain` 找不到，改用纯英文路径的工作目录及 `GRADLE_USER_HOME` 生成标准报告。也可执行 `.\gradlew.bat :app:smokeJvm`，它通过 JUnitCore 自动发现编译后的顶层 `*Test` 类，保留断言和失败退出码，只输出控制台结果。网页检查仍需单独运行。

## 覆盖范围

应用只有一个 Android 模块。Java 8 源码位于 `app/src/main/java/lab/ns2`，手机端通过 Android 文档提供器读取作品，书架和阅读记录由手机的本地文件保存。随 APK 提供的 HTML、CSS 和 JavaScript 位于 `app/src/main/assets`。测试不需要生产数据库、外部缓存服务、手机、主机或正式签名。

| 层次 | 测试入口 | 核心验证 |
| --- | --- | --- |
| 规则与边界 | `TransportRulesTest`、`ReadingRulesTest` | HTTP 字节区间、私网地址和端口、网卡变化、单双页组合、首末页、PDF 尺寸窗口、裁剪与像素预算、空值和越界设置、计时区间去重 |
| 手机原生阅读 | `NativeReaderTest` | 合成两张不同颜色的 PNG，通过模拟内容提供器和实际 Android 绘制路径核对像素、音量键翻页、落盘进度、前后台计时、两个旋转方向与边距 |
| 书库和备份 | `BackupRecoveryTest`、`ImportTest`、`FolderTest` | 导入、分类、授权、重扫、导出冲突、损坏文件保护、恢复预检、异常写入后重试，验证内存与磁盘一致 |
| 跨端与并发 | `ReaderConcurrencyTest`、`Reader151Test` | 真正并发竞争同一修订号、幂等回执、冲突提示、重启后进度、双端同步、临时缓存、日志脱敏、时长与书签 |
| 网络与服务 | `ShelfHttpTest`、`GuideTest`、`PublicReaderTest` | 本机回环 HTTP、随机端口、加入会话、预览不提交、显示后确认、离开后失效、错误请求、禁止缓存、连接向导与启动资源 |
| 小说和界面 | `NovelTest`、`AboutTest` | TXT 编码与章节、EPUB 顺序与无效引用、缓存索引、书签和进度、排版与设备隔离、关于页及分享 |
| 网页回归 | `scripts/*_test.cjs` | 在 Node 虚拟环境执行实际网页函数。覆盖连读、并发预读上限、内存压力、换向与松手、视口合并、书架 L/R 与选书记忆、多版本续读、关窗提示与迟到回执 |

Java 测试使用 JUnit 4.13.2 与 Robolectric 4.14.1。临时书库、合成内容、应用沙箱、虚拟时钟和回环套接字用于隔离文件、缓存、时间与网络。新增 JVM 用例放在 `app/src/test/java/lab/ns2/*Test.java`，网页脚本命名为 `scripts/*_test.cjs`。旧的三个独立网页脚本各按一项计入 Node 报告，每个脚本内部仍执行全部断言。

### 基于 v2.2.0 发现的回归

- 手机漫画已绘制，但计时没有启动。绘制回调记录了卷和页，遗漏计时器使用的书籍标识。现在从实际画出的页面计划记录书籍，测试检查获得焦点后开始计时，暂停后停止。不会为尚在预读的页面计时。
- 进度备份曾可接受小数总页数，也可在核验卷进度后被不同总页数的续读记录覆盖。原因是读取整数时会截断小数，且原位置比较没有核对总页数。现在先验证整数和两处总页数一致，再允许恢复。有效备份格式和已有记录保持不变。

## 在 GitHub 查看与手动运行

1. 打开 [Actions → PaperFerry CI](https://github.com/loumengxinshang/PaperFerry/actions/workflows/ci.yml)，选择一次运行。Summary 展示失败、跳过、Lint 和覆盖率统计。打开 `verify` 的失败步骤查看断言、堆栈或编译错误。
2. 在运行页的 Artifacts 下载 `paperferry-reports`，解压后查看下表所列文件。测试失败时仍尝试生成 JaCoCo 并收集可用报告。编译失败、提前取消或超时时，可能只有日志或部分文件。
3. 成功后可下载 `paperferry-unsigned-apk`。这是未签名构建，不能直接安装或覆盖正式版。工作流不读取维护者签名，不部署，不创建标签或 Release。
4. 工作流进入默认分支后，有写权限的协作者可以选择 **Run workflow**，选分支，保留勾选 `full_tests`，再点击 **Run workflow**。取消勾选即手动跑常规检查。

| 本地输出（相对 `app/build/`） | 用途 |
| --- | --- |
| `reports/tests/testDebugUnitTest/index.html`、`test-results/testDebugUnitTest/TEST-*.xml` | JVM 类、方法、失败详情和耗时 |
| `reports/web/junit.xml` | Node 测试结果与失败详情 |
| `reports/jacoco/debugCoverage/html/index.html`、`reports/jacoco/debugCoverage/debugCoverage.xml` | Java 行、分支和类覆盖率，仅统计应用编译出的 Java 类，不含 JavaScript 或真机 |
| `reports/lint-results-release.html`、对应 XML 和文本 | Android Lint 定位 |
| `outputs/apk/release/app-release-unsigned.apk` | 未签名构建 |

`--continue` 让互不依赖的 Gradle 任务继续执行，失败状态仍保留。网页回归也会在 Android 任务失败后尝试执行。汇总脚本会拒绝空测试、失败、跳过、缺失或无法解析的报告，以及没有命中的覆盖率数据。用报告寻找未覆盖的业务路径，不用无意义断言追求百分比。

### 如何处理失败的检查

| 首个异常 | 维护者的处理方式 |
| --- | --- |
| Gradle Wrapper 的 SHA-256 不匹配 | 暂停合并。先对照 [Gradle 官方校验值](https://gradle.org/release-checksums/) 核实 JAR 和发行包，再检查 JDK、Android Gradle Plugin 兼容性。经确认升级时同步变更版本和校验值，不能删除校验步骤。 |
| Maven 下载依赖返回 HTTP 429 | 核对请求的仓库和组件，等限流解除后重跑失败的作业。若仍失败，保留日志排查缓存和上游状态。不要反复重试或降级测试要求。 |
| CodeQL 显示缺少分析配置 | 比对主线和 PR 的语言列表及提交号。新语言刚加入默认分析时，较早的 PR 可能没有相应任务。核实新配置生效并取得完整扫描结果后再合并。 |
| 汇总显示报告缺失 | 从第一个失败步骤排查。依赖下载、编译或测试执行器启动失败都可能导致后续没有 XML，单独重跑汇总不会修复原始错误。 |

## 触发、权限与用量

- 所有 PR 都会运行 `verify`，包括纯文档 PR，保证主分支能够收到必需检查的结论。功能分支推送不会另跑一次。合并后仅对 `main` 的非纯文档变更再检查一次。根目录 Markdown、`docs/` 和反馈模板的单独更新不会触发主线构建。
- 每次只有一个标准 `ubuntu-latest` 作业，常规上限 25 分钟，完整上限 40 分钟。同一 PR 或主线的新运行取消过时的自动任务。手动运行独立分组，避免自动推送中断压力测试。
- 仓库权限仅 `contents: read`，检出后不保留凭据。不使用 `pull_request_target`，不注入 Secrets。所有 Action 来自 GitHub 官方并固定完整 SHA。升级时核对对应发布提交和 [Gradle Wrapper 校验值](https://gradle.org/release-checksums/)，用 `actionlint .github/workflows/ci.yml` 做本地检查。
- 仅缓存 Wrapper 发行包、Gradle 模块和 Robolectric 运行库。缓存键跟随构建配置变化，只有成功的 `main` 推送保存缓存。PR 可读依赖缓存，不向其中放入私有配置或密钥。所有报告和 APK 保留 3 天。

按 [GitHub Actions 计费说明](https://docs.github.com/en/billing/concepts/product-billing/github-actions)，公开仓库使用标准托管运行器，每次扣减的免费计算额度为 **0**。如果改为私有仓库，GitHub Free 每月含 12 美元等值的计算额度，按标准 Linux 每分钟 0.006 美元折算约 2,000 分钟，可能与其他任务共享。

| 单次运行 | 预估运行时间 | 私有仓库折算消耗 |
| --- | --- | --- |
| 常规检查，缓存命中 | 3–6 分钟 | 约 0.018–0.036 美元等值 |
| 常规检查，首次下载 | 6–12 分钟 | 约 0.036–0.072 美元等值 |
| 手动完整检查 | 5–15 分钟 | 约 0.030–0.090 美元等值 |

以上为规划估算，实际耗时以 Actions 运行页为准。GitHub Free 的产物和缓存额度分别为 500 MB、10 GB，存储按时间累计。依赖缓存独立于三天过期的产物。无需配置收费服务、账单或预算。

## 仍需人工验证

- 在实体 Android 手机上验证文件选择器和长期授权、实际 PDF 和大图解码、低内存与后台省电限制、锁屏持续供书、进程重启、不同屏幕的触控与旋转。
- 在可信私人热点上连接实体 NS2，验证系统代理入口、全屏重试、真实手柄、快速反向滚动、切卷闪烁、断线重连与系统约 20 分钟关窗前的进度提示。离线脚本不能测量主机实际帧率、网络抖动或系统缓存释放。
- 正式发布前另行验证原签名、覆盖升级和旧版真实数据兼容性。按 [构建说明](BUILD.md) 单独进行维护者复核。
