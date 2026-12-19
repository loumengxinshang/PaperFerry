<div align="center">

<img src="docs/brand/paperferry.svg" alt="纸渡折纸船" width="82" height="82">

# 纸渡 PaperFerry

**手机装书，Switch 2 接着读。**

[**下载 Android 版 v1.5.2**](https://github.com/loumengxinshang/PaperFerry/releases/download/v1.5.2/PaperFerry-v1.5.2.apk)　·　[使用指南](docs/使用指南.md)　·　[更新记录](CHANGELOG.md)　·　[English](README.en.md)

</div>

把自己的漫画导入安卓手机，就能在手机上读，也能通过个人热点在 Nintendo Switch 2（NS2）上看。主机无需安装软件或改机，日常阅读无需电脑或外网。

![在桌面浏览器上用示例漫画演示的纸渡书架](docs/images/shelf.png)

2.0.3 本地测试版可从「书库 → 小说」[导入和阅读 TXT、EPUB](docs/使用指南.md#小说阅读)。手机支持沉浸阅读，NS2 支持宽屏双栏和手柄操作。上方公开下载仍为 1.5.2。

## 先在手机上导入漫画

在 Android 8.0 或更高版本的手机上安装 APK。打开「我的书房」，点右上角 **＋**，选择漫画文件夹。纸渡会自动分组，点开作品选一卷就能读。

支持 PDF、JPG、JPEG、PNG、WebP 图片文件夹和条漫。请自备有权阅读的文件。只在手机上读，可以一直关闭阅读服务。

## 三步连上 Switch 2

### 1. 手机开热点，找出新增的地址

打开纸渡底部的 **「服务」→「热点网关」**，看一眼已有地址，关掉列表。开启带密码的个人热点，再点一次「热点网关」。**选多出来的那个地址**，点「一键启动阅读服务」。

热点已经开了，或者多出好几个地址？让 NS2 先连上热点，查看连接详情里的**网关 IPv4**，在手机上选相同的地址。

### 2. 主机连上热点，填写代理

进入 NS2「互联网设置」，连上手机热点。再点这个热点，选 **「更改设置」**，往下滑到「代理服务器」。

| NS2 设置项 | 怎么填 |
| --- | --- |
| IPv4 地址、DNS | 都选自动 |
| 代理服务器设置 | **开启** |
| 服务器 | 手机「服务」页 **`→ /shelf` 左边的 IP 地址**，只填数字和点 |
| 端口 | 手机「服务」页 **「代理」后面的数字**，默认 **`8888`**（四个 8） |
| 自动验证 | 关闭 |

手机同时显示「网页 8080」和「代理 8888」时，主机填 **8888**。图里的「你的网关」代表你手机上的实际地址。

<p align="center">
  <img src="docs/images/hotspot-gateway.jpg" alt="手机开热点前后对照，选择新增网关并启动阅读服务" width="280">
  <img src="docs/images/switch-proxy.jpg" alt="手机网关填入服务器，代理端口填入端口，关闭自动验证" width="375">
</p>

### 3. 保存、重连，进入书架

点 **「保存」→「连接到此网络」**。出现登录提示后点 **「OK」**，选作品和卷册。点画面中央打开「视图」，可以切换上下连读、双页和旋转。支持手柄、触摸和手机遥控。

**约 20 分钟后窗口关闭？** 热点和手机服务都别关，重新连接热点并打开登录窗口。同一次服务内，距上次确认进度不足 30 分钟且会话与进度匹配时，可自动回到原页。没自动打开就点「继续阅读」。窗口提醒无法延长系统时限。[没有登录提示或显示「无法使用该功能」](docs/使用指南.md#连接排查)

书架使用局域网明文连接，请只在可信私人热点上开启。读完后停止手机服务，恢复主机原来的代理设置。

## 更新与反馈

升级前在「设置 → 数据与备份」分别导出进度与书签、配置。停止服务后直接覆盖安装。[下载与校验](https://github.com/loumengxinshang/PaperFerry/releases/latest) · [报告问题](https://github.com/loumengxinshang/PaperFerry/issues/new?template=bug_report.yml) · [功能建议](https://github.com/loumengxinshang/PaperFerry/issues/new?template=feature_request.yml)

[构建说明](docs/BUILD.md) · [安全与隐私](SECURITY.md) · [第三方声明](THIRD_PARTY_NOTICES.md)

纸渡是独立项目，与 Nintendo 无隶属、合作或授权关系。源码公开可查，项目未声明开源许可证。
