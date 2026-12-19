<div align="center">

<img src="docs/brand/paperferry.svg" width="82" height="82" alt="PaperFerry">

# PaperFerry · 纸渡

**Keep comics on your phone. Pick up where you left off on Switch 2.**

[**Download v1.5.2 for Android**](https://github.com/loumengxinshang/PaperFerry/releases/download/v1.5.2/PaperFerry-v1.5.2.apk) · [User guide in Chinese](docs/使用指南.md) · [Changelog](CHANGELOG.md) · [中文](README.md)

</div>

Read your own comics on Android or share them with a Nintendo Switch 2 over your phone’s hotspot. Install the app on the phone only. No console modifications, PC or internet connection are needed for everyday reading. The interface is primarily in Chinese.

![PaperFerry’s web shelf with sample comics in a desktop browser](docs/images/shelf.png)

The local 2.0.4 test build supports [TXT and EPUB reading](docs/使用指南.md#小说阅读) under 书库 → 小说, with immersive reading on Android and a two-column layout with controller navigation on NS2. The public download above remains at 1.5.2.

## Import your comics

Install the APK on Android 8.0 or later. Tap **＋** in the top right of 我的书房 (Home) and choose your comics folder. PaperFerry groups your books automatically. Select a title and a volume to read.

Bring your own PDFs, folders of JPEG, PNG or WebP images, or long strips. Only use files you have permission to read. For phone-only reading, leave the service off.

## Connect a Switch 2 in three steps

### 1. Find your phone’s hotspot gateway

Open **服务 (Service) → 热点网关 (Hotspot gateway)**. Note the addresses and close the list. Turn on a password-protected hotspot, reopen the list and **choose the new address**. Tap 一键启动阅读服务 (Start reading service).

If the hotspot is already on or several addresses appeared, connect the console and check its network details. Select the address that matches the **IPv4 gateway**.

### 2. Set the proxy on your console

In Internet Settings, connect to the hotspot. Select it again, open **Change Settings** and scroll to Proxy Settings.

| Switch 2 setting | Value |
| --- | --- |
| IPv4 address and DNS | Both automatic |
| Proxy server | **On** |
| Server | The **IP address to the left of `→ /shelf`** on the phone’s 服务 screen. Enter only digits and dots. |
| Port | The number following **代理 (Proxy)** on the same screen. The default is **`8888`**. |
| Auto-authentication | Off |

If you see 网页 8080 and 代理 8888, enter **8888**. The pictures use 你的网关 as a placeholder for your gateway.

<p align="center">
  <img src="docs/images/hotspot-gateway.jpg" alt="Select the gateway that appeared after enabling the hotspot" width="280">
  <img src="docs/images/switch-proxy.jpg" alt="Copy the gateway to Server and the proxy port to Port. Keep authentication off." width="375">
</p>

### 3. Save and reconnect

Choose **Save → Connect to This Network** and confirm the sign-in prompt. Pick a book and volume. Tap the center of the page to open 视图 (View) for scrolling, double pages and rotation. Use touch, a controller or the phone remote.

**Window closed after about 20 minutes?** Leave the hotspot and service on. Reconnect and reopen the sign-in window. Within 30 minutes of the last confirmed position, a matching session and unchanged progress can take you back to your page. Otherwise tap 继续阅读 (Continue reading). The optional reminder cannot extend the system time limit. [Connection help in Chinese](docs/使用指南.md#连接排查)

The shelf uses local HTTP without encryption. Use a trusted private hotspot. When finished, stop the service and restore the original proxy settings.

## Updates and feedback

Before upgrading, export progress, bookmarks and settings under 设置 → 数据与备份. Stop the service and install over your existing copy. [Downloads and checksums](https://github.com/loumengxinshang/PaperFerry/releases/latest) · [Report a problem](https://github.com/loumengxinshang/PaperFerry/issues/new?template=bug_report.yml) · [Request a feature](https://github.com/loumengxinshang/PaperFerry/issues/new?template=feature_request.yml)

[Build instructions](docs/BUILD.md) · [Security and privacy](SECURITY.md) · [Third-party notices](THIRD_PARTY_NOTICES.md)

PaperFerry is independent of Nintendo. The source is publicly available for inspection and download. No open-source license has been selected.
