# dotplayer 跨平台

Android 与 Windows 共用 Kotlin Multiplatform 和 Compose Multiplatform 的影音墙、影片详情和筛选。Android 延用现有 libVLC 播放服务、系统权限和数据库。Windows 通过 JNA 调用 libVLC。

## 安装

Windows x64 可使用 EXE 安装或解压便携 ZIP。公开的 1.5.0 构建使用独立安装的 VLC x64，默认识别 `%ProgramFiles%\VideoLAN\VLC`。也可把 `DOTPLAYER_VLC_DIR` 指向含 `libvlc.dll`、`libvlccore.dll` 和 `plugins` 的目录。Android 手机选择 ARM64 APK。 [v1.4.0 发布](https://github.com/LBBsunRising/dotplayer/releases/tag/v1.4.0)

## 影音库与播放

在首页点「选择影音库」，或点影音墙标题下的目录名称，打开「管理影音库」。可以追加多个本地目录与 SMB 共享，它们会汇总到同一个影音墙。在管理窗口里点「移除」即可取消指定目录的关联。

- **添加本地目录**　Windows 可在系统对话框中选中多个目录，也可使用已经映射的网络盘。Android 每次授权一个目录，可以重复添加。
- **添加 SMB 共享**　填写 `smb://NAS地址/共享名/子目录` 或 `\\NAS地址\共享名\子目录`。地址指向存放影片的文件夹。需要登录时填写共享服务器的账号和密码，也可使用 `域\账号` 格式。Windows 可使用已连接的系统凭据，Android 可连接允许访客访问的共享。保存的 SMB 密码由平台加密。
- **扫描资料**　影音墙扫描各目录的子目录，按片名、年份或 IMDb ID 匹配 TMDB。剧集根据 `S01E02`、`1x02`、`第 2 集` 或 `Season 01/02.mp4` 等命名归组。详情展示海报、演职员、评分和简介。一个目录暂不可用时，其余可访问目录仍会参加扫描。共享恢复后可点「重新扫描」。

「继续观看」显示当前影音库里有播放进度的影片和分集，点卡片可回到保存的位置。收藏、电影、剧集各自横向浏览。电影和剧集可通过「查看全部」进入完整网格。没有续播记录时，首页可显示片库影片横幅。需要校正资料时可在详情填写 IMDb ID。 [Windows 首页预览](../docs/images/windows-home.png) · [Android 首页预览](../docs/images/android-home.png)

Windows 的文件和目录选择器提供地址栏、搜索和常用位置，各入口独立记忆上次访问的目录。可以一次选中多个媒体文件，按队列播放。 [Windows 系统选择器](https://learn.microsoft.com/en-us/windows/win32/shell/common-file-dialog)

Windows 播放时按空格切换播放／暂停，F11 切换全屏，Esc 返回。也可将媒体文件路径作为启动参数。

初次使用 TMDB 时，可在「设置 → TMDB 影片资料」导入本地配置文件，或直接填写 API Read Access Token。输入框明文显示，应用设置中的令牌由 Android Keystore 或 Windows DPAPI 加密保存。Windows 也可从 `%LOCALAPPDATA%\dotplayer\dotplayer-tmdb.local.json` 读取用户提供的默认配置。旧版令牌在升级后迁入加密设置。

播放页中央使用图标中的半透明三角，播放时切换为暂停双竖条。两端支持续播、历史、收藏、播放列表、音轨、内嵌和外挂字幕、字幕延迟、倍速和网络流。通过「打开文件」可直接播放含视频标题的未加密 DVD-Video 和蓝光 ISO。Windows 输出按显示器像素尺寸与缓冲预算选择大小。视频转换在工作线程中完成。

两端可在设置中开启诊断日志并查阅许可证。Android 可导出日志，Windows 可从「关于 dotplayer」打开数据目录。日志记录事件、数字状态和错误类型。

## 构建

保留同级的 `dotplayer/` 和 `dotplayer-kmp/` 目录。使用 JDK 21、Android SDK 37.1 和 Build Tools 36.1.0，设置 `JAVA_HOME` 和 `ANDROID_HOME`。应用版本从 `gradle.properties` 读取，依赖版本和 Windows VLC ZIP 校验值位于 `gradle/libs.versions.toml`。 [第三方许可](../THIRD_PARTY_NOTICES.md)

执行完整的 Windows 试用打包脚本还需 PowerShell 7、Python 3 与 WiX Toolset 3.x。正式签名使用 Windows SDK 的 SignTool。Windows 运行 VLC 时使用同一套 x64 核心 DLL 和插件。

~~~powershell
.\gradlew.bat :catalog:test :shared:jvmTest :desktopApp:test :androidApp:lintDebug
.\gradlew.bat :androidApp:assembleDebug :androidApp:bundleRelease
.\gradlew.bat :desktopApp:createDistributable '-Pdotplayer.bundleVlc=false'
~~~

| 平台 | Gradle 模块 | 内容 |
| --- | --- | --- |
| Windows | `:desktopApp` | Windows 界面、文件选择、目录扫描、持久化与 libVLC 绑定 |
| Android | `:androidApp` | Compose 影音墙接入、原生播放器、媒体库与持久化 |
| 两端共用 | `:shared` | Compose 影音墙、搜索、详情与界面状态，也包含 Windows 所用的播放页、历史和设置 |
| 两端共用 | `:catalog` | 影片命名、TMDB 资料、缓存与诊断 |

从仓库根目录运行 `pwsh -File scripts/package-release.ps1 -Mode Test` 可构建带测试签名的 Android 包和 Windows 试用包，并校验 APK 签名、ZIP 与 ELF 的 16 KiB 对齐和资产 SHA-256。本机试用需要内置 VLC 时可加 `-BundleVlc`。构建结果位于 `dist/`。

正式发布使用 `Distribution` 模式，Android 通过 `DOTPLAYER_ANDROID_KEYSTORE`、`DOTPLAYER_ANDROID_STORE_PASSWORD`、`DOTPLAYER_ANDROID_KEY_ALIAS`、`DOTPLAYER_ANDROID_KEY_PASSWORD` 注入发行签名。Windows 需要已安装的代码签名证书、`DOTPLAYER_WINDOWS_CERT_THUMBPRINT` 和有效的 `DOTPLAYER_WINDOWS_TIMESTAMP_URL`。同一 Android 包名的覆盖升级需要签名兼容。已安装测试签名版的用户需先确定发行证书和数据迁移方式。

[源码目录索引](../README.md#源码结构) · [开发与验收计划](../docs/04-dotplayer-开发计划.md) · [变更记录](../CHANGELOG.md)
