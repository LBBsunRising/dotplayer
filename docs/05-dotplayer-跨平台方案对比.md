# dotplayer Android 与 Windows 跨平台方案对比

dotplayer 1.3.0 已采用 **Kotlin Multiplatform、Compose Multiplatform 和 libVLC**。下文记录选型时的比较。两条路线都能共用界面和业务逻辑，并各自接入 Android 与 Windows 的视频输出。 [当前工程](../dotplayer-kmp/README.md) · [Compose Multiplatform 官方说明](https://kotlinlang.org/compose-multiplatform/)

## 选型时的基础

选型时 Android 版为 1.0.5，采用 Kotlin、Jetpack Compose 和 libVLC 3.7.8。已有黑白界面、目录影音墙、TMDB 中文资料、续播和收藏。Android 模拟器已实播未加密 DVD-Video 和蓝光 ISO。 [开发与验收计划](04-dotplayer-开发计划.md)

## 技术与迁移工作

| 维度 | Kotlin Multiplatform + Compose + libVLC | Flutter + libVLC |
|---|---|---|
| **界面** | 把现有 Compose 组件逐步迁入共用模块。影音墙、详情、设置和播放控件共用，根据窗口宽度调整布局。 | 用 Flutter 重做这些页面，两端共用 Dart 界面。可沿用现有的布局规则、配色和图标。 |
| **影音库与 TMDB** | 把媒体模型、片名解析、剧集归组和 TMDB 匹配从 Android 接口中拆出，迁到共用 Kotlin 代码。 | 把要双端共用的识别、分组、查询和缓存逻辑移植到 Dart。 |
| **本地数据** | 可以把现有 Room 和 DataStore 迁到跨平台版本，数据库和设置的存放位置由各端提供。 | 共用 Dart 数据层。Android 覆盖升级需为原有收藏、进度和配置保留读取或迁移入口。 |
| **Android 播放** | 沿用当前 libVLC 接入、播放服务和视频输出。目录授权、后台播放及画中画留在 Android 层。 | 可以复用现有 Kotlin 播放控制和服务，通过 Android 插件把状态、指令和画面接到 Flutter 页面。 |
| **Windows 播放** | 用 JNA 调用 libVLC C API，把画面输出到 Windows 原生视频窗口。 | 用 C++ 插件接入 `libvlc.dll`，从 Dart 调用统一播放接口。视频窗口或 Flutter 纹理由插件负责。 |
| **构建与维护** | 以 Gradle 管理共用代码和两端入口。Windows 可打包应用和 Java 运行时。 [Compose 打包说明](https://kotlinlang.org/docs/multiplatform/compose-native-distribution.html) | 共用 Flutter 工程，维护 Dart 代码以及 Android Kotlin、Windows C++ 两端插件。Windows 构建使用 Visual Studio C++ 工具链。 [Flutter Windows 构建环境](https://docs.flutter.dev/platform-integration/windows/setup) |

Room 和 DataStore 已提供 Android 与桌面 JVM 的接入方式，可以在两端使用同一套数据逻辑。Flutter 官方支持为不同平台实现同一个插件接口。现成 `flutter_vlc_player` 面向 Android 和 iOS，表中的 Flutter 路线包含自建的 Windows 接入。 [Room 跨平台文档](https://developer.android.com/kotlin/multiplatform/room) · [DataStore 跨平台文档](https://developer.android.com/kotlin/multiplatform/datastore) · [Flutter 插件文档](https://docs.flutter.dev/packages-and-plugins/developing-packages) · [flutter_vlc_player](https://pub.dev/packages/flutter_vlc_player)

## Windows 视频输出和首轮验收

先让 Windows 版 libVLC 向原生窗口出画，再验证中央播放键能否准确叠加和响应点击。Compose Desktop 的 `SwingPanel` 默认显示在 Compose 内容上方，需要实测视频窗口与控件叠层。Flutter 可以通过插件注册外部纹理，把视频与 Flutter 控件一起合成。若采用 libVLC 3 的内存回调取帧，需实测帧拷贝的性能开销和硬解效果。 [Compose 桌面互操作](https://kotlinlang.org/docs/multiplatform/compose-desktop-swing-interoperability.html) · [Flutter Windows 纹理接口](https://api.flutter.dev/windows-embedder/texture__registrar_8h.html) · [libVLC 3 播放接口](https://videolan.videolan.me/vlc-3.0/group__libvlc__media__player.html)

| 验收项 | 实测内容 |
|---|---|
| **播放与兼容** | 用 MP4、双音轨 MKV、未加密 DVD-Video 和蓝光 ISO 检查出画、发声、进度定位及可用章节。验证切换音轨和加载外挂字幕。 |
| **窗口与控制** | 中央键可暂停和恢复播放。窗口缩放、系统显示缩放、窗口与全屏切换后，按钮位置和点击区域仍对齐画面。 |
| **视频性能** | 用同一台电脑和同一份 4K 样片记录硬解状态、CPU 占用与掉帧，比较实际采用的视频输出方式。 |
| **Windows 打包** | 在测试环境启动 Windows x64 包，从包内加载 libVLC DLL 和插件，打开含中文路径的本地文件。 |

## 选型条件和实施顺序

若决定长期用 Flutter 和 Dart 维护两端界面，可以选 Flutter 路线，并把 Android 页面迁移、Windows 播放插件和原数据的升级验证纳入同一计划。

1. **验证 Windows 播放。** 用现有样片完成上表的播放、控件和性能检查，定下视频窗口与控件的实现方式。
2. **迁入共用页面和逻辑。** 先接目录影音墙、影片详情和 TMDB 设置，再接续播、收藏和完整播放控制。两端使用相同的 TMDB 配置格式，令牌在运行时导入。
3. **回归并交付。** 在 vivo X100 Ultra 用 Android 1.0.5 做覆盖升级对照，检查目录授权、缓存、进度与收藏。首次交付包括 Android APK 和自带运行时及 libVLC 的 Windows x64 测试包。
