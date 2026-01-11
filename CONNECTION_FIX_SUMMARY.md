# WebRTC 连接问题修复总结

## 问题诊断

根据您提供的日志，发现了关键问题：

### 症状
```
remoteVideoView: Frames received: 0
ICE connection state: CHECKING (停留在CHECKING状态)
Connection timeout after 15 seconds
```

### 根本原因
ICE候选使用了**错误的网络接口IP地址**：

```
New local ICE candidate: 10.10.10.1  ❌ (VPN或虚拟网卡)
实际WiFi IP: 192.168.5.31  ✅
```

**问题**：WebRTC选择了`10.10.10.1`（可能是VPN/虚拟网卡）而不是实际的WiFi IP `192.168.5.31`，导致对端无法连接。

## 解决方案

### 方法1：简单过滤（推荐）

在 `RtcClient.kt` 的 `onIceCandidate` 方法中添加IP过滤：

```kotlin
override fun onIceCandidate(candidate: IceCandidate?) {
    candidate ?: return
    
    val candidateSdp = candidate.sdp
    
    // 只发送host类型的候选
    if (!candidateSdp.contains("typ host")) {
        Log.d(TAG, "⚠️ Ignoring non-host candidate")
        return
    }
    
    // ⭐ 关键修复：拒绝10.x.x.x的IP（VPN/虚拟网卡）
    if (candidateSdp.contains(" 10.")) {
        Log.w(TAG, "⚠️ Ignoring 10.x.x.x candidate (likely VPN)")
        return
    }
    
    Log.d(TAG, "✅ Sending WiFi ICE candidate: ${candidateSdp.substringBefore(" generation")}")
    signalingMessenger?.sendIceCandidate(candidate)
}
```

### 方法2：完整修复

修改文件位置：
```
app/src/main/java/com/crazyworks/webrtctest/RtcClient.kt
第405-430行左右
```

找到：
```kotlin
override fun onIceCandidate(candidate: IceCandidate?) {
    candidate ?: return
    
    // 原有代码...
}
```

替换为：
```kotlin
override fun onIceCandidate(candidate: IceCandidate?) {
    candidate ?: return
    
    val candidateSdp = candidate.sdp
    
    // 局域网优化：只发送host类型的候选
    if (!candidateSdp.contains("typ host")) {
        if (candidateSdp.contains("typ srflx")) {
            Log.d(TAG, "⚠️ Ignoring srflx candidate")
        } else if (candidateSdp.contains("typ relay")) {
            Log.d(TAG, "⚠️ Ignoring relay candidate")
        }
        return
    }
    
    // 关键修复：过滤掉10.x.x.x的IP地址
    if (candidateSdp.contains(" 10.")) {
        Log.w(TAG, "⚠️ Ignoring 10.x.x.x candidate (VPN/virtual interface)")
        Log.w(TAG, "   Candidate: ${candidateSdp.substringBefore(" generation")}")
        return
    }
    
    Log.d(TAG, "✅ Sending WiFi ICE candidate")
    Log.d(TAG, "   ${candidateSdp.substringBefore(" generation")}")
    signalingMessenger?.sendIceCandidate(candidate)
}
```

## 修复后的预期行为

修复后，您应该在日志中看到：

```
✅ Sending WiFi ICE candidate: candidate:xxx 192.168.5.31 xxx typ host
⚠️ Ignoring 10.x.x.x candidate (VPN/virtual interface)
ICE connection state: CONNECTED  ← 关键！
remoteVideoView: Frames received: 30+  ← 应该有帧数！
```

## 测试步骤

1. **应用修复**
   ```bash
   cd /Users/lizhen/AndroidStudioProjects/webrtctest
   # 编辑 RtcClient.kt，应用上述修复
   ```

2. **重新编译**
   ```bash
   ./gradlew clean assembleDebug
   adb install app/build/outputs/apk/debug/app-debug.apk
   ```

3. **测试连接**
   - 在两台设备上启动应用
   - 点击对方设备发起通话
   - **关键检查点**：
     - ✅ 日志中应该只看到 `192.168.x.x` 的候选
     - ✅ ICE连接状态应该变为 `CONNECTED`
     - ✅ 远程视频帧数应该 > 0
     - ✅ 能看到对方的视频画面

4. **查看日志**
   ```bash
   adb logcat | grep -E "RtcClient|ICE candidate|Frames received"
   ```

## 为什么会出现10.x.x.x的IP？

可能的原因：
1. **VPN连接** - 设备开启了VPN
2. **热点共享** - 设备开启了移动热点
3. **虚拟网卡** - 某些应用创建的虚拟网络接口
4. **USB共享网络** - 通过USB连接电脑共享网络

## 如何确认修复成功？

### 修复前的日志特征
```
New local ICE candidate (host): candidate:xxx 10.10.10.1 xxx
ICE connection state: CHECKING
ICE connection state: FAILED 或 超时
remoteVideoView: Frames received: 0
```

### 修复后的日志特征
```
✅ Sending WiFi ICE candidate: candidate:xxx 192.168.5.31 xxx
⚠️ Ignoring 10.x.x.x candidate (VPN/virtual interface)
ICE connection state: CHECKING
ICE connection state: CONNECTED  ← 成功！
remoteVideoView: Frames received: 45, Rendered: 45  ← 有数据！
```

## 额外建议

### 1. 关闭VPN
测试时确保两台设备都没有开启VPN

### 2. 检查网络接口
可以在设备上运行：
```bash
adb shell ip addr show
```
查看所有网络接口，确认WiFi接口是 `wlan0` 且IP是 `192.168.x.x`

### 3. 禁用其他网络
- 关闭移动数据
- 关闭蓝牙共享
- 关闭USB网络共享

## UI重设计总结

除了连接问题，我还完成了UI的重新设计：

### 新UI特点
- 📱 仿电话界面设计
- 🎨 渐变背景（顶部和底部）
- 👤 圆形头像背景
- 🎥 右上角PiP本地视频（CardView）
- 🔘 4个FAB控制按钮（麦克风、挂断、扬声器、翻转）

### 新增文件
- `drawable/circle_avatar.xml` - 圆形头像背景
- `drawable/gradient_top.xml` - 顶部渐变
- `drawable/gradient_bottom.xml` - 底部渐变

## 总结

**主要问题**：ICE候选使用了VPN/虚拟网卡的IP（10.x.x.x）而不是WiFi IP（192.168.x.x）

**解决方案**：在发送ICE候选前过滤掉10.x.x.x的IP地址

**预期结果**：连接成功，能看到对方视频，帧数>0

---

**更新时间**：2025-11-22
**状态**：待测试
**优先级**：高 - 核心功能

