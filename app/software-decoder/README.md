# 视频软件解码

Android WebView 和 Android 系统解码无法输出画面时，应用可调用 `ReplaySoftwareVideo` 和 JNI 桥 `replay_software_video.c`。该模块使用 FFmpeg 8.1.3 和 dav1d 1.5.5。Java 层持有用户选择的文件描述符或录播站的读取权限，Android 系统提供音频播放，WebView 显示控件和叠层。系统已经能显示同一段录像时，软件视频解码库不会加载。

软解输出优先通过 `replay_gpu.inc` 将解码后的 Y、U、V 平面交给 OpenGL ES 2.0。10 位平面的每个采样保留两个字节，PQ 和 HLG 使用三维颜色查找表转换为 SDR。窗口重建时重新绑定 EGL，GPU 输出不可用时改用 CPU 色彩转换。CPU 转色按实际视频显示宽度输出，最大为原画面宽度和 1280 像素中的较小值；旋转或进入全屏后会重新计算。编码视频仍需按原始分辨率解码，缩小转色尺寸只节省缩放和绘制的工作。

FFmpeg 提供 H.264、HEVC、VP8 和 VP9 解码器，AV1 通过 libdav1d 解码。`ReplayVideoPackets` 在读本地文件时优先使用 FFmpeg 的 MOV/MP4 或 Matroska/WebM 解封装器，避免软解视频和系统音频争用同一个平台提取器服务。遇到该解封装器不支持的文件，会改用 Android MediaExtractor。在线播放优先使用平台提取器，如视频轨道不可识别，再通过 Java MediaDataSource 为 FFmpeg 提供同一来源的字节。本机输入支持文件描述符的偏移和长度。在线输入使用最多 256 KiB 的读取窗口，并核对服务器返回的字节范围。

音频带动播放时间轴。`ReplaySoftwareVideo` 根据实际解码延迟决定何时放弃迟到的绘制。严重落后时，另一个读取游标查找当前位置之前、比正在解码的画面更新的关键帧。有可用关键帧时才切换游标并刷新视频解码器。在足够内存且有八个或以上可用处理核心的设备上，1080p 及以下素材最多使用六个解码线程。设备为低内存、核心较少或源分辨率更高时，最多使用四个线程。

## 从源码重建

构建工具包括 Meson、Ninja、pkg-config、GNU make 及 Android NDK。将这些工具加入 PATH。Windows 可从 MSYS2 调用脚本。

APK 的常规 Windows 构建可直接使用 `app/software-libs/` 中的预编译库。修改 JNI 或 FFmpeg 配置后，可在已经安装 Android NDK r27d、GNU make 和 bash 的 Linux、macOS 或 Windows MSYS2 环境运行以下命令。x86 目标构建建议同时安装 NASM。

```sh
cd app/software-decoder
export ANDROID_NDK_HOME=/path/to/android-ndk-r27d
export ANDROID_LIB_OUTPUT="$PWD/../software-libs"
bash build-android.sh
```

默认构建 `armeabi-v7a`、`arm64-v8a`、`x86_64` 和 `x86`，目标 API 24。需要只重建单个目标时将 ABI 传给脚本，例如 `bash build-android.sh arm64-v8a`。脚本列出 FFmpeg 配置选项、ELF 依赖和 16 KiB 页对齐参数。随后回到工程根执行 `build-release.ps1`。

`libreplayffmpeg.so` 是 FFmpeg 的独立共享库。Android JNI 层 `libreplaysoftvideo.so` 动态链接到它。没有启用 FFmpeg 的 GPL 或 nonfree 配置。替换或修改 FFmpeg 时，可使用本目录的源档和构建脚本重新生成共享库，重新签名测试包并在独立设备安装。

## 对应源代码与许可

- `ffmpeg-8.1.3.tar.xz` 是未经修改的完整 FFmpeg 上游源码。其 SHA-256 为 `7138d28c96d9d3e3af4ee3d8cad72741f8ffb40da90c1112235dea3ecd3178a3`。[FFmpeg 源档](https://ffmpeg.org/releases/ffmpeg-8.1.3.tar.xz)
- FFmpeg 在本构建中按 LGPL 2.1 或以后版本许可。许可正文为同目录的 `COPYING.LGPLv2.1`。[FFmpeg 许可说明](https://ffmpeg.org/legal.html)

- AV1 解码使用 dav1d，采用 BSD 两条款许可。对应源档为 `dav1d-1.5.5.tar.xz`，SHA-256 为 `ca96b1d0ba3f01f55de7231d775892b64994ba061aaeeaaa4f662a390b3abf9e`。附带许可见 `dav1d-COPYING.txt`。[VideoLAN 发布目录](https://downloads.videolan.org/pub/videolan/dav1d/1.5.5/)

## 本地录像转封装

`libreplayremux.so` 使用同一份 FFmpeg 8.1.3 源档和 LGPL 2.1 或以后版本许可。Android 将用户所选文件或已下载录像的文件描述符交给 `replay_remux.c`。组件读取 MPEG-TS、分片 MP4 或增强 FLV 的音视频包，按原解码和显示时间写入带索引的本机 MP4。源码归档、许可证和 NDK 环境与上文一致。需要重新构建时，在本目录设置 `ANDROID_NDK_HOME` 并运行 `bash build-remux.sh`。默认生成四种 ABI，输出位于 `../software-libs`。只构建 ARM 版可运行 `bash build-remux.sh arm64-v8a armeabi-v7a`。

压制的内置解码路径通过 `ReplayExportDecoder` 读取原始帧及时间戳，直接接到叠层合成与 AVC 编码器。AV1 使用 dav1d，GPU 合成调用 `nativeRenderExport`，YUV 缓冲区合成调用 `nativeCopyI420`。修改这些 JNI 入口后要重编 `libreplaysoftvideo.so`，修改容器读取逻辑则要重编 `libreplayremux.so`。
