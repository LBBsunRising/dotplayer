# dotplayer Android 原生源码与影片资料逻辑

- Android 的播放服务、文件授权、媒体库和持久化由 [androidApp](../dotplayer-kmp/androidApp/) 编译使用。 [Android 原生代码](app/src/main/java/com/dotplayer/app/) · [资源和构建配置](app/)
- Android 和 Windows 共用影片识别、剧集归组和 TMDB 查询逻辑。 [影片资料模块](../dotplayer-kmp/catalog/)

构建、安装和升级均使用跨平台工程。 [构建说明和发布文件](../dotplayer-kmp/README.md)

`dotplayer-tmdb.local.json` 存放个人 TMDB 配置，可从应用设置导入。开源许可证随应用资源打包。
