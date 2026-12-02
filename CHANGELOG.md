# 变更记录

## 1.5.0（待发布）

- Windows 和 Android 支持混合添加多个本地目录与 SMB 共享。旧版单目录设置可直接迁移。
- 两端等播放时钟推进后再执行续播，Windows 视频帧由独立工作线程转换，输出跟随显示器分辨率。
- Android 轨道偏好逐条存入 Room，Windows 播放进度单独写入。TMDB 令牌由平台加密保存。
- 新增本地诊断日志、第三方许可证入口、海报缓存上限和回归测试。
- 版本和依赖集中配置。构建流程校验 APK 签名、原生库 16 KiB 对齐与交付资产 SHA-256。
- dotplayer 自有代码采用 MIT。公开 Windows 构建调用独立安装的 VLC。

## 1.4.0

- 按影片记忆音轨、字幕、外挂字幕和字幕延迟。
- 根据播放习惯匹配新影片的音轨和字幕语言，支持 ISO 639 与 IANA 语言别名。
- 提供 Windows x64 与 Android 64 位构建。[v1.4.0 发布](https://github.com/LBBsunRising/dotplayer/releases/tag/v1.4.0)
