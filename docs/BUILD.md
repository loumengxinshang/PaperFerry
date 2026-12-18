# 从源码构建 1.5.1

工程使用 JDK 21、Gradle 8.9、Android Gradle Plugin 8.7.3、Android SDK 35 和 Build Tools 34.0.0。设置 JAVA_HOME、ANDROID_HOME，并将 JDK 的 bin 目录加入 PATH。首次使用 Wrapper 需要获取 Gradle 和构建依赖。离线时要事先备齐这些依赖，运行模拟测试还需要 Robolectric 对应的 Android 运行库。

## 通用构建

在项目根目录的 Windows PowerShell 中运行

```powershell
.\gradlew.bat :app:assembleRelease
.\gradlew.bat :app:lintRelease :app:smokeJvm
```

第一条命令生成 `app/build/outputs/apk/release/app-release-unsigned.apk`。第二条运行静态检查和 Robolectric 测试，包含手机导入与自动分组。其他系统可使用 `./gradlew`。也可用 `.\scripts\build.ps1 -Check` 一次完成。首次测试所需库准备好后可加 `-Offline`。没有提供私钥。签名不同的构建无法直接覆盖现有发行包，建议在隔离环境测试。

## 维护者复核

原版本签名身份在仓库外。维护者设置 ANDROID_USER_HOME 指向已保管该身份的目录，使用原环境的 GRADLE_USER_HOME 和 SDK。以下示例中的两个变量分别代表已安装的 Gradle 8.9 启动文件和备齐测试依赖的用户目录。

```powershell
.\scripts\build.ps1 -Check -Offline -VerifyUpgrade -GradlePath $gradle -TestHome $tools
.\scripts\verify_release.ps1
Get-FileHash -Algorithm SHA256 .\dist\PaperFerry-v1.5.1.apk
```

只有显式指定维护者选项才在脚本中选择历史本地调试签名身份。Release 保持不可调试。脚本检查包名、版本、权限、证书、签名方案和对齐，并输出 SHA-256。没有原签名身份请用通用构建。签名验证不包括连接设备或覆盖安装。

使用空目录重新解压源码、相同依赖和原签名环境可复核交付 APK。桌面触控、品牌界面和故障测试的复核办法见[验证记录](验证记录.md)。仓库未包含私有测试环境或个人文件。
