# 从源码构建 2.2.0

[下载 2.2.0](https://github.com/loumengxinshang/PaperFerry/releases/tag/v2.2.0) · [校验安装包](#校验安装包) · [更新记录](../CHANGELOG.md)

纸渡 2.2.0 的应用 ID 为 `lab.ns2.browser`，版本码为 `52`。最低 Android 8.0（API 26），目标 API 35。

工程使用 JDK 21、Gradle 8.9、Android Gradle Plugin 8.7.3、Android SDK 35 和 Build Tools 34.0.0。设置 JAVA_HOME、ANDROID_HOME，并将 JDK 的 bin 目录加入 PATH。首次使用 Wrapper 需要获取 Gradle 和构建依赖。离线时要事先备齐这些依赖，运行模拟测试还需要 Robolectric 对应的 Android 运行库。

## 通用构建

提交代码前按[自动化测试与 CI](CI.md)运行标准测试、网页回归和覆盖率检查。下方的 `smokeJvm` 也会发现新增的 `*Test` 类，适合 Windows 中文路径下的本地验证，仅输出控制台结果。

在项目根目录的 Windows PowerShell 中运行

```powershell
.\gradlew.bat :app:assembleRelease
.\gradlew.bat :app:lintRelease :app:smokeJvm
```

第一条命令生成 `app/build/outputs/apk/release/app-release-unsigned.apk`。第二条运行静态检查和 Robolectric 测试，覆盖手机导入与自动分组、漫画、TXT 和 EPUB 解析、小说进度、书签与备份等。浏览器和真机测试需单独执行。其他系统可使用 `./gradlew`。也可用 `.\scripts\build.ps1 -Check` 一次完成。首次测试所需库准备好后可加 `-Offline`。没有提供私钥。签名不同的构建无法直接覆盖现有发行包，建议在隔离环境测试。

## 维护者复核

调试开发用 `:app:assembleDebug`，仅在隔离的开发环境中运行。公开 CI 使用不可调试的 `:app:assembleRelease`，输出未签名 APK。正式版仅由维护者在干净副本中使用原身份签名。若缺少原密钥、可用的本地配置或匹配的证书指纹，立即停止正式打包，不能生成新密钥替代。构建脚本不会覆盖 `dist` 中的同名发行件。

原版本签名身份在仓库外。维护者设置 ANDROID_USER_HOME 指向已保管该身份的目录，使用原环境的 GRADLE_USER_HOME 和 SDK。以下示例中的两个变量分别代表已安装的 Gradle 8.9 启动文件和备齐测试依赖的用户目录。

```powershell
.\scripts\build.ps1 -Check -Offline -VerifyUpgrade -GradlePath $gradle -TestHome $tools
.\scripts\verify_release.ps1
$version = (& .\scripts\release_version.ps1).Name
Get-FileHash -Algorithm SHA256 ".\dist\PaperFerry-v$version.apk"
```

只有显式指定维护者选项才在脚本中选择历史本地调试签名身份。Release 保持不可调试。脚本检查包名、版本、权限、证书、签名方案和对齐，并输出 SHA-256。没有原签名身份请用通用构建。签名验证不包括连接设备或覆盖安装。

使用空目录重新解压源码、相同依赖和原签名环境可复核交付 APK。仓库未包含私有测试环境或个人文件。

有 Node.js 时，在仓库根目录运行 `node scripts/continuous_test.cjs` 可离线检查连读的双向移动、预读上限、内存压力恢复和离开清理。另运行 `node scripts/motion_test.cjs` 检查三个速度档的摇杆、方向键、动画回调延迟、脚本整体暂停、反向与松手。`node scripts/viewport_test.cjs` 检查并发限制、视口合并、优先更新和常规轮询间隔。以上均为模拟测试，真机速度需另测。

## 校验安装包

以下以已发布的 2.2.0 为例。请在[对应版本的发布页](https://github.com/loumengxinshang/PaperFerry/releases)下载 APK 和 `SHA256SUMS.txt`，放在同一目录。用 PowerShell 计算 APK 的 SHA-256，并与清单里**同名文件**的记录比对。

```powershell
Get-FileHash -Algorithm SHA256 .\PaperFerry-v2.2.0.apk
Get-Content -LiteralPath .\SHA256SUMS.txt
```

有 Android SDK 的用户还可运行 `apksigner verify --verbose --print-certs PaperFerry-v2.2.0.apk`。正式包的应用 ID 为 `lab.ns2.browser`，原签名证书的 SHA-256 为 `31304bd2ca1d8220c02157b2ec09d6219eeba5eedc7aaeb83a03ffad4f648a89`。签名或文件校验不符时，请保留现有应用与数据，重新核对下载来源。

## 准备发布文件

从待发布提交的干净副本完成上面的维护者构建和验证，再运行以下命令。

```powershell
.\scripts\prepare_release.ps1
```

脚本读取 `app/build.gradle` 的版本名和版本码，调用已有签名和权限检查，验证 APK 的本地校验文件，再把已签名 APK 和 `SHA256SUMS.txt` 放入 `dist/github-v版本号/`。目录已存在时会停止。预发布使用 `-Tag vX.Y.Z-rc.N`，文件名、目录和校验清单共用该标签。脚本只在本地准备文件，不创建标签或上传。详见[草稿与发布步骤](MAINTENANCE.md#准备发布)。

从 2.0.4 起，每个正式版本使用独立的 `v主版本.次版本.修订号` 标签。手动附件只选该目录中的两份文件。源码使用 GitHub 按标签生成的 ZIP 或 tar.gz，复核版本时以标签指向的提交为准。1.5.2 及更早的发布保留原来的附件和校验文件。
