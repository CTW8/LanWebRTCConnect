# WebRTC 崩溃修复 - UNIFIED_PLAN 兼容性

## 问题描述

应用在启动视频通话时崩溃，堆栈跟踪显示：
```
pid: 30064, tid: 30094, name: signaling_thread
#01 pc 00000000004781a0 libjingle_peerconnection_so.so
```

崩溃发生在 WebRTC 的 signaling 线程中。

## 根本原因

**使用了 UNIFIED_PLAN 但仍在使用 PLAN_B 的 API**

WebRTC 有两种 SDP 语义：
- **PLAN_B**（旧标准）：使用 `addStream()` / `onAddStream()`
- **UNIFIED_PLAN**（现代标准）：使用 `addTrack()` / `onAddTrack()`

我们配置了 `sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN`，但代码中仍在使用：
- ❌ `connection.addStream(localMediaStream)` - PLAN_B API
- ❌ `override fun onAddStream()` - PLAN_B 回调

这导致 WebRTC 内部状态不一致，引发崩溃。

## 修复内容

### 1. 修改添加本地媒体轨道的方式

**修改前（错误）：**
```kotlin
// Add local stream to peer connection
localMediaStream?.let { stream ->
    Log.d(TAG, "Adding local stream to peer connection")
    connection.addStream(stream)  // ❌ PLAN_B API
}
```

**修改后（正确）：**
```kotlin
// Add local tracks to peer connection (UNIFIED_PLAN requires addTrack, not addStream)
localVideoTrack?.let { track ->
    Log.d(TAG, "Adding local video track to peer connection")
    connection.addTrack(track, listOf("localStream"))  // ✅ UNIFIED_PLAN API
}
localAudioTrack?.let { track ->
    Log.d(TAG, "Adding local audio track to peer connection")
    connection.addTrack(track, listOf("localStream"))  // ✅ UNIFIED_PLAN API
}
```

### 2. 修改接收远程媒体轨道的回调

**修改前（错误）：**
```kotlin
override fun onAddStream(stream: MediaStream?) {
    // 处理整个 stream
    stream?.videoTracks?.get(0)?.addSink(renderer)  // ❌ PLAN_B 方式
}

override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) = Unit  // ❌ 空实现
```

**修改后（正确）：**
```kotlin
override fun onAddStream(stream: MediaStream?) {
    // UNIFIED_PLAN uses onTrack instead, but keep for compatibility
    Log.d(TAG, "⚠️ onAddStream called (should use onTrack in UNIFIED_PLAN)")
}

override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
    // ✅ UNIFIED_PLAN 回调
    receiver ?: return
    val track = receiver.track() ?: return
    
    when (track.kind()) {
        "video" -> {
            val videoTrack = track as VideoTrack
            videoTrack.setEnabled(true)
            mainHandler.post {
                remoteRenderer?.let { renderer ->
                    videoTrack.addSink(renderer)
                    renderer.requestLayout()
                }
            }
        }
        "audio" -> {
            val audioTrack = track as AudioTrack
            audioTrack.setEnabled(true)
        }
    }
}
```

## UNIFIED_PLAN vs PLAN_B 对比

| 特性 | PLAN_B（旧） | UNIFIED_PLAN（新） |
|------|--------------|-------------------|
| 标准状态 | 已废弃 | WebRTC 1.0 标准 |
| 媒体添加 | `addStream()` | `addTrack()` |
| 媒体接收 | `onAddStream()` | `onAddTrack()` |
| 多流支持 | 有限 | 完整支持 |
| 浏览器兼容 | 老旧浏览器 | 所有现代浏览器 |

## 为什么选择 UNIFIED_PLAN？

1. **标准化** - WebRTC 1.0 正式标准
2. **更好的兼容性** - 与所有现代浏览器和设备兼容
3. **更灵活** - 支持多流、多轨道、动态添加/删除
4. **未来保证** - PLAN_B 已被废弃，最终会被移除

## 测试验证

修复后应该能够：
1. ✅ 成功创建 PeerConnection
2. ✅ 添加本地视频/音频轨道
3. ✅ 接收远程视频/音频轨道
4. ✅ 不再崩溃

## 相关配置

确保 RTCConfiguration 使用正确的语义：
```kotlin
private val rtcConfig = PeerConnection.RTCConfiguration(
    listOf(
        PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer()
    )
).apply {
    sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN  // ✅ 现代标准
    bundlePolicy = PeerConnection.BundlePolicy.BALANCED
    rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
    continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
}
```

## 修复日期

2026-01-10

## 参考资料

- [WebRTC Unified Plan Transition Guide](https://webrtc.org/getting-started/unified-plan-transition-guide)
- [WebRTC 1.0 API Specification](https://www.w3.org/TR/webrtc/)

