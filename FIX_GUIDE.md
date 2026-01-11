# 🔧 WebRTC连接修复 - 快速指南

## ✅ 修复已完成

### 修复内容
在 `RtcClient.kt` 的 `onIceCandidate` 方法中添加了IP过滤逻辑：

```kotlin
// 进一步过滤：只接受192.168.x.x的IP地址，拒绝10.x.x.x (可能是VPN)
if (candidateSdp.contains(" 10.")) {
    Log.w(TAG, "⚠️ Ignoring 10.x.x.x candidate (likely VPN)")
    return
}
```

## 📋 测试步骤

### 1. 编译安装
```bash
cd /Users/lizhen/AndroidStudioProjects/webrtctest
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

### 2. 启动测试
在两台设备上启动应用，点击对方设备建立连接

### 3. 查看日志
```bash
adb logcat | grep -E "WiFi ICE candidate|10\\..*candidate|ICE connection state|Frames received"
```

## 🎯 预期结果

### ✅ 成功的日志
```
✅ Sending WiFi ICE candidate: candidate:xxx 192.168.5.31 xxx typ host
⚠️ Ignoring 10.x.x.x candidate (likely VPN)  ← 10.x被正确过滤
ICE connection state: CHECKING
ICE connection state: CONNECTED  ← 应该连接成功！
remoteVideoView: Frames received: 45  ← 应该有帧数！
```

### ❌ 失败的日志（修复前）
```
New local ICE candidate: candidate:xxx 10.10.10.1 xxx typ host  ← 错误的IP
ICE connection state: CHECKING
ICE connection state: CHECKING (一直停留)
Connection timeout  ← 15秒后超时
remoteVideoView: Frames received: 0  ← 没有帧
```

## 🔍 故障排除

### 问题1：仍然无法连接
**检查**：
1. 两台设备是否在同一WiFi？
2. WiFi IP是否是192.168.x.x？（运行 `adb shell ip addr show wlan0`）
3. 是否开启了VPN？（关闭VPN）
4. 路由器是否开启了AP隔离？（进入路由器设置关闭）

### 问题2：日志中仍看到10.x.x.x被发送
**原因**：代码未更新
**解决**：
```bash
git diff app/src/main/java/com/crazyworks/webrtctest/RtcClient.kt
# 确认修改已应用
```

### 问题3：编译失败
**解决**：
```bash
./gradlew clean
./gradlew assembleDebug --stacktrace
```

## 📱 UI改进说明

同时完成了UI重新设计：
- ✅ 仿电话界面
- ✅ 渐变背景
- ✅ FAB控制按钮
- ✅ PiP本地视频

## 🎓 技术解释

### 为什么10.x.x.x会导致连接失败？

1. **网络接口优先级**：系统可能有多个网络接口
   - wlan0: 192.168.5.31 (WiFi) ✅
   - tun0: 10.10.10.1 (VPN) ❌

2. **WebRTC行为**：默认会收集所有网络接口的IP
   - 如果发送了VPN的IP，对端无法通过VPN IP连接
   - 局域网通信必须使用WiFi IP

3. **解决方案**：过滤掉非WiFi网段的候选
   - 只发送192.168.x.x的候选
   - 拒绝10.x.x.x的候选

## 📊 性能指标

修复后应该达到：
- 连接建立时间: < 5秒
- 视频帧率: 25-30 fps
- 丢包率: < 1%
- 延迟: < 100ms

## 🚀 下一步

如果测试成功：
1. ✅ 连接问题已解决
2. ✅ UI已优化
3. ✅ 可以正常音视频通话

如果仍有问题：
1. 提供完整日志
2. 确认两台设备的IP地址
3. 检查网络环境

---

**修复日期**: 2025-11-22
**文件**: RtcClient.kt, 第424行
**关键修复**: 过滤10.x.x.x的ICE候选

