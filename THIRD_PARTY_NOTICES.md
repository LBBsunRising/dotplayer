# 第三方许可

dotplayer 自有代码采用 [MIT](LICENSE)。随应用使用的组件、字体、标识和数据按各自条款提供。

| 组件 | 使用范围 | 许可与来源 |
| --- | --- | --- |
| libVLC Android 3.7.8 | Android 播放和 SMB | LGPL 2.1 或更新版本。应用内「关于」提供许可文本。[VideoLAN Android 绑定源码](https://code.videolan.org/videolan/libvlcjni) · [Maven 工件](https://central.sonatype.com/artifact/org.videolan.android/libvlc-all/3.7.8) |
| libVLC Windows 3.0.24 | Windows 播放 | libVLC 核心采用 LGPL。应用支持独立安装的 VLC 和 `DOTPLAYER_VLC_DIR` 指向的兼容 x64 运行库。[VideoLAN 许可](https://www.videolan.org/vlc/libvlc.html) · [3.0.24 源码](https://download.videolan.org/pub/videolan/vlc/3.0.24/vlc-3.0.24.tar.xz) |
| VLC Windows x64 3.0.24 插件 | 配置内置运行库时随包交付 | 官方发行包含 GPL 模块和多种依赖。公开 Windows 工作流使用独立安装的 VLC。二进制与源码证据见下文。[VideoLAN Windows 发行目录](https://download.videolan.org/pub/videolan/vlc/3.0.24/win64/) |
| Inter | 界面字体 | SIL Open Font License 1.1。[Inter 来源](https://github.com/rsms/inter) |
| Material Symbols | 界面符号 | Apache License 2.0。[Google Material Symbols](https://github.com/google/material-design-icons) |
| ISO 639-2 和 IANA 子标签 | 音轨与字幕语言识别 | 语言代码与名称来自下列登记表。打包资源保留 2026-11-30 的本项目别名表。[ISO 639-2](https://www.loc.gov/standards/iso639-2/) · [IANA 语言登记表](https://www.iana.org/assignments/language-subtag-registry) |
| Kotlin、Compose、JNA 及其他构建依赖 | 界面、数据与原生调用 | 版本与模块清单见 [Gradle 目录](dotplayer-kmp/gradle/libs.versions.toml) 和各模块锁文件。桌面随包 Java 运行时保留 `runtime/legal`。 |
| TMDB | 影片和剧集资料 | 本产品使用 TMDB API，未获得 TMDB 认可或认证。应用内显示 TMDB 标识。[TMDB API 使用说明](https://developer.themoviedb.org/docs/faq) |

## Windows 组件核对

清单记录工作区 VLC 3.0.24 x64 运行库的 364 个 DLL、JAR 和插件索引文件，包括 SHA-256、可关联到的源码路径和源码文件头。38 项关联源码出现 GPL 声明，另有项目需要查阅链接依赖或第三方 JAR 自带材料。[组件清单](docs/08-Windows-libVLC-组件清单.csv)

源码文件头用于定位证据。分发内置运行库时，还要根据实际交付的二进制核查依赖许可、完整对应源码和随包声明。上游源码压缩包 SHA-256 为 `e7cab503d1d7d5849b89d2cf0e1ee60d0ef6d012407791b644b9cfc0cc225fdf`，Windows ZIP 的校验值收录在版本目录。 [VideoLAN 分发说明](https://www.videolan.org/legal.html)
