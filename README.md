# Moe Memos

Moe Memos 是一款面向 Android 和 iOS 的随手记应用。可以把笔记保存在设备上，也可以连接自托管的 Memos 服务器，在多台设备间同步。

[下载最新版](https://github.com/bluarry/MoeMemosAndroid/releases/latest) · [构建与发版说明](flutter_app/README.md) · [上游英文说明](https://github.com/mudkipme/MoeMemosAndroid#readme)

## 功能

- **本地笔记与离线编辑**。打开应用即可使用本地笔记本。连接 Memos 后，离线修改会先保存到设备，恢复连接后可重试同步。
- **Markdown 与待办**。编辑时可切换预览，支持标题、代码、链接、图片和文件附件。待办可在笔记中直接勾选。
- **时间线、标签与搜索**。按时间浏览笔记，用 `#标签` 分类，搜索正文、标签或附件名。常用笔记可以置顶，暂时用不到的笔记可以归档，之后可恢复。
- **写作活动热图**。从首页查看最近 28 天的记录，点选日期即可筛选当天的笔记。
- **自托管 Memos**。使用服务器地址和访问令牌登录，支持切换账号、设置笔记可见范围，以及在「发现」页浏览服务器上可见的笔记。
- **系统分享与显示**。Android 可从系统分享菜单接收文本、网页链接和文件，也支持从选中文本创建笔记。两端均可分享笔记文本，支持简体中文、英文和系统深色模式。
- **本地备份**。通过 ZIP 导出和恢复本地笔记、附件及置顶、归档等状态，也可导入原 Kotlin 版导出的本地备份。

## 安装与使用

| 平台 | 适用版本 | 安装包 |
| --- | --- | --- |
| Android | Android 7.0 及以上 | 下载 `MoeMemos-<版本>.apk` 后安装 |
| iOS | iOS 15 及以上 | 下载 `MoeMemos-<版本>-unsigned.ipa`，自行签名后安装 |

两个安装包及 `SHA256SUMS.txt` 均可在 GitHub Releases 下载。[发布页](https://github.com/bluarry/MoeMemosAndroid/releases)

- **本地使用**。打开应用，点「新笔记」即可开始记录。
- **连接服务器**。在 Memos 的账号设置中创建访问令牌，再到应用的「设置 → 连接 Memos 服务器」输入地址和令牌。客户端适配 Memos 0.21、0.27–0.31 及 26.10–26.11 系列所用的接口。
- **从原版迁移**。两个 Android 版本可以并装。先在 Kotlin 版导出本地 ZIP 备份，再到 Flutter 版的「设置 → 本地备份 → 从 ZIP 导入」恢复。服务器笔记可通过重新连接同一账号同步。

## 项目来源

本项目基于 [Moe Memos 安卓版](https://github.com/mudkipme/MoeMemosAndroid) 开发。跨平台客户端位于 [`flutter_app/`](flutter_app)，可以作为自托管 [Memos](https://github.com/usememos/memos) 的第三方客户端使用。

[GPLv3 许可证](LICENSE)
