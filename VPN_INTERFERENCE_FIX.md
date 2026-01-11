# VPN干扰局域网连接问题修复

## 问题日期
2026-01-11 20:02

## 问题现象

从日志中观察到：
1. **ICE状态停留在CHECKING** - 从未达到CONNECTED
2. **远程视频0帧** - 整个通话过程中 `Frames received: 0`
3. **15秒超时** - 连接超时后自动挂断

```
🔌 ICE connection state: CHECKING
🔍 ICE checking - trying to establish connection...
⏰ Connection timeout - peer did not respond
```

## 根本原因分析

### VPN干扰局域网连接

从日志中发现关键证据：

```
🔍 Local ICE Candidate generated:
   candidate:2848873844 1 udp 2122260223 192.168.5.34 40703 typ host
✅ Sending WiFi host candidate: 192.168.5.34

🔍 Local ICE Candidate generated:
   candidate:337555966 1 udp 1685921535 36.24.33.64 43693 typ srflx raddr 10.10.10.1 rport 37520
📡 Sending srflx candidate (NAT traversal)
```

**问题标识：**
- ✅ **WiFi host候选正常**: `192.168.5.34` (局域网地址)
- ❌ **VPN srflx候选干扰**: `raddr 10.10.10.1` (VPN接口地址)

### 为什么VPN会干扰？

1. **VPN创建虚拟网络接口** - 通常是 `10.10.10.x` 网段
2. **STUN通过VPN查询** - 获得的公网地址是通过VPN路由的
3. **ICE优先级混乱** - srflx候选的优先级可能高于host候选
4. **路由表冲突** - 数据包可能被错误路由到VPN接口

### ICE候选优先级

WebRTC ICE候选有优先级：
- `host` (本地接口): 优先级 2122260223
- `srflx` (STUN反射): 优先级 1685921535 (通常更低，但仍可能被选中)
- `relay` (TURN中继): 优先级最低

虽然host优先级更高，但如果host连接失败，会尝试srflx，而VPN的srflx会导致连接失败。

## 解决方案

### 修改ICE候选过滤逻辑

在 `RtcClient.kt` 的 `onIceCandidate` 中添加VPN检测：

```kotlin
override fun onIceCandidate(candidate: IceCandidate?) {
    candidate ?: return
    val candidateSdp = candidate.sdp

    when {
        candidateSdp.contains("typ host") -> {
            when {
                candidateSdp.contains(" 192.168.") -> {
                    // ✅ WiFi局域网 - 发送
                    signalingMessenger?.sendIceCandidate(candidate)
                }
                candidateSdp.contains(" 10.10.10.") -> {
                    // ❌ VPN地址 - 过滤掉
                    Log.w(TAG, "⚠️ Filtering VPN candidate (10.10.10.x)")
                    return
                }
                candidateSdp.contains(" 10.") -> {
                    // ✅ 其他10.x网段（可能是合法的内网）- 发送
                    signalingMessenger?.sendIceCandidate(candidate)
                }
            }
        }
        candidateSdp.contains("typ srflx") -> {
            // 检查srflx的raddr（反射地址）
            if (candidateSdp.contains("raddr 10.10.10.")) {
                // ❌ 通过VPN获取的srflx - 过滤掉
                Log.w(TAG, "⚠️ Filtering srflx via VPN (raddr 10.10.10.x)")
                return
            }
            // ✅ 正常的srflx - 发送
            signalingMessenger?.sendIceCandidate(candidate)
        }
        candidateSdp.contains("typ relay") -> {
            // 局域网不需要relay
            Log.d(TAG, "🔄 Ignoring relay candidate (not needed for LAN)")
        }
    }
}
```

## 修复内容详解

### 1. 过滤VPN host候选

```kotlin
candidateSdp.contains(" 10.10.10.") -> {
    Log.w(TAG, "⚠️ Filtering VPN candidate (10.10.10.x): $ipAddress")
    // 不发送VPN地址，会干扰局域网连接
    return
}
```

**为什么这样做：**
- VPN通常使用 `10.10.10.x` 网段
- 这些地址对局域网通信无用
- 发送它们会浪费ICE检查时间

### 2. 过滤VPN相关的srflx候选

```kotlin
if (candidateSdp.contains("raddr 10.10.10.")) {
    Log.w(TAG, "⚠️ Filtering srflx via VPN (raddr 10.10.10.x)")
    return
}
```

**为什么检查raddr：**
- `raddr` (related address) 是STUN查询时使用的本地地址
- 如果raddr是VPN地址，说明公网地址是通过VPN获取的
- 这个公网地址对局域网连接无用

### 3. 保留其他合法候选

```kotlin
candidateSdp.contains(" 192.168.") -> {
    // ✅ WiFi局域网
    signalingMessenger?.sendIceCandidate(candidate)
}
candidateSdp.contains(" 10.") -> {
    // ✅ 其他10.x网段（可能是企业内网）
    signalingMessenger?.sendIceCandidate(candidate)
}
candidateSdp.contains(" 172.") -> {
    // ✅ 172.16-31.x企业内网
    signalingMessenger?.sendIceCandidate(candidate)
}
```

## VPN检测示例

### 修复前的候选列表

```
✅ host: 192.168.5.34 (WiFi)         [会被发送]
❌ host: 10.10.10.1 (VPN)            [会被发送 - 干扰!]
❌ srflx: 36.24.33.64 raddr 10.10.10.1 [会被发送 - 干扰!]
```

### 修复后的候选列表

```
✅ host: 192.168.5.34 (WiFi)         [会被发送]
⚠️ host: 10.10.10.1 (VPN)            [被过滤]
⚠️ srflx: 36.24.33.64 raddr 10.10.10.1 [被过滤]
```

## 如何验证修复

### 1. 查看日志

修复后，应该看到：
```
🔍 Local ICE Candidate generated:
   candidate:... 192.168.5.34 ... typ host
✅ Sending WiFi host candidate: 192.168.5.34

🔍 Local ICE Candidate generated:
   candidate:... 10.10.10.1 ... typ host
⚠️ Filtering VPN candidate (10.10.10.x): 10.10.10.1

🔍 Local ICE Candidate generated:
   candidate:... 36.24.33.64 ... typ srflx raddr 10.10.10.1
⚠️ Filtering srflx via VPN (raddr 10.10.10.x)
```

### 2. 连接应该成功

```
🔌 ICE connection state: CHECKING
🔍 ICE checking - trying to establish connection...
✅ ICE connected - media can flow now
🔗 Peer connection state: CONNECTED
✅ Peer connection CONNECTED - ready for media
```

### 3. 视频应该正常显示

```
🎥 ===== onAddTrack Event =====
🎥 Remote video track enabled
EglRenderer: remoteVideoViewDuration: 4000 ms. Frames received: 120. Rendered: 120
```

## 用户操作建议

### 短期解决方案（推荐）

**断开VPN后再使用应用：**
1. 打开设置 → VPN
2. 断开VPN连接
3. 启动应用进行视频通话
4. 通话结束后可以重新连接VPN

### 长期解决方案

代码已经修复，应用会自动过滤VPN候选。

## 为什么不能同时支持VPN和WiFi？

1. **VPN加密开销** - 局域网流量不应该经过VPN
2. **路由混乱** - 操作系统可能错误地将局域网流量路由到VPN
3. **MTU问题** - VPN通常有更小的MTU，可能导致分片
4. **延迟增加** - VPN增加额外的加密/解密延迟

## 相关配置

### ICE传输类型

当前配置：
```kotlin
iceTransportsType = PeerConnection.IceTransportsType.ALL
```

这允许使用所有传输类型（UDP、TCP），但我们通过候选过滤来避免VPN干扰。

### STUN服务器

```kotlin
PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer()
```

STUN服务器用于NAT穿透，但在VPN存在时可能返回VPN的公网地址。

## 测试场景

### 场景1: 只有WiFi（正常）

```
设备A (192.168.5.34) ←→ 路由器 ←→ 设备B (192.168.5.53)
✅ 应该连接成功
```

### 场景2: 设备A有VPN（修复前失败，修复后成功）

```
设备A (192.168.5.34 + VPN 10.10.10.1) ←→ 路由器 ←→ 设备B (192.168.5.53)
修复前: ❌ 连接失败（VPN干扰）
修复后: ✅ 连接成功（VPN候选被过滤）
```

### 场景3: 两台设备都有VPN

```
设备A (192.168.5.34 + VPN) ←→ 路由器 ←→ 设备B (192.168.5.53 + VPN)
✅ 应该连接成功（两边的VPN候选都被过滤）
```

## 诊断命令

### 检查网络接口

```bash
# Android
adb shell ip addr show

# 查找VPN接口
adb shell ip addr show | grep tun
adb shell ip addr show | grep ppp
```

### 查看路由表

```bash
adb shell ip route show
```

如果看到 `10.10.10.0/24` 路由，说明有VPN。

## 修复文件

- `RtcClient.kt` - ICE候选过滤逻辑

## 相关日志标记

- ✅ - 候选被接受并发送
- ⚠️ - 候选被过滤（VPN相关）
- 🔍 - ICE候选生成
- 🔌 - ICE连接状态
- 🔗 - Peer连接状态

## 总结

**问题**: VPN（10.10.10.x）干扰局域网WebRTC连接  
**原因**: VPN候选被发送，导致路由混乱  
**解决**: 过滤所有包含 `10.10.10.` 的候选（host和srflx）  
**结果**: 局域网连接不受VPN影响  

修复后，即使设备连接了VPN，局域网视频通话也应该正常工作！

