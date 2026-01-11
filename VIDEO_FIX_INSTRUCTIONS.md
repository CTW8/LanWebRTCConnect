# 视频显示问题修复说明

## 问题描述
连接后双方看不到对方画面

## 根本原因
SurfaceViewRenderer 在 `visibility="gone"` 状态下初始化会导致渲染失败。具体问题：
1. 在 `initializeWebRTC()` 中调用 `bindRenderers()` 时，视图处于 GONE 状态
2. SurfaceViewRenderer 的 `init()` 方法需要视图可见才能正确初始化 EGL surface
3. 后续即使将视图设置为 VISIBLE，渲染器已经初始化失败

## 修复方案

### 1. 在初始化时先设置视图可见
**文件**: `MainActivity.kt` - `initializeWebRTC()`

```kotlin
// 先让视图可见再绑定渲染器，否则 SurfaceViewRenderer 初始化可能失败
binding.localVideoView.visibility = View.VISIBLE
binding.remoteVideoView.visibility = View.VISIBLE
rtcClient.bindRenderers(binding.localVideoView, binding.remoteVideoView)
```

### 2. 使用 INVISIBLE 而不是 GONE
**文件**: `MainActivity.kt` - `showDeviceListUI()`

```kotlin
// 保持视频视图可见但隐藏在后面，这样渲染器保持活动状态
binding.remoteVideoView.visibility = View.INVISIBLE
binding.localVideoView.visibility = View.INVISIBLE
```

区别：
- `GONE`: 视图完全从布局中移除，不占用空间，Surface 会被销毁
- `INVISIBLE`: 视图不可见但仍占用空间，Surface 保持活动状态

### 3. 添加强制刷新
**文件**: `RtcClient.kt` - `onAddStream()`

```kotlin
remoteRenderer?.let { renderer ->
    remoteVideoTrack.addSink(renderer)
    renderer.requestLayout()  // 强制请求渲染
}
```

### 4. 增强日志
添加了详细的 emoji 日志以便调试：
- 📹 本地视频相关
- 🎥 远程视频相关
- 🎤 音频相关
- 📦 媒体流相关
- ❌ 错误情况

## 修改文件列表

1. **MainActivity.kt**
   - `initializeWebRTC()`: 在绑定渲染器前先设置视图为 VISIBLE
   - `showDeviceListUI()`: 使用 INVISIBLE 而不是 GONE

2. **RtcClient.kt**
   - `startLocalPreview()`: 添加详细日志和 requestLayout()
   - `onAddStream()`: 添加详细日志、空值检查和 requestLayout()

## 测试步骤

### 1. 重新构建和安装
```bash
cd /Users/lizhen/AndroidStudioProjects/webrtctest
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### 2. 测试本地预览
1. 启动应用
2. 授予摄像头和麦克风权限
3. **检查点**: 在设备列表界面，虽然看不到本地视频，但后台应该在运行
4. 查看 logcat 确认本地视频初始化：
   ```
   📹 Local video track created and enabled
   📹 Adding local video track to renderer
   ```

### 3. 测试双方通话
1. 两台设备都启动应用
2. 在设备 A 点击设备 B
3. **检查点**: 切换到通话界面后，应该立即看到：
   - 本地预览（小窗口）显示自己的摄像头画面
   - 远程视频（全屏）在连接建立后显示对方画面

4. 查看 logcat 确认远程视频接收：
   ```
   🎥 Stream added: videoTracks=1, audioTracks=1
   🎥 Remote video track enabled, adding to renderer
   🎥 Adding remote video track to renderer
   ```

### 4. 测试切换场景
1. 挂断通话
2. **检查点**: 返回设备列表界面
3. 再次选择设备发起通话
4. **检查点**: 视频应该正常显示

## 预期日志输出

### 启动阶段
```
MainActivity: 📹 Initializing WebRTC
RtcClient: Starting local preview
RtcClient: 📹 Local video track created and enabled
RtcClient: 📹 Adding local video track to renderer
RtcClient: 🎤 Local audio track created and enabled
RtcClient: 📦 Local stream created with 1 video and 1 audio tracks
```

### 发起通话
```
MainActivity: Peer selected: Device B (192.168.1.100)
MainActivity: Starting call - initiating WebRTC connection
RtcClient: Creating offer as initiator
RtcClient: Offer created, setting local description
MulticastSignalingClient: Broadcasting offer (3778 bytes)
```

### 接收通话（对方设备）
```
MulticastSignalingClient: Received offer from 192.168.1.101
RtcClient: Handling remote offer
RtcClient: Remote offer set, creating answer
RtcClient: Answer created, setting local description
MulticastSignalingClient: Broadcasting answer
```

### 视频流建立
```
RtcClient: ICE connection state: CHECKING
RtcClient: ICE connection state: CONNECTED
RtcClient: 🎥 Stream added: videoTracks=1, audioTracks=1
RtcClient: 🎥 Remote video track enabled, adding to renderer
RtcClient: 🎥 Adding remote video track to renderer
MainActivity: State changed: CONNECTED
```

## 如果仍然没有画面

### 检查清单

1. **检查权限**
   ```bash
   adb shell dumpsys package com.crazyworks.webrtctest | grep permission
   ```
   确认有 CAMERA 和 RECORD_AUDIO 权限

2. **检查视图层次**
   使用 Android Studio 的 Layout Inspector 查看视图状态：
   - localVideoView 应该是 VISIBLE
   - remoteVideoView 应该是 VISIBLE
   - 检查 Z-order 确保没有被其他视图遮挡

3. **检查日志中的错误**
   ```bash
   adb logcat | grep -E "(RtcClient|MainActivity)" | grep -E "(❌|ERROR|WARN)"
   ```

4. **检查 ICE 连接状态**
   如果看到 `ICE connection state: FAILED`，说明网络连接有问题

5. **检查媒体流**
   确认日志中有：
   - `📦 Local stream created with 1 video and 1 audio tracks`
   - `🎥 Stream added: videoTracks=1, audioTracks=1`
   
   如果 videoTracks=0，说明没有视频轨道

### 常见问题

**Q: 只能看到本地预览，看不到对方画面**
A: 检查 ICE 连接状态和 onAddStream 是否被调用

**Q: 本地预览是黑屏**
A: 检查摄像头权限和摄像头是否被其他应用占用

**Q: 对方画面是黑屏**
A: 检查对方是否成功发送视频流，查看对方的日志

**Q: 画面卡顿或延迟**
A: 
- 检查 WiFi 信号强度
- 降低分辨率（当前是 1280x720@30fps）
- 检查 CPU 使用率

**Q: 切换前后摄像头后黑屏**
A: 这是已知问题，需要重新发起通话

## 技术细节

### SurfaceViewRenderer 生命周期
1. `init(eglContext, null)`: 初始化 EGL surface
2. `setMirror()`, `setScalingType()`: 配置渲染参数
3. `VideoTrack.addSink(renderer)`: 连接视频轨道到渲染器
4. `requestLayout()`: 触发重新布局和渲染
5. `release()`: 释放 EGL 资源

### 为什么需要 VISIBLE
SurfaceViewRenderer 内部使用 SurfaceHolder，它需要：
1. 视图在屏幕上有实际尺寸（width > 0, height > 0）
2. Surface 被创建并可用（surfaceCreated 回调）
3. EGL context 可以绑定到 Surface

当视图是 GONE 时：
- 尺寸为 0x0
- Surface 不会被创建
- EGL 初始化失败（静默失败）

### INVISIBLE vs GONE
- **INVISIBLE**: 视图不可见，但占用布局空间，Surface 保持活动
- **GONE**: 视图从布局中完全移除，Surface 被销毁
- 对于需要保持渲染管道活跃的 SurfaceView，应该使用 INVISIBLE

## 性能影响

使用 INVISIBLE 而不是 GONE 的影响：
- ✅ 好处: 渲染器保持活动，切换更流畅
- ⚠️ 成本: 两个 SurfaceView 始终占用内存（约 2-3MB）
- 🔋 电量: 本地预览继续运行（可接受）

如果担心性能，可以考虑：
1. 在设备列表界面停止本地预览
2. 在切换到通话界面时重新启动
3. 使用 TextureView 代替 SurfaceView（更灵活但性能略低）

## 未来优化建议

1. **延迟初始化**: 在用户选择设备后再初始化渲染器
2. **生命周期管理**: 在 onPause/onResume 中暂停/恢复渲染
3. **内存优化**: 使用单例 EglBase 减少内存占用
4. **错误恢复**: 检测渲染失败并自动重试
5. **性能监控**: 添加 FPS 和延迟监控
