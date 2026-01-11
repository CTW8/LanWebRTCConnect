# 当前问题诊断

## 问题现象
从你的日志看到：
```
11-09 12:53:12.017 D/MulticastSignaling(24217): 📥 Received multicast from 10.10.10.1
```

**设备收到了自己发送的消息，没有被过滤！**

## 根本原因

1. **本地IP未正确检测**
   - 日志中**没有显示** `"Local IP detected: xxx"` 这一行
   - 这意味着 `getWifiIpAddress()` 可能返回了 `null` 或空字符串
   - 导致 `localIpAddress` 为空，无法过滤自己的消息

2. **过滤条件失效**
   ```kotlin
   if (fromIp == localIpAddress)  // localIpAddress为空时永远false
   ```

## 已实施的修复

### 修复1: 改进IP检测日志
```kotlin
localIpAddress = getWifiIpAddress()
if (localIpAddress.isNullOrEmpty()) {
    Log.e(TAG, "Failed to get local IP address!")
} else {
    Log.d(TAG, "Local IP detected: $localIpAddress")
}
```

### 修复2: 更安全的过滤逻辑
```kotlin
// 现在会检查localIpAddress是否为空
if (!localIpAddress.isNullOrEmpty() && fromIp == localIpAddress) {
    Log.d(TAG, "⚠️ Skipping message from self")
    continue
}
```

### 修复3: 增强日志
```kotlin
Log.d(TAG, "Starting to listen for multicast messages... (Will filter local IP: $localIpAddress)")
Log.d(TAG, "📥 Received multicast from $fromIp, size=${packet.length} bytes")
Log.d(TAG, "✓ Valid message from $fromIp: type=$msgType")
```

## 如何测试

### 1. 重新安装APK
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### 2. 启动应用并查看日志
```bash
adb logcat -c  # 清空日志
adb logcat -v time MulticastSignaling:V RtcClient:V MainActivity:V *:S
```

### 3. 预期看到的日志

#### ✅ 正确的日志（修复后）:
```
MulticastSignaling: WiFi IP from WifiManager: 192.168.x.x
MulticastSignaling: Local IP detected: 10.10.10.1
MulticastSignaling: Multicast lock acquired
MulticastSignaling: Joined multicast group 239.255.255.250:8989 on wlan0
MulticastSignaling: Starting to listen for multicast messages... (Will filter local IP: 10.10.10.1)
MulticastSignaling: ⚠️ Skipping message from self (local=10.10.10.1, from=10.10.10.1)
MulticastSignaling: 📥 Received multicast from 192.168.x.x, size=xxx bytes
MulticastSignaling: ✓ Valid message from 192.168.x.x: type=offer
```

#### ❌ 错误的日志（之前）:
```
# 缺少 "Local IP detected" 这一行！
MulticastSignaling: Multicast lock acquired
MulticastSignaling: Joined multicast group 239.255.255.250:8989
MulticastSignaling: 📥 Received multicast from 10.10.10.1  # 没有被过滤！
MulticastSignaling: ✓ Valid message from 10.10.10.1: type=offer  # 处理了自己的消息！
```

## 可能的进一步问题

### 问题A: getWifiIpAddress() 返回null
**可能原因:**
- WiFi未连接
- 权限未授予（ACCESS_WIFI_STATE）
- WifiManager API问题

**解决方案:** 检查日志，如果看到 "Failed to get local IP address!"，则需要：
```bash
# 检查WiFi状态
adb shell dumpsys wifi | grep "mWifiInfo"

# 检查权限
adb shell dumpsys package com.crazyworks.webrtctest | grep "android.permission.ACCESS_WIFI_STATE"
```

### 问题B: 即使IP正确，仍收到自己的消息
**可能原因:**
- 某些设备/路由器会将广播包环回
- IP地址格式不一致（例如 "10.10.10.1" vs "010.010.010.001"）

**当前实现:** 已使用标准的 `hostAddress` 属性，应该一致

## 下一步行动

1. **安装新版本** → `adb install -r app/build/outputs/apk/debug/app-debug.apk`
2. **查看启动日志** → 确认 "Local IP detected: xxx" 出现
3. **点击Start Call** → 看是否有 "⚠️ Skipping message from self"
4. **复制完整日志** → 如果还有问题，提供从应用启动到点击按钮的完整日志

## 快速检查清单

- [ ] 看到 "Local IP detected: x.x.x.x"
- [ ] 看到 "Multicast lock acquired"
- [ ] 看到 "Joined multicast group 239.255.255.250:8989"
- [ ] 看到 "Starting to listen for multicast messages... (Will filter local IP: x.x.x.x)"
- [ ] 点击Start Call后，看到 "⚠️ Skipping message from self"
- [ ] **不再看到** "✓ Valid message from 10.10.10.1: type=offer"（自己的IP）
- [ ] 看到来自其他设备IP的 "📥 Received multicast"

如果全部打勾，说明过滤正常工作！
