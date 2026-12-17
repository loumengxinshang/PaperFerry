<div align="center">

<img src="docs/brand/paperferry.svg" width="88" height="88" alt="PaperFerry">

# PaperFerry · 纸渡

**Let stories reach another screen.**

[Download APK](https://github.com/loumengxinshang/PaperFerry/releases/download/v1.5.0/PaperFerry-v1.5.0.apk) · [Release and checksums](https://github.com/loumengxinshang/PaperFerry/releases/tag/v1.5.0) · [中文](README.md)

</div>

A local-first, cross-device reader. Keep your library on an Android phone and read there or on a Nintendo Switch 2 connected to your personal hotspot. Reading works without a PC, internet access or a cloud account. The app interface is primarily in Chinese.

![Web shelf in a desktop browser with synthetic titles](docs/images/shelf.png)

## Get started

Install the APK on an Android 8.0+ phone. Tap **＋** in 我的书房 and choose a folder. PaperFerry groups your books automatically. Tap a book to read on your phone with sharing turned off.

## Connect a Nintendo Switch 2

**On your phone**, turn on a password-protected hotspot and connect your Switch 2 to it. In PaperFerry, tap **服务 → 一键启动阅读服务**. Keep that screen open.

**On your Switch 2**, edit the settings for that hotspot.

| Setting | Value |
|---|---|
| IPv4 address | Automatic |
| DNS | Automatic |
| Proxy server | **On** |
| Server | The **IP address to the left of `→ /shelf`** on your phone’s 服务 screen (the hotspot gateway) |
| Port | The number after **Proxy** (代理) on the same screen. The default is **`8888`** |
| Proxy authentication | Off |

For example, if your phone shows `192.168.43.1 → /shelf` and `Web 8080 · Proxy 8888`, enter **`192.168.43.1`** for Server and **`8888`** for Port. Use the address shown on your phone.

Save and reconnect. Open the sign-in prompt when it appears to reach your shelf. When done, stop the service on your phone and restore the previous proxy settings.

**Privacy.** The local HTTP shelf has no separate password or encryption. Other clients that can reach it may read your books or change progress and preferences. Share only a dedicated folder. Do not run the service on public networks.

## Current scope

The current release is **v1.5.0 (build 15)**. Before upgrading, export your settings and progress, stop the service and install the update over the existing app. If a sequel appeared as an edition of the original, pull down in 书库 to refresh the library.

PaperFerry reads PDFs and folders of JPEG, PNG or WebP images, including long strips. It supports touch, controllers, rotation, phone remote controls and progress sync. Page buffers are temporary. The phone retains the index, preferences, bookmarks and reading progress. TXT indexing is available. Novel reading, EPUB support and additional devices are future directions.

The v1.5.0 release was tested with Android simulation and desktop browsers. Physical-device upgrades, sign-in and touch behavior on the console still need verification. System software determines sign-in availability and window lifetime.

An independent project with no affiliation with Nintendo. Bring your own reading material. No books or content services are bundled. The source is publicly viewable and downloadable. No open-source license has been selected. See [third-party notices](THIRD_PARTY_NOTICES.md).
