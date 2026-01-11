# Offer 传输问题诊断

## 当前状态
- ✅ 两台设备在同一网段（192.168.5.x）
- ✅ 设备1（192.168.5.9）正确发送 offer
- ✅ 设备2（192.168.5.22）发送 ICE candidates
- ❌ 设备2 **没有收到** 设备1 的 offer
- ❌ 因此设备2 没有发送 answer

## 可能的原因

### 1. 时序问题
设备2 在设备1 发送 offer 时还没有完全启动 multicast 监听。

**验证方法**：
- 先启动两台设备的应用
- 等待 2-3 秒确保都已就绪
- 然后点击呼叫按钮

### 2. Multicast 消息丢失
大型消息（3775 字节的 offer）可能在 multicast 传输中丢失。

**验证方法**：
```bash
# 在电脑上监听 multicast
socat UDP4-RECV:8989,ip-add-membership=239.255.255.250:0.0.0.0,reuseaddr,fork - | tee multicast.log

# 点击呼叫后检查是否收到完整的 offer JSON
```

### 3. 防火墙/路由器过滤
某些路由器可能会过滤或限制 multicast 流量。

**解决方案**：
- 使用更小的 TTL（已设置为 1）
- 或者改用 broadcast（255.255.255.255）

### 4. Android WiFi 优化
某些 Android 设备在息屏或省电模式下会限制 multicast 接收。

**解决方案**：
- 保持屏幕常亮
- 禁用省电模式
- 确保应用在前台运行

## 建议的解决方案

### 方案1：添加 Offer 重传
在发送 offer 后，如果 5 秒内没有收到 answer，重新发送 offer。

### 方案2：添加 "Ready" 信标
设备启动后定期发送小的 "ready" 消息，确认可以接收 offer。

### 方案3：改为双向 Offer
两台设备都主动发送 offer，使用 Glare 处理机制解决冲突。

### 方案4：改用 Broadcast
如果 multicast 不可靠，回退到 broadcast（255.255.255.255）。

## 立即测试步骤

1. **在两台设备上都查看日志**：
   ```bash
   adb -s <设备1> logcat | grep -E "(MulticastSignaling|MainActivity)" > device1.log
   adb -s <设备2> logcat | grep -E "(MulticastSignaling|MainActivity)" > device2.log
   ```

2. **先启动设备2（接收方）**
3. **等待 3 秒**
4. **再启动设备1（发起方）的呼叫**
5. **对比两份日志**

预期结果：
- 设备1 日志应该有：`Multicast sent: type=offer`
- 设备2 日志应该有：`📦 Raw packet... type=offer` 和 `✅ Forwarding message to listener: type=offer`

如果设备2 没有收到，说明是网络层问题，需要切换到 broadcast。
