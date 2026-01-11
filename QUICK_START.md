# 快速开始指南

## 5分钟上手 WebRTC 局域网视频通话

### 准备工作

**所需设备：**
- 2台或更多 Android 设备（Android 7.0+）
- 同一个 WiFi 网络
- 电脑（用于编译和安装）

**所需软件：**
- Android Studio (推荐最新版本)
- JDK 11 或更高版本
- adb 工具（Android Studio 自带）

### 第一步：编译APK

```bash
# 克隆或打开项目
cd /path/to/webrtctest

# 编译 Debug 版本
./gradlew assembleDebug

# APK 位置：
# app/build/outputs/apk/debug/app-debug.apk
```

### 第二步：安装到设备

#### 方法一：使用 Android Studio
1. 连接设备到电脑
2. 在 Android Studio 中点击"Run"按钮
3. 选择目标设备
4. 等待安装完成

#### 方法二：使用 adb 命令
```bash
# 连接第一台设备
adb install app/build/outputs/apk/debug/app-debug.apk

# 如果有多台设备连接
adb -s <device-id> install app/build/outputs/apk/debug/app-debug.apk

# 查看已连接设备
adb devices
```

### 第三步：启动应用

1. **在两台设备上启动应用**
   - 打开应用后会请求权限
   - **重要**: 必须授予摄像头和麦克风权限

2. **等待设备发现**
   - 应用会自动搜索局域网内的其他设备
   - 通常2-3秒内可以发现
   - 设备列表会显示设备名称和 IP 地址

3. **发起通话**
   - 在任意一台设备上点击对方设备
   - 等待连接建立（通常5-10秒）
   - 成功连接后会显示双方视频

4. **通话控制**
   - 🎤 Mic On/Off - 静音/取消静音
   - 🔊 Speaker On/Off - 扬声器/听筒切换
   - 📷 Switch Camera - 前后摄像头切换
   - ☎️ Hang Up - 挂断通话

### 常见问题快速解决

#### 问题1：搜索不到对方设备

**解决方案：**
```bash
# 1. 确认在同一WiFi
设置 -> WiFi -> 检查网络名称

# 2. 重启应用
强制停止应用 -> 重新启动

# 3. 检查路由器设置
进入路由器管理页面 -> 关闭"AP隔离"

# 4. 清除应用数据后重试
设置 -> 应用 -> WebRTCTest -> 存储 -> 清除数据
```

#### 问题2：连接超时

**解决方案：**
```bash
# 1. 确保对方应用在前台运行
切换到对方设备确认应用正在运行

# 2. 检查WiFi信号
靠近路由器重试

# 3. 查看日志
adb logcat | grep -E "MainActivity|RtcClient"
```

#### 问题3：视频卡顿

**解决方案：**
```bash
# 1. 检查网络质量
应用会显示实时质量指标

# 2. 减少其他网络使用
关闭其他占用带宽的应用

# 3. 靠近路由器
确保WiFi信号强度充足
```

### 高级配置

#### 修改视频分辨率

编辑 `RtcClient.kt`:
```kotlin
// 找到这一行（约第179行）
capturer.startCapture(1280, 720, 30)

// 修改为：
capturer.startCapture(640, 480, 30)  // 降低分辨率
// 或
capturer.startCapture(1920, 1080, 30)  // 提高分辨率（需要更好的网络）
```

#### 修改心跳间隔

编辑 `PeerDiscoveryManager.kt`:
```kotlin
// 找到这些常量（约第55-57行）
private const val HEARTBEAT_INTERVAL_MS = 2000L     // 心跳间隔
private const val PEER_TIMEOUT_MS = 6000L           // 超时判定

// 根据需要调整
```

#### 启用详细日志

设备上查看实时日志：
```bash
# 完整日志
adb logcat | grep -E "MainActivity|RtcClient|PeerDiscovery"

# 仅错误和警告
adb logcat *:E | grep webrtc

# 保存到文件
adb logcat > webrtc_log.txt
```

### 测试清单

完成这个清单确保一切正常：

- [ ] 两台设备都能看到摄像头预览
- [ ] 设备列表中能看到对方设备
- [ ] 点击对方设备后能建立连接
- [ ] 能看到对方的视频
- [ ] 能听到对方的声音
- [ ] 麦克风开关正常工作
- [ ] 扬声器开关正常工作
- [ ] 摄像头切换正常工作
- [ ] 挂断后能返回设备列表
- [ ] 能重新建立连接

### 性能基准

**正常指标：**
- 设备发现时间: < 3秒
- 连接建立时间: 5-10秒
- 视频延迟: < 100ms
- 丢包率: < 1%
- 视频比特率: 500-2000 kbps
- 音频比特率: 30-60 kbps

**优秀指标（理想环境）：**
- 设备发现时间: < 2秒
- 连接建立时间: < 5秒
- 视频延迟: < 50ms
- 丢包率: < 0.5%
- 视频比特率: 1500-2000 kbps

### 下一步

恭喜！你已经成功运行 WebRTC 局域网视频通话应用。

**继续探索：**
1. 查看 [README.md](README.md) 了解完整功能
2. 查看 [CHANGELOG.md](CHANGELOG.md) 了解最新更新
3. 研究源代码，理解 WebRTC 工作原理
4. 尝试添加新功能（屏幕共享、录制等）
5. 优化性能和用户体验

**需要帮助？**
- 查看代码注释
- 使用 adb logcat 查看日志
- 参考 README.md 的"故障排除"章节

---

**祝你使用愉快！** 🎉

