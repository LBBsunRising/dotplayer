# dotplayer

dotplayer 是面向 Windows 和 Android 的影音播放器。应用从本地目录和 SMB 共享整理电影与剧集，可从 TMDB 获取海报、简介、评分、导演和演员信息。两端使用 Kotlin Multiplatform、Compose Multiplatform 和 libVLC。

| Windows 首页 | Android 首页 |
| --- | --- |
| <img src="docs/images/windows-home.png" alt="dotplayer Windows 影音墙首页" width="550"> | <img src="docs/images/android-home.png" alt="dotplayer Android 影音墙首页" width="215"> |

[下载 v1.4.0](https://github.com/LBBsunRising/dotplayer/releases/tag/v1.4.0) · [Windows 首页预览](docs/images/windows-home.png) · [Android 首页预览](docs/images/android-home.png)

## 下载与安装

下表提供已发布的 v1.4.0 下载。主分支的 1.5.0 源码已支持多目录与 SMB 影音库，可按下方说明构建试用包。[变更记录](CHANGELOG.md)

| 平台 | 选择 | 下载 |
| --- | --- | --- |
| Windows x64 | 安装版 | [EXE](https://github.com/LBBsunRising/dotplayer/releases/download/v1.4.0/dotplayer-1.4.0-windows-x64.exe) |
| Windows x64 | 便携版 | [ZIP](https://github.com/LBBsunRising/dotplayer/releases/download/v1.4.0/dotplayer-1.4.0-windows-x64.zip) |
| Android | ARM64 手机和平板 | [ARM64 APK](https://github.com/LBBsunRising/dotplayer/releases/download/v1.4.0/dotplayer-1.4.0-android-arm64.apk) |
| Android | x86_64 模拟器 | [x86_64 APK](https://github.com/LBBsunRising/dotplayer/releases/download/v1.4.0/dotplayer-1.4.0-android-x86_64.apk) |
| Android | 发行方签名和上架 | [未签名 AAB](https://github.com/LBBsunRising/dotplayer/releases/download/v1.4.0/dotplayer-1.4.0-android-unsigned.aab) |

**Windows** 运行 EXE 安装，或完整解压 ZIP 后运行其中的 `dotplayer.exe`。v1.4.0 便携包包含 Java 和 libVLC 运行时，安装器使用未签名构建。可通过发布页的校验文件核对下载内容。

**Android** 需要 Android 7.0（API 24）或更新版本。vivo X100 Ultra 等 ARM64 设备选择 ARM64 APK，打开 APK 并按系统提示授予安装权限。发布页的 APK 使用测试签名。覆盖安装要求与已装应用的签名相同，卸载旧版会清除该应用的数据。

可用 PowerShell 计算下载文件的 SHA-256，与发布页记录比对。 [SHA256SUMS.txt](https://github.com/LBBsunRising/dotplayer/releases/download/v1.4.0/SHA256SUMS.txt)

~~~powershell
Get-FileHash -Algorithm SHA256 -LiteralPath '.\dotplayer-1.4.0-windows-x64.zip'
~~~

## 建立影音库

1. 在 1.5.0 首页点「选择影音库」，选择「添加本地目录」或「添加 SMB 共享」。Windows 可一次选择多个本地目录，Android 可逐个授权。新目录会追加到同一个影音墙。
2. 扫描完成后，可从首页浏览「继续观看」「收藏」「电影」和「剧集」，或在「全部媒体」中查看和搜索。进入影片详情可播放电影或选择具体分集。
3. 增删文件后点「重新扫描」。点击影音墙标题下的目录名称，可继续添加或移除指定目录。

SMB 共享地址可填写 `smb://nas/Media/电影` 或 UNC 路径。使用 NAS 或台式机共享的账号及密码登录，密码由系统加密保存。仍在使用 v1.4.0 时，可按该版说明指定单个目录。[v1.4.0 使用说明](https://github.com/LBBsunRising/dotplayer/blob/v1.4.0/README.md)

文件名可包含片名、年份和 IMDb ID。剧集可用 `S01E02`、`1x02`、`第 2 集`，或按 `Season 01/02.mp4` 组织。以下目录可选为一个影音库。

~~~text
影音库/
├── Inception (2010) [tt1375666].mkv
└── Breaking Bad/
    └── Season 01/
        ├── Breaking Bad.S01E01.mkv
        └── Breaking Bad.S01E02.mkv
~~~

## 配置 TMDB 海报和演职员资料

1. 登录 TMDB，在账户设置的「API」中申请凭据，复制 **API Read Access Token**。 [TMDB 账户设置](https://www.themoviedb.org/settings/api) · [TMDB 应用认证说明](https://developer.themoviedb.org/docs/authentication-application)
2. 在 Android 打开「设置 → TMDB 影片资料」，在 Windows 打开「设置 → 配置 TMDB」。粘贴令牌并保存。也可用该页面的「导入默认配置」选择自己创建的 JSON 文件。
3. 返回影音墙重新扫描。发现匹配错误或同名影片时，打开影片详情，填入 IMDb ID（例如 `tt1375666`）或 IMDb 影片链接，再点「按 IMDb ID 匹配」。

导入用 JSON 包含以下字段，把示例文字替换成自己的令牌。令牌输入框明文显示，1.5.0 中应用保存的令牌由系统加密。将个人配置文件保存在自己的设备上。

~~~json
{"tmdbReadAccessToken": "在这里填写你自己的 TMDB API Read Access Token"}
~~~

Windows 还可在启动前通过环境变量 `DOTPLAYER_TMDB_CONFIG` 指定 JSON 路径，或将其保存为 `%LOCALAPPDATA%\dotplayer\dotplayer-tmdb.local.json`。可在设置中停用联网匹配。本地文件扫描和播放可以离线使用。启用联网匹配时，dotplayer 会把用于搜索的片名、年份或 IMDb ID 提交给 TMDB，并从 TMDB 取得图片和资料。

## 播放与管理

| 任务 | 操作 |
| --- | --- |
| 打开单个文件 | 首页点「打开文件」。支持直接打开常见视频和音频文件 |
| 播放临时队列 | Windows 文件选择器支持一次选择多个文件，应用按队列播放 |
| 继续上次播放 | 在首页「继续观看」点影片或分集，回到已保存的位置 |
| 字幕和音轨 | 在播放选项中切换内嵌字幕或音轨、加载外挂字幕和调整字幕延迟 |
| 选择倍速 | 在播放选项中选择倍速，Windows 也可在设置中调整默认倍速 |
| 播放网络流 | 点「打开网络流」，输入 HTTP(S)、RTSP 或 RTMP 媒体地址 |
| 播放 ISO | 用「打开文件」选择未加密的 DVD-Video 或蓝光 ISO，直接播放视频标题 |

播放键在播放中切换为暂停图标。Windows 可按 `Space` 播放／暂停、`F11` 切换全屏、`Esc` 退出全屏，也可把媒体文件路径作为启动参数。1.5.0 的 Windows 视频输出跟随显示器像素尺寸和缓冲预算。[播放测试结果](docs/09-审核整改与验收.md#windows-视频输出采样)

### 音轨与字幕记忆

在播放选项中手动选择音轨或字幕。重开同一部本地影片时，dotplayer 会恢复已选轨道、字幕开关和字幕延迟，仍可访问的外挂字幕也会重新载入。

新影片首次播放时，dotplayer 分别根据本机已有的音轨和字幕选择匹配语言。同一部片每类只保留最后一次手动选择。完整语言名和标准代码会合并统计，例如 English、eng、en 和 en-US 都归为英语。用匹配的轨道播放，全部偏好都匹配不上时沿用播放器默认。

### 常见问题

- **有文件，影音墙显示为空**。确认选中的是媒体所在目录，并在 Android 的系统选择器中授予访问权限。目录重新挂载或移动后，可重新选择再扫描。
- **只有文件名，没有海报**。检查网络和 TMDB 读取令牌，确认联网匹配已启用。整理文件名中的片名和年份，或在详情中手动指定 IMDb ID。
- **Android 提示无法安装**。确认 APK 架构、Android 版本和已有版本的签名。桌面浏览器或文件管理器发起安装时，系统可能要求为这个来源开启安装权限。
- **Windows 便携版启动失败**。把 ZIP 完整解压到同一目录后运行其中的 EXE，保留同目录的 `app/` 和 `runtime/`。1.5.0 的公开构建使用独立安装的 VLC x64，也可通过环境变量 `DOTPLAYER_VLC_DIR` 指定运行库。
- **ISO 无法播放**。确认镜像包含未加密的 DVD-Video 或蓝光视频内容。

## 源码结构

| 路径 | 用途 |
| --- | --- |
| [dotplayer-kmp/desktopApp/](dotplayer-kmp/desktopApp/) | Windows 入口、文件选择器、影音库和 libVLC 绑定 |
| [dotplayer-kmp/androidApp/](dotplayer-kmp/androidApp/) | Android 构建模块与跨平台界面接入 |
| [dotplayer/app/](dotplayer/app/) | Android 播放器、系统权限、媒体库、数据库结构和资源 |
| [dotplayer-kmp/shared/](dotplayer-kmp/shared/) | Compose 影音墙、详情、界面状态与资源 |
| [dotplayer-kmp/catalog/](dotplayer-kmp/catalog/) | 两端共用的影片命名规则、剧集归组、TMDB 查询与缓存 |
| [design/icons/](design/icons/) | 图标源图 |

## 从源码构建

准备 JDK 21。构建 Android 还需 Android SDK Platform 37.1 与 Build Tools 36.1.0，可在 Android Studio 的 SDK Manager 安装。为终端设置 `JAVA_HOME`，并将 `ANDROID_HOME` 指向 SDK 目录。第一次构建需要下载 Gradle 和项目依赖。

~~~powershell
git clone https://github.com/LBBsunRising/dotplayer.git
Set-Location .\dotplayer\dotplayer-kmp
~~~

### Android

~~~powershell
.\gradlew.bat :androidApp:assembleDebug :androidApp:lintDebug
.\gradlew.bat :androidApp:bundleRelease
~~~

APK 输出在 `androidApp/build/outputs/apk/debug/`，AAB 输出在 `androidApp/build/outputs/bundle/release/`。正式发行时用自己的签名配置签署安装包或 App Bundle。

### Windows x64

1. 安装 VLC x64 或把 `DOTPLAYER_VLC_DIR` 指向包含 `libvlc.dll`、`libvlccore.dll` 与 `plugins/` 的同一套运行库目录。 [VideoLAN Windows x64 发布包](https://download.videolan.org/pub/videolan/vlc/3.0.24/win64/)
2. 在 `dotplayer-kmp/` 下运行以下命令。生成 EXE 安装程序可使用 WiX Toolset 3.x。 [JDK 21 打包说明](https://docs.oracle.com/en/java/javase/21/jpackage/packaging-overview.html)

~~~powershell
.\gradlew.bat :desktopApp:createDistributable '-Pdotplayer.bundleVlc=false'
.\gradlew.bat :desktopApp:packageExe '-Pdotplayer.bundleVlc=false'
~~~

运行 `desktopApp/build/compose/binaries/main/app/dotplayer/dotplayer.exe` 测试桌面应用。安装程序在 `desktopApp/build/compose/binaries/main/exe/`，便携版可将完整的 `app/dotplayer/` 目录压缩成 ZIP。

### 回归测试与试用包

在 `dotplayer-kmp/` 中可运行 `./gradlew.bat :catalog:test :shared:jvmTest :desktopApp:test :androidApp:lintDebug`。在仓库根目录运行 `pwsh -File scripts/package-release.ps1 -Mode Test` 可生成试用包与 SHA-256 清单。打包工具、签名变量和两端的运行说明见 [跨平台工程](dotplayer-kmp/README.md#构建)。

## 第三方组件与资料来源

dotplayer 自有代码采用 MIT，第三方组件使用各自的许可证。[MIT 许可证](LICENSE) · [第三方声明](THIRD_PARTY_NOTICES.md) · [开发文档](docs/README.md) · [安全问题反馈](SECURITY.md)

- Android 使用 VideoLAN libVLC 3.7.8（LGPL 2.1），Windows 使用 VideoLAN libVLC 3.0.24 及其插件。 [Android libVLC 源码](https://code.videolan.org/videolan/libvlcjni) · [Windows VLC 3.0.24 对应源码](https://download.videolan.org/pub/videolan/vlc/3.0.24/vlc-3.0.24.tar.xz)
- 字体和组件的许可文本随应用打包。 [Android 许可文本](dotplayer/app/src/main/assets/licenses/) · [共享资源许可文本](dotplayer-kmp/shared/src/commonMain/composeResources/files/licenses/)
- 应用及预览图中的影片资料和图片来自 TMDB，图片归各自权利人所有。This product uses the TMDB API but is not endorsed or certified by TMDB. [TMDB](https://www.themoviedb.org/)
