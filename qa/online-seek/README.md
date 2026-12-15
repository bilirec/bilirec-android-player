# 在线跳转回归测试

在项目根目录用 JDK 17 执行下列命令。将 sample.mp4 指向测试用的原始 H.264 720p60 录像，大小为 33761789 字节。样片不随源码分发。使用其他录像时，按 ffprobe 的 packet.pos 修改每组秒数、前一个视频关键帧偏移和目标时间附近的音频偏移。测试使用片头有 moov、音视频交织且关键帧间距较短的 MP4。

```bash
out=$(mktemp -d)
src=app/src/main/java/io/github/bilirec/localplayer
javac -d "$out" qa/online-seek/*.java "$src"/Replay{MediaGateway,PlaybackIndex,PlaybackBuffer,DecoderInput}.java
java -cp "$out" io.github.bilirec.localplayer.SeekCheck sample.mp4 150 15863732 16253268 300 30846690 31207969 44 4907323 5168804 205 21578236 21747387
```

测试将片头限制在 1500000 字节，模拟旧位置卡住，用本机 HTTP 读取音轨字节，用 ReplayDecoderInput 读取视频字节，分别检验内存和磁盘缓存。MediaDataSource 是 JVM 测试替身，不能放入 Android 应用源码目录。

真机复测时，在普通在线播放中选择软件解码。开播后直接拖到未缓存区，观察画面和进度是否恢复。再模拟源站停顿，检查提示、手动切换和超时切换。恢复播放后再次跳转，确认提示能再次出现。退出后确认没有继续出声。
