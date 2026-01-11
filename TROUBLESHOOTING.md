# WebRTC局域网测试应用 - 故障排除指南

## 关键功能

### 1. **MulticastLock** (最重要！)
在Android上接收UDP组播必须获取MulticastLock，否则系统会阻止接收：
- ✅ 已添加 `WifiManager.MulticastLock`
- ✅ 在 `start()` 时获取锁
- ✅ 在 `close()` 时释放锁

### 2. IP地址检测和过滤
- ✅ 使用 `WifiManager` 获取真实WiFi IP
- ✅ 改进IP地址比较逻辑
- ✅ 添加详细日志显示本地和远程IP

### 3. 组播配置
- ✅ 使用 `MulticastSocket`
- ✅ Socket设置 `reuseAddress = true`
- ✅ 组播地址：`239.255.255.250:8989`
- ✅ 自动检测WiFi网络接口

## 安装和测试步骤

### 步骤1: 安装APK
```bash
# 安装到设备A
adb -s <设备A序列号> install -r app/build/outputs/apk/debug/app-debug.apk

# 安装到设备B
adb -s <设备B序列号> install -r app/build/outputs/apk/debug/app-debug.apk
```

### 步骤2: 查看日志 (设备A)
```bash
# 在终端1运行
adb -s <设备A序列号> logcat -v time MulticastSignaling:V RtcClient:V MainActivity:V *:S
```

### 步骤3: 查看日志 (设备B)
```bash
# 在终端2运行
adb -s <设备B序列号> logcat -v time MulticastSignaling:V RtcClient:V MainActivity:V *:S
```

### 步骤4: 测试连接
1. 设备A: 打开应用，点击 "Start Call"
2. 设备B: 应自动接收呼叫并连接

## 预期日志流程

### 设备A (发起方):
```
MulticastSignaling: Local IP detected: 192.168.1.100
MulticastSignaling: Multicast lock acquired
MulticastSignaling: Joined multicast group 239.255.255.250:8989 on wlan0
MulticastSignaling: Starting to listen for multicast messages...
MainActivity: Starting call - initiating WebRTC connection
RtcClient: Starting call as initiator
RtcClient: Creating offer...
MulticastSignaling: Multicast sent: type=offer, size=xxx bytes
MulticastSignaling: 📥 Received multicast from 192.168.1.101, size=yyy bytes
MulticastSignaling: ✓ Valid message from 192.168.1.101: type=answer
MainActivity: Received answer from 192.168.1.101
RtcClient: Setting remote answer
RtcClient: Stream added with X tracks
```

### 设备B (接收方):
```
MulticastSignaling: Local IP detected: 192.168.1.101
MulticastSignaling: Multicast lock acquired
MulticastSignaling: Joined multicast group 239.255.255.250:8989 on wlan0
MulticastSignaling: Starting to listen for multicast messages...
MulticastSignaling: 📥 Received multicast from 192.168.1.100, size=xxx bytes
MulticastSignaling: ✓ Valid message from 192.168.1.100: type=offer
MainActivity: Received offer from 192.168.1.100
MainActivity: Auto-accepting incoming call
RtcClient: Handling remote offer
RtcClient: Creating answer...
MulticastSignaling: Multicast sent: type=answer, size=yyy bytes
RtcClient: Stream added with X tracks
```

## 常见问题排查

### 问题1: 没有收到任何组播消息
**可能原因:**
- MulticastLock未获取 → 已修复 ✅
- 未成功加入组播组
- 端口被占用
- 路由器不支持组播
- WiFi接口未找到

**检查方法:**
```bash
# 检查端口是否被占用
adb shell netstat -an | grep 8989

# 检查WiFi连接状态
adb shell dumpsys wifi | grep "mWifiInfo"

# 检查网络接口
adb shell ip addr show wlan0
```

**检查日志:**
应该看到:
```
MulticastSignaling: Joined multicast group 239.255.255.250:8989 on wlan0
```

### 问题2: 收到自己发送的消息
**可能原因:**
- IP地址比较错误 → 已修复 ✅

**检查日志:**
应该看到: `⚠️ Skipping message from self (local=x.x.x.x, from=x.x.x.x)`

### 问题3: 有信令但无音视频
**可能原因:**
- ICE候选交换失败
- STUN服务器问题
- 媒体轨道未添加

**检查日志:**
查找 "Stream added" 和 ICE candidate 日志

## 权限检查

确保AndroidManifest.xml包含：
```xml
<uses-permission android:name="android.permission.INTERNET" />
<uses-permission android:name="android.permission.CAMERA" />
<uses-permission android:name="android.permission.RECORD_AUDIO" />
<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
<uses-permission android:name="android.permission.CHANGE_WIFI_MULTICAST_STATE" />
<uses-permission android:name="android.permission.ACCESS_WIFI_STATE" />
```

## 网络要求

- ✅ 两台设备连接到同一WiFi网络
- ✅ WiFi路由器允许设备间通信（非AP隔离模式）
- ✅ UDP端口8989未被阻止

## 快速测试命令

```bash
# 1. 构建
./gradlew clean assembleDebug

# 2. 安装（如果只有一台设备）
adb install -r app/build/outputs/apk/debug/app-debug.apk

# 3. 查看日志
./debug_logs.sh
```
