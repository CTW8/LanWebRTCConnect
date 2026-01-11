# 设备发现UI集成完成

## 概述
已完成局域网WebRTC应用的设备发现UI集成。应用现在分为两个阶段：
1. **设备发现阶段**：通过多播发现局域网中的其他设备
2. **通话阶段**：选择设备后建立WebRTC连接进行视频通话

## 架构设计

### 双层网络架构
- **发现层**：使用多播 (239.255.255.250:19006) 进行设备发现
  - 小数据包（~200字节HELLO消息）
  - 2秒心跳间隔
  - 6秒超时（3倍心跳）
  
- **信令层**：使用广播 (255.255.255.255:8989) 进行WebRTC信令
  - 处理大数据包（3.7KB SDP offer/answer）
  - 广播对大包传输更可靠
  - 3次重试机制（50ms间隔）

### 为什么采用这种架构？
经过调试发现：
- 多播对小数据包（ICE候选，232-265字节）工作良好
- 多播对大数据包（SDP offer，3778字节）在某些网络环境下不可靠
- 广播对大数据包传输更稳定
- 因此：发现使用多播，信令使用广播

## 核心组件

### 1. PeerDiscoveryManager.kt
设备发现管理器，负责：
- 发送和接收DISCOVER/HELLO/BYE消息
- 维护活跃设备列表（ConcurrentHashMap）
- 自动清理超时设备（6秒未收到心跳）
- 通过Listener回调通知UI更新

**关键方法**：
```kotlin
start()              // 启动发现，加入多播组，发送DISCOVER，启动心跳
stop()               // 停止发现，发送BYE，离开多播组
getActivePeers()     // 获取当前活跃设备列表
sendHeartbeat()      // 广播HELLO消息（2秒间隔）
cleanupDeadPeers()   // 清理超时设备（3秒间隔检查）
```

### 2. PeerAdapter.kt
RecyclerView适配器，显示设备列表：
- 使用DiffUtil高效更新
- 显示设备名称、IP地址和能力
- 点击设备触发回调

### 3. MainActivity集成

#### 新增属性
```kotlin
private lateinit var discoveryManager: PeerDiscoveryManager
private lateinit var peerAdapter: PeerAdapter
private var selectedPeer: PeerDiscoveryManager.PeerInfo? = null
```

#### 关键方法
- `setupDeviceDiscovery()`: 初始化发现管理器和RecyclerView
- `refreshPeerList()`: 更新设备列表UI
- `onPeerSelected()`: 处理设备选择，切换到通话界面
- `showDeviceListUI()`: 显示设备列表界面
- `showCallUI()`: 显示通话界面

#### UI状态转换
1. **启动时**：显示设备列表，隐藏视频视图
2. **选择设备后**：切换到通话界面，自动发起呼叫
3. **收到来电时**：自动切换到通话界面
4. **挂断后**：返回设备列表界面

## 协议定义

### 发现协议（多播 239.255.255.250:19006）

**DISCOVER消息**（请求设备列表）：
```json
{
  "type": "DISCOVER",
  "ver": "1.0",
  "nodeId": "uuid",
  "ts": 1234567890
}
```

**HELLO消息**（设备心跳）：
```json
{
  "type": "HELLO",
  "ver": "1.0",
  "nodeId": "uuid",
  "name": "Android设备名称",
  "caps": "video,audio",
  "unicast": "192.168.1.100",
  "port": 8989,
  "ts": 1234567890
}
```

**BYE消息**（设备离线）：
```json
{
  "type": "BYE",
  "ver": "1.0",
  "nodeId": "uuid",
  "ts": 1234567890
}
```

### 信令协议（广播 255.255.255.255:8989）

所有消息都带有`_deviceId`字段用于过滤自己的消息：
- `offer`: WebRTC SDP offer
- `answer`: WebRTC SDP answer
- `candidate`: ICE候选
- `bye`: 挂断通话

## UI布局

### activity_main.xml
- **deviceListPanel**: 设备列表面板（LinearLayout）
  - discoveryStatusText: 状态文本（"正在搜索设备..."或"发现X台设备"）
  - deviceListRecyclerView: 设备列表
  - emptyDeviceListText: 空状态提示
  
- **视频视图**：通话时显示
  - remoteVideoView: 远程视频
  - localVideoView: 本地预览
  - statusTextView: 通话状态
  - controlPanel: 控制按钮

### item_peer.xml
设备列表项布局：
- peerNameText: 设备名称（粗体）
- peerInfoText: IP地址 + 能力标签

## 使用流程

1. **应用启动**：
   - 请求摄像头和麦克风权限
   - 初始化WebRTC引擎
   - 启动设备发现
   - 显示设备列表界面

2. **发现设备**：
   - 发送DISCOVER请求
   - 接收其他设备的HELLO响应
   - 更新设备列表（每2秒自动刷新）
   - 自动移除6秒无心跳的设备

3. **发起通话**：
   - 点击设备列表中的设备
   - 切换到通话界面
   - 自动发起WebRTC连接
   - 通过广播发送offer

4. **接收来电**：
   - 收到对方的offer
   - 自动切换到通话界面
   - 自动接听并发送answer

5. **通话中**：
   - 显示双方视频
   - 可切换摄像头
   - 可静音麦克风
   - 点击挂断按钮结束通话

6. **挂断后**：
   - 返回设备列表界面
   - 继续发现新设备
   - 可再次发起通话

## 关键特性

### 消息过滤
每个设备实例有唯一UUID：
- 多播/广播消息带有`_deviceId`字段
- 接收时过滤掉自己发送的消息
- 避免自己连接自己的问题

### 消息去重
大消息（offer/answer）可能被多次接收：
- 维护recentMessages集合
- 基于消息内容哈希去重
- 防止重复处理同一条SDP消息

### Glare处理
双方同时发起呼叫的处理：
- 检测到glare时，重置本地呼叫状态
- 接受对方的offer，作为answerer响应
- 确保连接成功建立

### 重试机制
Offer/Answer发送3次（50ms间隔）：
- 提高大包传输可靠性
- 处理网络瞬时丢包
- 增加连接成功率

## 测试建议

### 单设备测试
1. 安装APK到设备
2. 检查设备列表是否正常显示（应该看到自己）
3. 检查日志输出是否正常

### 双设备测试
1. 安装APK到两台设备（同一局域网）
2. 两台设备都应该看到对方
3. A点击B，应该自动建立连接
4. 检查视频是否正常显示
5. 测试挂断后是否回到设备列表
6. 测试切换摄像头、静音等功能

### 多设备测试
1. 3台以上设备
2. 检查设备列表是否显示所有设备
3. 测试设备离线后是否自动移除（6秒超时）
4. 测试多次连接不同设备

### 网络异常测试
1. 测试WiFi信号弱的情况
2. 测试路由器禁用多播的情况
3. 测试快速开关WiFi的恢复能力

## 已知限制

1. **点对点连接**：当前只支持1对1通话，不支持多方通话
2. **局域网限制**：仅支持同一局域网，无TURN服务器支持
3. **Android限制**：需要WiFi网络，移动数据网络不支持多播
4. **路由器依赖**：部分路由器可能屏蔽多播或广播

## 下一步优化建议

1. **信令服务器**：添加WebSocket信令服务器支持跨网络通话
2. **TURN服务器**：添加TURN服务器支持NAT穿透
3. **群组通话**：支持多方视频会议
4. **聊天功能**：添加文本消息传输
5. **文件传输**：利用DataChannel传输文件
6. **网络质量指示**：显示实时网络质量和带宽
7. **录制功能**：支持通话录制
8. **美颜滤镜**：添加视频美颜效果

## 构建和运行

```bash
# 构建APK
./gradlew assembleDebug

# 安装到设备
adb install -r app/build/outputs/apk/debug/app-debug.apk

# 查看日志
adb logcat | grep -E "(MainActivity|PeerDiscovery|MulticastSignaling)"
```

## 故障排查

### 设备列表为空
- 检查WiFi是否连接
- 检查是否授予了网络权限
- 查看logcat是否有错误信息
- 确认路由器支持多播（239.0.0.0/8）

### 无法建立连接
- 检查是否授予摄像头和麦克风权限
- 查看logcat查找offer/answer消息
- 确认路由器支持广播（255.255.255.255）
- 检查防火墙设置

### 视频卡顿
- 检查WiFi信号强度
- 降低视频分辨率或帧率
- 检查CPU占用率

### 应用崩溃
- 查看logcat崩溃堆栈
- 检查是否有内存泄漏
- 确认WebRTC库版本兼容性
