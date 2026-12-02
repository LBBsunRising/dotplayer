# dotplayer 开发与验收计划

dotplayer 是基于官方 libVLC 的 Android 与 Windows 播放器。两端采用已确认的 Compose 布局和黑白灰控件，桌面图标使用 `design/icons/` 中用户提供的蓝色 PNG。封面和视频使用原始颜色。Android 包名为 `com.dotplayer.app`，首要真机验证设备是 vivo X100 Ultra。

## 首版范围

- **P0 本地播放**。系统选单文件和从文件管理器打开。本地视频、基础音频、播放控制与手势、内嵌音轨和字幕、外挂字幕、字幕延迟、倍速、旋转及续播。媒体库、授权目录和基础设置一起纳入首版验收。
- **P1 日常使用**。搜索、播放历史、收藏、队列和保存的播放列表、HTTP(S)、HLS、RTSP 和 RTMP 网络流、画中画、后台及锁屏播放、音频焦点、耳机拔出处理和关于页。
- **P2 扩展**。SMB/UPnP 浏览、投屏、Android TV、均衡器和高级 HDR 适配各自评估设备和引擎能力后安排。

首次可交付版本以 P0 结果为准。P1 与 P0 共用播放服务、媒体标识和持久化数据。兼容性与发布工作按实际样本和设备结果结算。

## 构建基线

| 项目 | 选定值 |
|---|---|
| 主工程 | `dotplayer-kmp/`，含 `:shared`、`:androidApp`、`:desktopApp` |
| JDK / Gradle / AGP | JDK 21 / 9.6.0 / 9.4.1 |
| Kotlin / Compose | Kotlin 2.2.10 / Compose Multiplatform 1.12.2 / Android Compose BOM 2026.11.01 |
| Android SDK | compileSdk 37.1，targetSdk 36，minSdk 24 |
| 播放引擎 | Android libVLC 3.7.8，Windows x64 libVLC 3.0.24 |
| 持久化 | Room 2.8.4、KSP 2.3.7、DataStore 1.2.1 |
| 系统会话 | AndroidX Media 1.7.1，MediaSessionCompat |
| 产物 | Android arm64-v8a / x86_64 APK、AAB，Windows x64 安装程序、便携 ZIP |

Compose UI 与 Foundation 的 Android 发布件要求 SDK 37.1。跨平台 Gradle 工程构建 Android 原生源码和 Windows 应用。影音墙位于 `:shared`，影片识别与 TMDB 资料位于 `:catalog`。文件授权、视频输出和系统播放会话由各自平台接入。

## 里程碑

| 阶段 | 实施 | 通过条件 |
|---|---|---|
| M0 工程与品牌 | 固定版本、应用命名、黑白主题、自适应桌面图标、提供导览 | 可构建 APK，手机可启动，主题可切换 |
| M1 播放验证 | 播放服务持有 libVLC 会话，绑定视频输出，读 SAF 媒体和基础控制 | MP4/MKV 实际出画，打开和切片稳定，旋转保持会话，章节与字幕延迟 API 明确 |
| M2 播放页 | 播放控制、手势、字幕和音轨、倍速、画面比例、章节、队列 | 进度拖动、长按倍速、切轨、外挂字幕、快切、锁定和恢复通过 |
| M3 本地媒体 | MediaStore、部分授权、SAF 目录、缩略图、排序和搜索 | 拒绝扫描可打开单文件，目录可浏览，授权收回可恢复 |
| M4 数据与设置 | 续播、历史、收藏、播放列表、主题与设置、许可入口 | 重启保留数据，媒体暂时不可访问时保留用户记录 |
| M5 系统集成 | 播放前台服务、会话通知、画中画、耳机与焦点、网络流 | 按 Home、画中画、锁屏与蓝牙控制按设置生效，可播放点播与直播样本 |
| M6 兼容与交付 | 构建、签名验证、16 KB 对齐、回归、设备分级验证 | 从干净安装走完主流程，交付包和源码对应，测试表能定位剩余风险 |

## 关键实现约束

- 播放服务持有当前 MediaPlayer。新媒体替换会话并清退旧回调，界面绑定当前视频 Surface。画中画期间继续保留视频输出，离开前台续播由后台设置和服务决定。
- 选择文件、扫描媒体库和选择目录各自授权。Android 14 起处理视频部分授权，SAF 存储持久授权。MediaStore 按卷区分 URI，Room 存用户数据，媒体查询按当前授权刷新。权限收回和 SD 卡卸载保留历史与收藏。
- 先配置 Media 后交给播放器。字幕延迟对用户使用毫秒，调用 libVLC 时换算微秒。视频布局由 `VLCVideoLayout` 管理，画中画使用当前视频轨的宽高。进度条跟随引擎报告的可定位状态。软件解码重试限一次，输入或网络错误保留对应提示。
- 用户在可见界面启动播放服务。MediaSession 通知、音频焦点、PiP 和播放状态一起验收。网络流仅从用户填写的地址打开，按协议和主机校验，带凭证的地址不给历史记录。
- 测试基线包括 H.264 MP4、多音轨 MKV、内嵌及外挂字幕、本地音频和网络流。对 arm64/x86_64 原生 ELF 和 APK 分别检查对齐。真实设备额外记录硬解、HDR/10bit、音频焦点和锁屏结果。发行准备包括许可证、对应源码版本与可选履约材料的确认。

## 1.0.0 测试版验收记录

2026-11-30，使用 Android 16.1 x86_64 模拟器验收。以下通过项覆盖首版主流程，真机兼容性作为发布前验收项。

| 阶段 | 已验证 |
|---|---|
| M0 和 M1 | 原生界面启动、内置 H.264 MP4、双音轨 MKV、FLAC、系统选文件、外部文件打开、横竖屏切换 |
| M2 | 音轨切换、内嵌字幕、外挂 SRT、100 ms 字幕偏移、暂停时按章定位和跳过 10 秒、横向拖动、锁定及解锁控件 |
| M3 | 拒绝扫描后仍可选文件，MediaStore 全部和部分视频授权，SAF 目录首次打开和结束进程后重新浏览 |
| M4 | 重启后继续观看，收藏和播放列表持久化，多选加入队列 |
| M5 | Android 画中画、按 Home 后继续播放、系统媒体键暂停、HTTPS MP4 和 HLS 播放 |
| M6 | 调试 APK、R8 APK 与发布 AAB 构建，R8 运行验证，Lint 0 错误，两种 ABI 调试 APK 签名及 16 KB ZIP 和 ELF 段对齐，AAB 原生库限两种 64 位 ABI |

## 1.0.1 ISO 和桌面图标

- 首页文件选择、授权目录和系统文件打开入口识别 `.iso`。libVLC 通过文件描述符读取镜像，使用 DVD 或蓝光解复用模块，直接进入引擎选中的视频标题。
- Android 16.1 模拟器实播了自制的未加密 DVD-Video 与蓝光 ISO。DVD 样本显示 22 秒并跳到 9 秒章节。蓝光样本显示 3 分 9 秒。两者均实际出画，普通数据 ISO 显示播放错误。光盘交互菜单待扩展，加密镜像和 vivo 真机待验证。
- 桌面图标采用 `design/icons/media_player_icon_outer_background_removed.png`。原图作为彩色自适应图标，系统主题图标和通知使用单色播放符号。

## 1.0.2 影音墙和播放控件

- 首页提供六部经典影片的封面墙，展示片名、年份及评分，点击可查看片长、类型、评分人数和来源。使用 IMDb 官方 `title.basics` 和 `title.ratings` 的 2026-11-29 数据，声明位于「IMDb 数据」。封面是 Wikimedia Commons 片方海报或剧照。 [IMDb 数据说明](https://developer.imdb.com/non-commercial-datasets/) · [IMDb 非商业使用条款](https://help.imdb.com/article/imdb/general-information/can-i-use-imdb-data-in-my-software/G5JTRESSHJBBHTGX)
- 播放画面中央使用单一播放／暂停键。播放图案裁取桌面图标中的三角原画，播放状态显示暂停双竖条。图标不透明度为 83%。
- Android 16.1 模拟器验证六张封面和影片详情、IMDb 数据声明、横竖屏下用同一个中央键暂停及继续播放。两种 ABI 的调试包通过签名和 16 KB 静态对齐检查。

## 1.0.3 本地目录影音墙

- 首页保存一个由用户授权的影音库目录，递归读取可播放的本地视频。从文件名和目录提取片名、年份、IMDb ID、季和集数。支持 `S01E02`、`1x02`、`第 2 集` 和 `Season 01/02.mp4` 等命名。电影详情可直接播放，剧集详情可按季和集数点播。
- 通过 OMDb HTTPS 查询海报及影片资料，支持按 IMDb ID 手动校正。资料及海报缓存在设备中，设置支持替换和恢复测试包的默认密钥。 [OMDb API](https://www.omdbapi.com/)
- Android 16.1 模拟器通过系统选目录，对合成视频样本按片名、年份及 IMDb ID 查询真实资料，加载三张海报，显示电影和剧集的演职员信息，并播放指定本地分集。
- 2026-12-01 回归验证断网重启后可恢复目录和已缓存资料，电影详情首屏可启动本地播放。vivo X100 Ultra 真机兼容性待验证。

## 1.0.4 TMDB 影片资料

- 影音墙默认向 TMDB 请求简体中文资料。查询使用原名、译名、别名、年份及 IMDb ID。详情展示海报、评分及演职员，剧集按本地季集编号查对应分集的片名和导演。保留 IMDb 跳转和手动匹配。 [TMDB 检索说明](https://developer.themoviedb.org/docs/finding-data) · [季度详情接口](https://developer.themoviedb.org/reference/tv-season-details)
- TMDB 凭据通过设置导入个人 JSON 配置或手动填写，只读令牌保存在应用的私有设置中。沿用已授权目录和手动 IMDb 匹配记录，升级时可继续离线浏览之前已缓存的资料。 [TMDB 认证说明](https://developer.themoviedb.org/docs/authentication-application)
- 2026-12-01 在 Android 16.1 模拟器验证 1.0.3 覆盖升级、导入和恢复默认配置、中文别名匹配、三个在线海报、分集导演和本地选集播放，以及断网重启后的缓存恢复。

## 1.1.0 跨平台测试版验收

2026-12-01，使用 Windows 10 x64 和 Android 16.1 x86_64 模拟器验证。两端共用影音墙、影片和剧集详情、搜索以及 TMDB 匹配。Android 沿用 Room、DataStore、libVLC 播放服务和系统授权，Windows 的设置、续播和播放列表保存在当前用户的应用数据目录。

| 验收项 | 测试结果 |
|---|---|
| Windows 安装程序与便携包 | 生成 x64 安装程序，从便携 ZIP 解压后成功启动应用和 libVLC |
| Windows 影音墙 | 使用真实 TMDB 请求按中文别名、IMDb ID 和剧集名匹配，下载三个海报，核对原名、片长和演职员字段 |
| Windows 播放 | MKV 实际出画，切换两条音轨、内嵌及外挂字幕、250 ms 字幕延迟、音量、倍速、暂停、进度定位和续播。FLAC 播放、队列自动推进、历史收藏和播放列表跨重启验证通过 |
| Windows 网络流 | 从本地 HTTP 服务播放 MP4 和 HLS，两者实际出画且时间推进 |
| Android 覆盖升级 | 同签名从 1.0.5 升级，断网重启后仍可打开原授权目录和已缓存的影片资料。核对电影演职员、剧集分集和本地选集播放。中央键能切换播放暂停，TMDB 令牌字段采用明文输入 |
| 光盘镜像 | Windows 和 Android 实播未加密 DVD-Video 与蓝光 ISO。Windows DVD 样本支持切换章节，Android 普通数据 ISO 显示对应错误 |
| Android 构建 | R8 APK、AAB 及 Lint 通过。arm64-v8a 和 x86_64 APK 签名一致，ZIP 与原生 ELF 段通过 16 KB 静态对齐验证 |

测试包和启动方法见 [跨平台工程](../dotplayer-kmp/README.md)。首版 Windows 通过 Compose 显示最高 1920 × 1080 的视频帧。Windows HDR、RTSP／RTMP 实流和光盘菜单需做设备验收。

## 1.1.1 Windows 文件选择器

打开媒体、选择影音库、添加外挂字幕和导入 TMDB 配置使用 Windows 系统文件选择器。Windows 10 实测取消后返回影音墙、一次选择两个中文文件名的视频并按队列播放，以及选中目录后更新影音库。 [Windows 系统选择器](https://learn.microsoft.com/en-us/windows/win32/shell/common-file-dialog)

## 1.2.0 首页改版

Android 与 Windows 共用新版影音墙。首屏使用片库中的影片横幅，提供直接播放和详情入口。海报网格按页面宽度调整，尚无可用海报的列表以紧凑文件卡片呈现。搜索和分类筛选直接显示匹配结果。扩展了 TMDB 横幅缓存，已有海报缓存可继续用于影片预览。

## 1.3.0 续播和横向片库

参考 Infuse 首页的续播优先与分类浏览结构，采用 dotplayer 的黑白版式和本地片库资料。「继续观看」匹配当前目录中的播放进度，同一剧集优先使用最近有进度的一集。片库按电影、剧集、收藏和音频显示横向列表，电影、剧集和音频可展开为完整网格。 [Firecore 官方界面](https://firecore.com/infuse) · [Firecore 首页列表说明](https://support.firecore.com/hc/en-us/articles/360003184653-Managing-Favorites-Lists)

Android 读取已有播放记录。Windows 后续保存总时长以显示进度条，较早只保存时间点的记录会显示已观看时长。两种记录都可用于续播。

## 1.4.0 轨道记忆

每部影片保存所选音轨、字幕、外挂字幕和字幕延迟。新影片根据已选择过的语言匹配轨道，次数相同按最近选择排序。语言索引支持 ISO 639 和 IANA 子标签。两端发布产物见 [v1.4.0](https://github.com/LBBsunRising/dotplayer/releases/tag/v1.4.0)。

## 1.5.0 多目录和审核整改

Windows 和 Android 使用同一个影音库管理界面，可组合本地目录与 SMB 共享。验收覆盖旧设置迁移、重叠目录、剧集跨目录归组、共享掉线、重启恢复和从共享点播。Android 还需在 vivo X100 Ultra 上完成真机验收。

项目采用 MIT。公开的 Windows 构建调用独立安装的 VLC。Windows 视频从回调取得像素后在工作线程转换，分辨率按屏幕和缓冲预算选择。两端续播等待播放时钟推进。Windows 和 Android 分别使用 DPAPI 与 Keystore 迁移旧 TMDB 凭据，Android 将影片轨道偏好迁入 Room。

构建项目包含回归测试、签名和 16 KiB 原生库校验、包哈希与正式发行配置。许可证、版本签名、性能测量和设备结果按实际工件记录。[第三方许可](../THIRD_PARTY_NOTICES.md) · [变更记录](../CHANGELOG.md)

## 发布前验收

- 在 vivo X100 Ultra 安装 ARM64 包，记录 OriginOS 版本和主流程结果。使用 HEVC 10-bit 及 HDR 素材检查硬解和输出，用实际耳机、蓝牙和锁屏场景检查音频焦点和后台策略。
- 追加 16 KB 页大小运行验证、RTSP/RTMP 实流、HLS 直播、授权收回及恢复、静音中断、字幕 ASS 和长时播放回归。当前模拟器页大小为 4 KB。
- 使用正式签名验证 Android 覆盖升级、Windows 安装和资产 SHA-256。提交商店时选用发行方签名的 AAB。
