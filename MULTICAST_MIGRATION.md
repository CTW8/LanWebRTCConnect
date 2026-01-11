# 从广播（Broadcast）迁移到组播（Multicast）

## 📋 变更说明

### 之前：使用 UDP 广播
- 地址：`255.255.255.255`
- 端口：`8989`
- 问题：
  - 广播风暴可能影响整个网络
  - 所有设备都会收到消息（包括不相关的设备）
  - 某些路由器可能阻止广播包

### 现在：使用 UDP 组播
- 组播地址：`239.255.255.250`（本地网络组播）
- 端口：`8989`
- 优势：
  - ✅ 只有加入组播组的设备才会收到消息
  - ✅ 网络效率更高
  - ✅ 更适合多设备场景
  - ✅ 标准化的组播地址范围

## 🔧 技术实现

### MulticastSocket vs DatagramSocket

**组播实现：**
```kotlin
// 创建组播socket
socket = MulticastSocket(MULTICAST_PORT)

// 加入组播组
val multicastGroup = InetAddress.getByName("239.255.255.250")
val networkInterface = getWifiNetworkInterface()
socket.joinGroup(InetSocketAddress(multicastGroup, port), networkInterface)

// 发送到组播地址
val packet = DatagramPacket(data, data.size, multicastGroup, MULTICAST_PORT)
socket.send(packet)

// 离开组播组
socket.leaveGroup(InetSocketAddress(multicastGroup, port), networkInterface)
```

**vs 之前的广播实现：**
```kotlin
// 创建普通UDP socket
socket = DatagramSocket(PORT).apply {
    broadcast = true
}

// 发送到广播地址
val broadcastAddress = InetAddress.getByName("255.255.255.255")
val packet = DatagramPacket(data, data.size, broadcastAddress, PORT)
socket.send(packet)
```

## 🆕 新增文件

### MulticastSignalingClient.kt
完整的组播信令客户端实现：

**关键功能：**
1. **WiFi网络接口检测** - 自动找到 `wlan` 接口
2. **MulticastLock** - Android 必需，允许接收组播包
3. **自动加入/离开组播组** - 生命周期管理
4. **消息过滤** - 跳过本机发送的消息

**组播地址说明：**
- `239.255.255.250` - IETF 保留的本地网络组播地址
- 范围：`239.255.0.0/16` 用于组织本地范围
- TTL = 1：仅本地网络，不跨路由

## 📝 文件变更

### 新增
- ✅ `MulticastSignalingClient.kt` - 组播信令客户端

### 修改
- ✅ `MainActivity.kt` - 从 `BroadcastSignalingClient` 改为 `MulticastSignalingClient`
- ✅ `debug_logs.sh` - 更新日志标签从 `BroadcastSignaling` 到 `MulticastSignaling`

### 已删除
- ❌ `BroadcastSignalingClient.kt` - **已删除**（已完全迁移到组播）

## 🧪 测试对比

### 预期日志（Multicast）：
```
MulticastSignaling: WiFi IP from WifiManager: 192.168.5.22
MulticastSignaling: Local IP detected: 192.168.5.22
MulticastSignaling: Multicast lock acquired
MulticastSignaling: Found WiFi interface: wlan0
MulticastSignaling: Joined multicast group 239.255.255.250:8989 on wlan0
MulticastSignaling: Multicast signaling started
MulticastSignaling: Starting to listen for multicast messages...
```

### 之前的日志（Broadcast）：
```
BroadcastSignaling: Local IP detected: 192.168.5.22
BroadcastSignaling: Multicast lock acquired
BroadcastSignaling: Broadcast signaling started on port 8989
BroadcastSignaling: Socket bound to: ::/:::8989
BroadcastSignaling: Starting to listen for messages...
```

## ⚙️ 配置参数

```kotlin
companion object {
    private const val TAG = "MulticastSignaling"
    private const val MULTICAST_ADDRESS = "239.255.255.250"
    private const val MULTICAST_PORT = 8989
    private const val MAX_PACKET_SIZE = 65507
}
```

**可选配置：**
- 如果需要更大范围，可使用：`224.0.0.0/4` （全球组播）
- 如果需要更小范围，可使用：`239.255.255.x` （单个网段）

## 🔍 故障排除

### 问题1: 无法接收组播消息
**检查：**
```bash
# 查看网络接口
adb shell ip addr show wlan0

# 检查组播路由
adb shell ip mroute show
```

**解决方案：**
- 确保 WiFi 已连接
- 确保 MulticastLock 已获取
- 确保路由器支持组播（某些公共WiFi可能禁用）

### 问题2: 找不到 WiFi 接口
**日志：**
```
MulticastSignaling: Could not find WiFi interface, using default
MulticastSignaling: Joined multicast group 239.255.255.250:8989
```

**说明：**
- 代码会回退到默认接口
- 通常仍然可以工作，但可能效率较低

### 问题3: 某些路由器不支持组播
**症状：**
- 日志显示正常加入组播组
- 但无法接收其他设备的消息

**解决方案：**
- 检查路由器设置，启用 IGMP Snooping
- 或联系网络管理员

## 🚀 部署步骤

```bash
# 1. 清理并构建
./gradlew clean assembleDebug

# 2. 安装到设备
./install_and_test.sh

# 3. 查看日志
./debug_logs.sh
```

## 📊 性能对比

| 特性 | 广播 (Broadcast) | 组播 (Multicast) |
|------|------------------|------------------|
| 网络负载 | 高（所有设备） | 低（仅订阅设备） |
| 可扩展性 | 差 | 好 |
| 路由器支持 | 可能被阻止 | 标准支持 |
| 实现复杂度 | 简单 | 中等 |
| 推荐场景 | 小型网络测试 | 生产环境 |

## ✅ 迁移完成

从广播模式成功迁移到组播模式！
- 网络效率提升 ✓
- 更好的可扩展性 ✓
- 遵循最佳实践 ✓
