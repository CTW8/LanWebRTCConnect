# WebRTC Multicast 连接失败诊断

## 当前状态（2025-11-09 13:44）

### ✅ 已解决的问题
1. ✅ 两台设备在同一网段（192.168.5.x）
2. ✅ WebRTC 使用正确的 WiFi IP（不再是 10.10.10.1）
3. ✅ ICE candidates 能够成功交换
4. ✅ Offer 重传机制工作正常（发送 3 次）
5. ✅ 消息去重逻辑正常

### ❌ 仍存在的问题
**核心问题：设备2（192.168.5.22）没有收到设备1（192.168.5.9）的 offer**

证据：
- 设备1 日志显示：发送了 3 次 offer（13:44:36.847/897/948）
- 设备1 日志显示：收到了设备2 的 ICE candidates
- 设备1 日志显示：**没有收到设备2 的 answer**
- 结论：设备2 没有收到 offer，所以没有创建 answer

### 可能的根本原因

#### 1. 路由器 Multicast 过滤 ⚠️ 最可能
某些路由器会过滤或限制 multicast 流量，特别是：
- 大型数据包（3778 字节）
- 高频率发送（50ms 间隔）
- 某些 multicast 组地址

**测试方法**：
```bash
# 在电脑上监听 multicast
socat UDP4-RECV:8989,ip-add-membership=239.255.255.250:0.0.0.0,reuseaddr,fork STDOUT

# 然后在任一设备上点击"开始呼叫"
# 检查电脑是否能收到 3 次 offer
```

#### 2. UDP 包大小限制
某些网络设备有 UDP MTU 限制（通常 1500 字节），3778 字节的包可能：
- 被分片后丢失部分
- 被直接丢弃
- 在某些设备上重组失败

**验证方法**：
观察 ICE candidates（232-265 字节）能否正常传输，而 offer（3778 字节）是否总是失败。

#### 3. Multicast TTL 或 Scope 问题
当前设置 TTL=1（仅本地网络），但某些路由器可能需要特殊配置。

#### 4. Android Multicast 接收延迟
设备2 可能在设备1 发送 offer 时还没有完全启动 multicast 监听。

### 建议的解决方案

#### 方案 A：改用 Broadcast（推荐，最简单）
将 multicast (239.255.255.250) 改为 broadcast (255.255.255.255)

**优势**：
- Broadcast 在局域网中更可靠
- 不需要 IGMP 支持
- 路由器不会过滤

**实施**：
只需修改一行代码：
```kotlin
private const val MULTICAST_ADDRESS = "255.255.255.255"  // 改为 broadcast
```

#### 方案 B：SDP 压缩
将 3778 字节的 SDP 压缩到 < 1400 字节：
- 移除不必要的属性
- 使用更短的编码
- gzip 压缩

#### 方案 C：SDP 分片传输
将大型 SDP 分成多个小包（每个 < 1KB）发送：
- 添加分片序号和总数
- 接收端重组后再处理
- 更复杂但最可靠

#### 方案 D：双向 Offer（最快验证）
让两台设备都同时发送 offer，使用 Glare 处理：
- 操作：两台设备几乎同时点击"开始呼叫"
- 预期：其中一方会重置并接受对方的 offer
- 如果成功：说明是单向传输的时序问题

### 下一步行动

#### 立即测试（最快）
**同时在两台设备上点击"开始呼叫"按钮**，看能否建立连接。

#### 查看对方日志（诊断）
需要设备2（192.168.5.22）的日志来确认：
```bash
adb -s <设备2> logcat -c
adb -s <设备2> logcat | grep -E "MulticastSignaling" > device2.log
# 然后在设备1上点击呼叫
# 检查 device2.log 是否有 "📦 Raw packet... type=offer"
```

#### 永久修复（推荐）
如果确认是 multicast 可靠性问题，切换到 broadcast：

```kotlin
// MulticastSignalingClient.kt
companion object {
    private const val MULTICAST_ADDRESS = "255.255.255.255"  // 改这里
    // ... 其他不变
}
```

并且将 `MulticastSocket` 改为 `DatagramSocket` + broadcast：
```kotlin
socket = DatagramSocket(MULTICAST_PORT).apply {
    reuseAddress = true
    broadcast = true  // 启用 broadcast
}
```

### 技术笔记

**为什么 ICE candidates 能传输而 offer 不能？**
- ICE candidates: 232-265 字节，单个 UDP 包，不分片
- Offer SDP: 3778 字节，需要分片，容易丢失

**为什么重传 3 次还是不行？**
- 如果路由器直接丢弃大包，重传也没用
- 如果是 multicast 组管理问题（IGMP），需要时间加入组

**为什么之前 broadcast 版本可能能工作？**
- Broadcast 不需要 IGMP
- Broadcast 通常有更高的路由器优先级
- Broadcast 在简单网络中更可靠
