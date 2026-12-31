<img align="right" src="android-app/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="Cruise Tune 白底双音符图标" width="88" height="88">

# Cruise Tune

面向 Android 车机的原生音乐播放器。把本地文件夹和夸克网盘里的音乐加入同一个曲库。网盘歌曲可以边播边缓存，也可以提前下载，离线收听。

**[下载最新正式版](https://github.com/maywine/Cruise-Tune/releases/latest)** · [更新记录](CHANGELOG.md) · [从源码构建](#构建)

适用于允许安装 APK 的 Android 6.0（API 23）及以上车机，主要面向 Android 9（API 28）。支持 ARM 32 位和 64 位，不依赖 Google Play 服务。

## 开始使用

1. 在发布页的 **Assets** 中下载 `CruiseTune-<版本>.apk`，安装到车机。
2. 首次打开时，选择「本地音乐目录」并授予文件夹读取权限，或点「连接夸克网盘」扫码登录。选择网盘目录后，可勾选「包含子目录」，再点「使用当前目录」。
3. 扫描完成后，在「曲库」点一首歌开始播放。以后可以从「来源」添加目录，或点目录旁的「管理」刷新曲库。

重复添加同一目录时可复用已有曲库。首次通过不同登录方式关联同一网盘目录时，需要确认账号和目录。移除目录会清理对应的本机曲库记录、队列条目和离线缓存，原始音乐文件会保留。

## 播放与队列

- 支持横竖屏布局。横屏时，左侧显示当前歌曲、进度和播放按钮，右侧可切换「队列」与「曲库」。手动浏览队列后，点「队列」即可回到当前歌曲。
- 曲库和队列可分别按歌曲名称或目录／文件名排序。切换顺序播放和随机播放时保留当前歌曲和进度，列表循环可单独开关。
- 点播放状态可查看播放顺序和循环模式、调整进度或重试当前歌曲。播放失败时，红色感叹号旁会显示错误原因。
- 播放时每 2 秒保存一次进度，切歌、跳转和暂停时也会保存。重新打开应用会恢复队列和进度，默认等待手动继续。可在「设置 → 播放设置」开启「启动时自动播放」。
- 熄屏时自动暂停并保存进度，亮屏后需手动继续播放。

### 封面与歌词

播放面板显示封面、歌手和专辑。歌曲自带的封面保持静止。没有封面时，默认黑胶唱片会随播放旋转，暂停或缓冲时停在原位。点「歌词」切换视图后，仍可查看歌名、调整进度和切歌。

播放器优先读取内嵌歌词，也会查找同一目录下的同名 `.lrc` 文件，例如 `晴空之下.flac` 和 `晴空之下.lrc`。带时间戳的歌词双行同步显示，纯文本歌词可手动滚动。

### 缓存与离线

要在无网络的路段听歌，请提前点「保留离线」，等当前网盘歌曲显示「**已保留**」。

| 界面状态 | 含义 |
| --- | --- |
| 已缓存完整 | 整首歌曲已进入流式缓存，空间不足或清理缓存时可能被移除。 |
| 等待下载／下载中 | 已发起离线下载，尚未完成。 |
| 已保留 | 主动下载的离线音频已完整可用。清理流式缓存会保留这份下载。 |

**自动缓存默认开启，也会使用移动数据。** 播放器按实际播放顺序预先缓存后 3 首歌，遇到临时网络故障会自动重试。在「设置 → 缓存与离线」可关闭自动缓存、查看空间占用、清理流式缓存或移除当前歌曲的离线下载。

## 显示与车机适配

| 设置入口 | 可调整的内容 |
| --- | --- |
| 设置 → 显示与动效 | 默认使用深蓝色夜间主题。可切换到浅色日间主题、提高对比度或减少透明效果。开启「减少动态效果」会停止默认唱片旋转。 |
| 设置 → 车辆适配 → 底部留白 | 原车底栏遮挡控件时，调整底部留白。窗口、弹窗遮罩和触摸区域会一起避让，不控制原车底栏显隐。 |
| 设置 → 车辆适配 → [方向盘按键](docs/steering-wheel.md) | OneOS 适配默认关闭。可检测按键，并分别设置单击、双击和长按动作。 |
| 设置 → 车辆适配 → [仪表媒体显示](docs/dashboard-media-sync.md) | 可将歌名、歌手、播放状态和进度同步到支持的原车仪表。 |

方向盘按键和仪表显示取决于车机固件。开启后请在目标车机上确认按键响应和仪表显示。

## 构建

应用使用 Kotlin、Android Views、OkHttp 和 SQLite，播放服务通过 Media3 管理媒体会话和音频焦点。FLAC 默认使用 [libFLAC 1.5.0 软件解码](android-app/decoder-flac/README.md)，首次构建会下载固定版本的源码。

应用版本由 [version.properties](android-app/version.properties) 统一维护。编译 SDK 为 36，目标 SDK 为 35。

准备 JDK 17、Android SDK Platform 36、Build Tools 35.0.0、NDK 27.2.12479018 和 CMake 3.22.1。通过 `ANDROID_HOME` 或 `android-app/local.properties` 指定 Android SDK 路径。从仓库根目录运行 Gradle Wrapper。

```sh
cd android-app
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintRelease
```

开发包输出到 `android-app/app/build/outputs/apk/debug/app-debug.apk`。覆盖安装需要使用相同签名。要与正式版并排测试，可在 `android-app/` 下运行 `./gradlew :app:assembleAuthCheck` 构建[独立验证包](android-app/README.md#构建变体)。

## 夸克客户端配置

本地音乐和默认的夸克网页扫码登录无需客户端配置。「来源 → 账号管理」可查看其他登录方式，也可移除本机 Token 授权及对应目录。

自行构建并需要 Token 授权时，从仓库根目录复制空模板。已有本地配置时跳过这一步。

```sh
cp -n android-app/config/quark_cli_client.example.json \
  android-app/app/src/main/assets/quark_cli_client.json
```

在本地文件中填写 `clientId` 和 `signKey` 后重新构建。该文件已被 Git 忽略。随 APK 分发的参数可以被提取，请勿填入用户令牌、Cookie 或服务端密钥。登录凭证使用 Android Keystore 加密保存。详见[夸克接入说明](docs/quark-integration.md#token-路线的本地客户端配置)。

## 文档与目录

- [功能与适用范围](docs/features.md) · [界面布局与底部留白](docs/design.md#底部留白与窗口边界) · [夸克接入](docs/quark-integration.md)
- [工程结构](android-app/README.md) · [播放架构](docs/architecture.md) · [测试指南](android-app/TESTING.md)
- [第三方许可](android-app/THIRD_PARTY_NOTICES.md) · [提交与脱敏检查](docs/publishing.md) · [版本发布](docs/releases.md)
- [`android-app/`](android-app/) 包含应用代码、资源和测试。[`tools/`](tools/) 包含构建、图标生成和发布脚本。

## 文档与数据处理

仓库中的文档为脱敏后的研发说明。原始授权页面、二维码、设备标识、个人音乐目录、系统日志、模拟器截图、下载的第三方安装包和本机工具链配置均不纳入版本控制。测试中的账号、令牌和文件名使用合成样例。
