# Moe Memos Flutter

Flutter 版支持离线本地笔记、自托管 Memos 同步、Markdown 和待办、附件、标签、全文搜索、置顶、归档和写作热图。界面跟随系统深色模式，支持简体中文和英文。Android 可以接收系统分享和选中文本，两端都可分享笔记文本。

在「设置 → 连接 Memos 服务器」中填写服务器地址和访问令牌。客户端识别 Memos 0.21 的旧路由、0.27–0.31 的版本化路由，以及 26.10 起的日历版本路由。离线更改会保存在设备上，应用回到前台或在打开时重试同步，也可手动下拉刷新。

「发现」会分页展示已连接服务器上公开或当前账号可见的笔记。「设置 → 编辑与搜索」可按笔记本开启自动保存和归档搜索。「设置 → 服务器与同步」可查看服务器版本、更新访问令牌、设置新笔记默认可见性和查看同步状态。需要双向 TLS 的 HTTPS 服务器可在连接表单中导入含私钥的 PKCS#12 客户端证书。

「同步删除到服务器」按账号保存，默认开启。关闭后，删除只影响本机，服务器副本会保留，后续同步也不会将其重新显示在本机。修改开关只影响之后的删除操作。

在「设置 → 界面 → 底部菜单」可选择显示「时间线、标签、归档、发现」中的哪些页面。选择保存在当前设备上，切换笔记本时继续使用。隐藏时间线后，可用首页右上角的「＋」新建笔记。

## 从 Kotlin 版迁移

Flutter APK 的包名为 `me.mudkip.moe_memos`，可与 Kotlin 版并装。本地笔记可以从 Kotlin 版导出 ZIP，再在 Flutter 版的「设置 → 本地备份 → 从 ZIP 导入」恢复。服务端笔记可通过重新连接对应账号同步。单个新附件上限为 24 MiB，Flutter 版备份处理上限为 96 MiB。

## 构建 Android APK

使用 Flutter 3.50.3、JDK 17、Android SDK 34–36、CMake 和 NDK 28.2.13676358。在仓库根目录执行以下命令。

```sh
cd flutter_app
flutter pub get --enforce-lockfile
flutter analyze
flutter test
flutter build apk --release
```

APK 位于 `build/app/outputs/flutter-apk/app-release.apk`。默认签名用于安装测试。发布签名在构建前通过以下环境变量配置：

- `ANDROID_SIGNING_STORE_FILE`
- `ANDROID_SIGNING_STORE_PASSWORD`
- `ANDROID_SIGNING_KEY_ALIAS`
- `ANDROID_SIGNING_KEY_PASSWORD`

## 构建 iOS IPA

在装有 Xcode 的 macOS 上执行以下命令。用 Xcode 打开 `ios/Runner.xcworkspace`，在 Runner 的 Signing & Capabilities 中选择团队，配置 `me.mudkip.moeMemos` 或团队自己的 Bundle ID 和签名。IPA 位于 `build/ios/ipa/`，Runner 的最低系统版本为 iOS 15。

```sh
cd flutter_app
flutter pub get --enforce-lockfile
flutter build ipa --release
```

可用 `flutter build ipa --release --export-options-plist=/path/to/ExportOptions.plist` 指定 Xcode 导出设置。仅检查 iOS 编译时，可用 `flutter build ios --release --no-codesign`。

[Flutter iOS 发布文档](https://docs.flutter.dev/deployment/ios)

## GitHub Actions

[Build and release Flutter Moe Memos](../.github/workflows/build-flutter.yml) 对 Flutter 修改运行分析、测试和双平台打包。推送与 `pubspec.yaml` 版本一致的标签，例如 `v1.0.0`，会自动在 GitHub Releases 发布签名 APK、未签名 IPA 和 `SHA256SUMS.txt`。如 `v1.0.0-beta.1` 的标签会发布为预发布版。已有同名 Releases 时，发版任务会失败并保留现有下载文件。原生 Kotlin 版继续使用无 `v` 前缀的标签。

需要跨版本覆盖更新时，应配置固定的 Android 发布密钥，并设置 `ANDROID_KEYSTORE_BASE64`、`ANDROID_SIGNING_STORE_PASSWORD`、`ANDROID_SIGNING_KEY_ALIAS` 和 `ANDROID_SIGNING_KEY_PASSWORD`。四项均未配置时，APK 使用运行器的测试签名，各次构建之间可能需要卸载后重新安装。IPA 无需 Apple 签名 Secrets，安装前须自行签名。
