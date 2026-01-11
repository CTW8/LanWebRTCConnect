# WebRTC 局域网音视频通话应用

一个功能完整的 Android WebRTC 局域网视频通话应用，支持设备自动发现、点对点音视频通话、实时通话质量监控等功能。

## 功能特性

### 核心功能
- ✅ **设备自动发现** - 通过组播自动发现局域网内的其他设备
- ✅ **音视频通话** - 支持高清视频和音频通话
- ✅ **一键拨打** - 点击设备列表中的设备即可发起通话
- ✅ **正常挂断** - 支持主动挂断和接收挂断信号

### 高级功能
- 📊 **通话质量监控** - 实时显示视频比特率、分辨率、帧率、延迟、丢包率等
- 📱 **摄像头切换** - 支持前后摄像头切换
- 🔇 **麦克风控制** - 支持静音/取消静音
- 🔊 **扬声器控制** - 支持扬声器/听筒切换
- 🌐 **网络状态监控** - 自动检测 WiFi 断连并结束通话
- 🔋 **电源管理** - 通话期间保持屏幕常亮和 CPU 唤醒
- ⏱️ **连接超时检测** - 15秒超时自动结束呼叫
- 🎨 **现代化UI** - Material Design 风格，流畅的用户体验

## 技术架构

### 核心组件

#### 1. 设备发现 (PeerDiscoveryManager)
- 使用组播协议 (239.255.255.250:19006) 进行设备发现
- 支持 DISCOVER、HELLO、BYE 消息类型
- 自动维护在线设备列表，2秒心跳间隔
- 6秒超时自动移除离线设备

#### 2. 信令通道 (MulticastSignalingClient)
- 基于 UDP 组播的信令传输
- 支持 offer、answer、candidate、bye 消息
- 携带发送者设备名称，优化用户体验

#### 3. WebRTC 客户端 (RtcClient)
- 完整的 WebRTC 连接管理
- 支持 VP8/H264 视频编解码
- Opus 音频编解码
- 局域网优化配置（仅使用 host 类型 ICE 候选）
- 自动媒体流管理

#### 4. 网络监控 (NetworkMonitor)
- 实时监控 WiFi 连接状态
- 网络质量评估（优秀/良好/一般/较差）
- WiFi 信号强度检测

#### 5. 音频管理 (CallAudioManager)
- 音频焦点管理
- 扬声器/听筒切换
- 通话模式音频路由
- 麦克风静音控制

#### 6. 统计收集 (CallStatsCollector)
- 每2秒收集一次 WebRTC 统计数据
- 监控视频比特率、分辨率、帧率
- 计算丢包率、RTT、抖动
- 自动评估连接质量

### 数据流

```
[设备A]                                    [设备B]
   │                                          │
   ├─ 发送 DISCOVER ──────────────────────────┤
   │                                          │
   ├────────────────────────── HELLO 响应 ────┤
   │                                          │
   ├─ 点击设备B，发送 OFFER ──────────────────┤
   │                                          │
   ├────────────────────────── ANSWER ────────┤
   │                                          │
   ├─ ICE Candidate ←────────────────────────┤
   │                                          │
   ├────────────────────→ ICE Candidate ──────┤
   │                                          │
   │◄═══════ WebRTC P2P 音视频流 ═══════════►│
   │                                          │
   ├─ 挂断，发送 BYE ─────────────────────────┤
   │                                          │
```

## 项目结构

```
app/src/main/java/com/crazyworks/webrtctest/
├── MainActivity.kt              # 主Activity，UI控制
├── RtcClient.kt                 # WebRTC客户端
├── MulticastSignalingClient.kt  # 组播信令客户端
├── PeerDiscoveryManager.kt      # 设备发现管理器
├── PeerAdapter.kt               # 设备列表适配器
├── NetworkMonitor.kt            # 网络状态监控
├── CallAudioManager.kt          # 音频管理器
└── CallStatsCollector.kt        # 统计信息收集器

app/src/main/res/
├── layout/
│   ├── activity_main.xml        # 主界面布局
│   └── item_peer.xml            # 设备列表项布局
└── values/
    ├── strings.xml
    ├── colors.xml
    └── themes.xml
```

## 使用说明

### 环境要求
- Android 7.0 (API 24) 或更高版本
- 两台或多台设备连接到同一 WiFi 网络
- 路由器未开启 AP 隔离功能

### 安装步骤

1. **克隆项目**
   ```bash
   git clone <repository-url>
   cd webrtctest
   ```

2. **打开项目**
   - 使用 Android Studio 打开项目
   - 等待 Gradle 同步完成

3. **构建并安装**
   ```bash
   ./gradlew assembleDebug
   adb install app/build/outputs/apk/debug/app-debug.apk
   ```

   或在 Android Studio 中直接运行

### 使用流程

1. **启动应用**
   - 首次启动会请求摄像头和麦克风权限
   - 授予权限后进入设备发现界面

2. **发现设备**
   - 应用自动搜索局域网内的其他设备
   - 发现的设备会显示在列表中
   - 显示设备名称、IP地址和支持的功能

3. **发起通话**
   - 点击列表中的设备
   - 等待对方响应（最多15秒）
   - 连接成功后开始视频通话

4. **通话中**
   - 查看实时通话质量统计
   - 使用底部控制面板：
     - 🎤 麦克风开关
     - 🔊 扬声器开关
     - 📷 切换摄像头
     - ☎️ 挂断通话

5. **结束通话**
   - 点击"Hang Up"按钮
   - 或等待对方挂断
   - 自动返回设备列表界面

## 配置说明

### 组播配置
```kotlin
// PeerDiscoveryManager.kt
MULTICAST_ADDRESS = "239.255.255.250"
MULTICAST_PORT = 19006
HEARTBEAT_INTERVAL_MS = 2000L     // 心跳间隔
PEER_TIMEOUT_MS = 6000L           // 超时判定
```

### WebRTC 配置
```kotlin
// RtcClient.kt
// 局域网直连，不需要 STUN/TURN 服务器
rtcConfig = PeerConnection.RTCConfiguration(emptyList())
sdpSemantics = PeerConnection.SdpSemantics.PLAN_B
iceTransportsType = PeerConnection.IceTransportsType.ALL
```

### 视频参数
```kotlin
// 默认视频参数
分辨率: 1280x720
帧率: 30fps
比特率: 最高 2Mbps (局域网优化)
```

## 故障排除

### 问题：搜索不到其他设备

**可能原因及解决方案：**

1. **不在同一WiFi网络**
   - 确保所有设备连接到同一个WiFi网络
   - 检查WiFi网络名称（SSID）

2. **路由器开启了AP隔离**
   - 进入路由器设置
   - 关闭 AP隔离/客户端隔离 功能

3. **防火墙阻止组播**
   - 检查设备防火墙设置
   - 允许应用访问网络

4. **权限未授予**
   - 检查应用权限
   - 重新授予网络相关权限

### 问题：连接超时

**可能原因及解决方案：**

1. **对方应用未运行**
   - 确保对方设备应用正在前台运行
   - 重新启动应用

2. **网络延迟过高**
   - 检查WiFi信号强度
   - 靠近路由器重试

3. **防火墙阻止UDP**
   - 检查防火墙设置
   - 允许UDP通信

### 问题：视频卡顿或质量差

**可能原因及解决方案：**

1. **WiFi信号弱**
   - 靠近路由器
   - 减少障碍物

2. **网络拥堵**
   - 断开其他设备
   - 关闭占用带宽的应用

3. **设备性能不足**
   - 关闭其他应用释放资源
   - 降低视频分辨率（需修改代码）

### 问题：没有声音

**可能原因及解决方案：**

1. **麦克风被静音**
   - 检查麦克风开关状态
   - 点击"Mic On"按钮

2. **扬声器音量为0**
   - 调高设备音量
   - 检查扬声器开关

3. **音频权限未授予**
   - 检查录音权限
   - 重新授予权限

## 调试技巧

### 启用详细日志
应用已包含详细的日志输出，使用以下命令查看：

```bash
# 查看所有日志
adb logcat | grep -E "MainActivity|RtcClient|PeerDiscovery|NetworkMonitor"

# 仅查看错误
adb logcat | grep -E "MainActivity|RtcClient" | grep -E "ERROR|WARN"

# 查看 WebRTC 日志
adb logcat | grep WebRTC
```

### 查看网络统计
```bash
# 查看通话质量统计
adb logcat | grep CallStatsCollector

# 查看网络状态
adb logcat | grep NetworkMonitor
```

### 测试组播
使用项目提供的测试脚本：

```bash
# 验证组播功能
./verify_multicast.sh

# 测试简单组播
./test_multicast_simple.sh
```

## 性能优化建议

### 局域网优化
- ✅ 仅使用 host 类型 ICE 候选（已实现）
- ✅ 提高视频比特率上限到 2Mbps（已实现）
- ✅ H264 编解码器优先（已实现）

### 电池优化
- ✅ 通话时使用 PARTIAL_WAKE_LOCK（已实现）
- ✅ 结束通话后释放唤醒锁（已实现）

### 内存优化
- ✅ 正确释放 WebRTC 资源（已实现）
- ✅ 及时停止媒体采集（已实现）

## 开发计划

### 已实现 ✅
- [x] 基础音视频通话
- [x] 设备自动发现
- [x] 通话质量监控
- [x] 网络状态监控
- [x] 音频管理
- [x] 电源管理
- [x] 连接超时检测

### 计划中 🚧
- [ ] 支持群组通话
- [ ] 通话录制功能
- [ ] 屏幕共享
- [ ] 文字聊天
- [ ] 文件传输
- [ ] 通话历史记录
- [ ] 设置界面（视频质量、网络优先级等）
- [ ] 暗黑模式
- [ ] 横屏模式支持

## 技术细节

### ICE 候选过滤
```kotlin
// 仅使用本地 IP 地址，忽略 STUN 映射地址
if (candidateSdp.contains("typ host")) {
    signalingMessenger?.sendIceCandidate(candidate)
} else {
    // 忽略 srflx 和 relay 候选
}
```

### SDP 优化
```kotlin
// 提高带宽限制
optimized = optimized.replace("b=AS:30", "b=AS:2000")

// H264 编解码器优先
// 将 H264 payload 移到编解码器列表第一位
```

### 统计数据收集
```kotlin
// 每2秒收集一次统计
executor.scheduleAtFixedRate({
    collectStats()
}, 2, 2, TimeUnit.SECONDS)
```

## 许可证

本项目仅供学习和研究使用。

## 联系方式

如有问题或建议，请提交 Issue 或 Pull Request。

---

**最后更新**: 2025-11-22
**版本**: 1.0.0

