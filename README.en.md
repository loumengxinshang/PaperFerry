<div align="center">

<img src="docs/brand/paperferry.svg" width="88" height="88" alt="PaperFerry">

# PaperFerry · 纸渡

**Let stories reach another screen.**

[**Download v1.5.2 for Android**](https://github.com/loumengxinshang/PaperFerry/releases/download/v1.5.2/PaperFerry-v1.5.2.apk) · [Release notes and checksums](https://github.com/loumengxinshang/PaperFerry/releases/tag/v1.5.2) · [中文](README.md)

</div>

Keep your comics on an Android phone and read them there or on a Nintendo Switch 2 over your phone’s hotspot. Install PaperFerry on the phone only. Reading works without a PC, internet connection or console modification. The app interface is primarily in Chinese.

![PaperFerry’s web shelf in a desktop browser with sample titles](docs/images/shelf.png)

## Import your comics

Install [PaperFerry-v1.5.2.apk](https://github.com/loumengxinshang/PaperFerry/releases/download/v1.5.2/PaperFerry-v1.5.2.apk) on Android 8.0 or later. Tap **＋** in the top right of 我的书房 (Home) and choose your comics folder. PaperFerry groups the books automatically. Select a title and volume to start reading. Phone-only reading needs no service.

Bring your own PDFs or folders of JPEG, PNG or WebP images, including long strips. Only use files you have permission to read.

## Read on Nintendo Switch 2

### 1. Find the hotspot gateway on your phone

1. In PaperFerry, tap **服务 (Service) → 热点网关 (Hotspot gateway)**. Note which addresses appear, then close the list.
2. Turn on a password-protected hotspot. Open 热点网关 again and **select the address that appeared when you turned on the hotspot**.
3. Tap **一键启动阅读服务 (Start reading service)**. Keep this screen open for the address and port.

If your hotspot was already on or several addresses appeared, connect the Switch 2 to it and check the network details. Select the address matching the console’s **IPv4 gateway**. Interface names vary by phone.

### 2. Set the proxy on the console

In Internet Settings, connect to the phone’s hotspot. Select it again, open **Change Settings** and scroll to **Proxy Settings**.

| Switch 2 setting | Value |
| --- | --- |
| IPv4 address | Automatic |
| DNS | Automatic |
| Proxy server | **On** |
| Server | The **IP address to the left of `→ /shelf`** on the phone’s 服务 screen. Enter only the digits and dots. |
| Port | The number after **代理 (Proxy)** on the same screen. The default is **`8888`**. |
| Auto-authentication | Off |

If the phone shows `网页 8080` and `代理 8888`, enter **8888**. The pictures use 你的网关 as a placeholder for your own gateway address.

<p align="center">
  <img src="docs/images/hotspot-gateway.jpg" alt="Compare addresses before and after turning on the hotspot and select the new one" width="280">
  <img src="docs/images/switch-proxy.jpg" alt="Copy the gateway to Server and the proxy port to Port. Keep authentication off." width="375">
</p>

### 3. Save and reconnect

Select **Save → Connect to This Network**. Confirm the sign-in prompt to open your shelf, then choose a book and volume. The phone’s service screen shows the connection stage.

- Tap the center of the page and choose 视图 → 上下连读 → 完成 for continuous scrolling. Use touch, a stick or the directional buttons. You can also select double pages or rotate the view by 90°.
- When you finish, stop the phone service and restore the original proxy settings. Use a trusted private hotspot. The shelf uses local HTTP without a separate password or encryption. Other devices on the network may access your library. See [security and privacy](SECURITY.md).

### If the sign-in window closes

The console may close the window after about **20 minutes**, even while you turn pages. Leave the hotspot and service on, reconnect to the network and reopen the sign-in window. If the phone matches the same session and unchanged progress within 30 minutes of the last confirmed position, it can take you back to the page. Otherwise tap 继续阅读 (Continue reading).

Under 设置 → 连接与排查 → 窗口时间提醒, you can enable an estimated reminder one, two or three minutes in advance. It is off by default and cannot extend the time limit.

<details>
<summary>No prompt or “This feature is not available” on opening</summary>

- If there is no sign-in prompt, tap 服务 → 运行自检 on the phone. Verify the proxy is running and check the gateway and proxy port.
- If the feature is unavailable immediately, try connecting the console to the internet without the PaperFerry proxy. Open Nintendo eShop, wait for it to load and exit. Return to the phone hotspot, restore the proxy and reconnect. This helped in a reported case. Everyday reading does not require eShop.

See 服务 → 连接指南与常见问题 in the app or the [troubleshooting guide in Chinese](docs/书库使用指南.md#连接排查).

</details>

## What changed in v1.5.2

- Home redraws visible covers when you return to the app. The original device still needs testing. If a cover stays blank, try switching to 书库 (Library) and back to 我的书房.
- Continuous scrolling adapts prefetch to direction, speed and image decoding time. The console uses temporary memory. 设置 → 缓存 shows hit rates, waits and peak usage.
- Automatic resume can restore zoom and the position within a page. The update also improves progress conflict handling and time tracking.

**Upgrading** — Export progress, bookmarks and settings under 设置 → 数据与备份, stop the service and install the APK over the existing app. No uninstall or reimport is needed.

[Build instructions](docs/BUILD.md) · [Test report](docs/测试报告.md) · [Third-party notices](THIRD_PARTY_NOTICES.md)

PaperFerry is independent of Nintendo. The source is publicly available for inspection and download. No open-source license has been selected.
