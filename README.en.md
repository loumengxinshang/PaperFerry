<div align="center">

<img src="docs/brand/paperferry.svg" width="88" height="88" alt="PaperFerry">

# PaperFerry · 纸渡

**Let stories reach another screen.**

[Download APK](https://github.com/loumengxinshang/PaperFerry/releases/download/v1.5.0/PaperFerry-v1.5.0.apk) · [Release and checksums](https://github.com/loumengxinshang/PaperFerry/releases/tag/v1.5.0) · [中文](README.md)

</div>

A local-first, cross-device reader. Keep your library on an Android phone and read there or on a Nintendo Switch 2 connected to your personal hotspot. Reading works without a PC, internet access or a cloud account. The app interface is primarily in Chinese.

![Web shelf in a desktop browser with synthetic titles](docs/images/shelf.png)

## Get started

1. Install the APK on an Android 8.0+ phone. If upgrading from NS2 Reader, export your settings and progress first. Keep the existing installation and its data.
2. Tap **＋** in 我的书房 and select a dedicated folder in the Android picker. It can contain one book or a whole library. PaperFerry v1.5.0 (build 14) detects titles, editions and volumes automatically. Existing folders keep their grouping. Select a book and a volume to read with sharing turned off.
3. For a second screen, use a password-protected personal hotspot with trusted devices only. Connect the console and note the gateway IPv4 address and previous proxy settings.
4. In 服务 on the phone, select that gateway and start the reading service. On this hotspot connection only, set the console proxy to the gateway and the displayed **proxy port** (default 8888). Leave IP and DNS automatic and proxy authentication off.
5. Reconnect and open the system sign-in window if offered. Choose a book. Tap the center to access view settings, page navigation and bookmarks. When done, stop the service and restore the previous proxy settings.

**Privacy.** The local HTTP shelf has no separate password or encryption. Other clients that can reach it may read your books or change progress and preferences. Share only a dedicated folder. Do not run the service on public networks.

## Current scope

PaperFerry reads PDFs and folders of JPEG, PNG or WebP images, including long strips. It supports touch, controllers, rotation, phone remote controls and progress sync. Page buffers are temporary. The phone retains the index, preferences, bookmarks and reading progress. TXT indexing is available. Novel reading, EPUB support and additional devices are future directions.

The v1.5.0 release was tested with Android simulation and desktop browsers. Physical-device upgrades, sign-in and touch behavior on the console still need verification. System software determines sign-in availability and window lifetime.

An independent project with no affiliation with Nintendo. Bring your own reading material. No books or content services are bundled. The source is publicly viewable and downloadable. No open-source license has been selected. See [third-party notices](THIRD_PARTY_NOTICES.md).
