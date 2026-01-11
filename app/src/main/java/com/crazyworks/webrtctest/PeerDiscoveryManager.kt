package com.crazyworks.webrtctest

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 设备发现管理器 - 使用组播发现局域网内的其他设备
 * 
 * 流程：
 * 1. 加入组播组 (239.255.255.250:19006)
 * 2. 发送 DISCOVER 探测消息
 * 3. 接收 HELLO 响应，维护在线设备列表
 * 4. 定期发送 HELLO 心跳
 * 5. 清理超时离线的设备
 */
class PeerDiscoveryManager(
    private val context: Context,
    private val listener: Listener
) {
    interface Listener {
        fun onPeerDiscovered(peer: PeerInfo)
        fun onPeerUpdated(peer: PeerInfo)
        fun onPeerLost(peer: PeerInfo)
        fun onError(message: String)
    }

    /**
     * 对等节点信息
     */
    data class PeerInfo(
        val nodeId: String,                    // 设备唯一ID
        val name: String,                      // 显示名称
        val ipAddress: String,                 // IP地址
        val port: Int = 9100,                  // 单播信令端口
        val capabilities: List<String>,        // 能力: audio, video, data
        val lastSeen: Long = System.currentTimeMillis()  // 最后心跳时间
    ) {
        fun isAlive(ttlMs: Long = PEER_TIMEOUT_MS): Boolean {
            return System.currentTimeMillis() - lastSeen < ttlMs
        }
    }

    companion object {
        private const val TAG = "PeerDiscovery"
        
        // 组播配置
        private const val MULTICAST_ADDRESS = "239.255.255.250"
        private const val MULTICAST_PORT = 19006
        
        // 协议版本
        private const val PROTOCOL_VERSION = "1.0"
        
        // 消息类型
        private const val MSG_DISCOVER = "DISCOVER"
        private const val MSG_HELLO = "HELLO"
        private const val MSG_BYE = "BYE"
        
        // 时序参数
        private const val HEARTBEAT_INTERVAL_MS = 2000L     // 心跳间隔 2秒
        private const val PEER_TIMEOUT_MS = 6000L           // 超时判定 6秒 (3x心跳)
        private const val CLEANUP_INTERVAL_MS = 3000L       // 清理检查 3秒
        
        private const val MAX_PACKET_SIZE = 2048
    }

    private val executor: ScheduledExecutorService = Executors.newScheduledThreadPool(2)
    private var socket: MulticastSocket? = null
    private val isRunning = AtomicBoolean(false)
    private var multicastLock: WifiManager.MulticastLock? = null
    private var multicastGroup: InetAddress? = null
    
    // 本机信息
    private val localNodeId: String = UUID.randomUUID().toString()
    private val localName: String = android.os.Build.MODEL ?: "Android Device"
    
    // 在线设备表 (nodeId -> PeerInfo)
    private val activePeers = ConcurrentHashMap<String, PeerInfo>()

    /**
     * 启动发现服务
     */
    fun start() {
        if (isRunning.get()) return
        
        executor.execute {
            try {
                Log.d(TAG, "Starting peer discovery...")
                Log.d(TAG, "Local Node ID: $localNodeId")
                Log.d(TAG, "Local Name: $localName")
                
                // 获取组播锁
                val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                multicastLock = wifiManager.createMulticastLock("peer_discovery").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                Log.d(TAG, "Multicast lock acquired")
                
                // 创建组播 socket
                socket = MulticastSocket(MULTICAST_PORT).apply {
                    reuseAddress = true
                    soTimeout = 0
                }
                
                // 加入组播组
                multicastGroup = InetAddress.getByName(MULTICAST_ADDRESS)
                val networkInterface = getWifiNetworkInterface()
                
                if (networkInterface != null) {
                    val group = InetSocketAddress(multicastGroup, MULTICAST_PORT)
                    socket?.joinGroup(group, networkInterface)
                    Log.d(TAG, "Joined multicast group $MULTICAST_ADDRESS:$MULTICAST_PORT on ${networkInterface.displayName}")
                } else {
                    socket?.joinGroup(multicastGroup)
                    Log.d(TAG, "Joined multicast group $MULTICAST_ADDRESS:$MULTICAST_PORT")
                }
                
                isRunning.set(true)
                
                // 启动接收线程
                executor.execute { listenForMessages() }
                
                // 发送初始 DISCOVER
                Thread.sleep(100) // 短暂延迟确保接收线程已启动
                sendDiscover()
                
                // 启动定期心跳
                executor.scheduleAtFixedRate(
                    { sendHeartbeat() },
                    HEARTBEAT_INTERVAL_MS,
                    HEARTBEAT_INTERVAL_MS,
                    TimeUnit.MILLISECONDS
                )
                
                // 启动清理任务
                executor.scheduleAtFixedRate(
                    { cleanupDeadPeers() },
                    CLEANUP_INTERVAL_MS,
                    CLEANUP_INTERVAL_MS,
                    TimeUnit.MILLISECONDS
                )
                
                Log.d(TAG, "Peer discovery started successfully")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start peer discovery", e)
                listener.onError("Failed to start discovery: ${e.message}")
                stop()
            }
        }
    }

    /**
     * 停止发现服务
     */
    fun stop() {
        if (!isRunning.get()) return
        
        isRunning.set(false)
        
        try {
            // 发送 BYE 消息
            sendBye()
            
            // 离开组播组
            if (multicastGroup != null && socket != null) {
                val networkInterface = getWifiNetworkInterface()
                if (networkInterface != null) {
                    val group = InetSocketAddress(multicastGroup, MULTICAST_PORT)
                    socket?.leaveGroup(group, networkInterface)
                } else {
                    socket?.leaveGroup(multicastGroup)
                }
            }
            
            socket?.close()
            socket = null
            
            multicastLock?.release()
            multicastLock = null
            
            activePeers.clear()
            
            Log.d(TAG, "Peer discovery stopped")
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping discovery", e)
        }
        
        executor.shutdown()
    }

    /**
     * 获取当前在线设备列表
     */
    fun getActivePeers(): List<PeerInfo> {
        return activePeers.values.toList()
    }

    /**
     * 发送 DISCOVER 探测消息
     */
    private fun sendDiscover() {
        val message = JSONObject().apply {
            put("type", MSG_DISCOVER)
            put("ver", PROTOCOL_VERSION)
        }
        sendMessage(message)
        Log.d(TAG, "📡 Sent DISCOVER")
    }

    /**
     * 发送 HELLO 心跳消息
     */
    private fun sendHeartbeat() {
        val localIp = getLocalIpAddress()
        val message = JSONObject().apply {
            put("type", MSG_HELLO)
            put("ver", PROTOCOL_VERSION)
            put("nodeId", localNodeId)
            put("name", localName)
            put("caps", JSONArray(listOf("audio", "video", "data")))
            put("unicast", JSONObject().apply {
                put("ip", localIp)
                put("port", 9100)
            })
            put("ts", System.currentTimeMillis())
        }
        sendMessage(message)
        Log.d(TAG, "💓 Sent HELLO heartbeat")
    }

    /**
     * 发送 BYE 离线消息
     */
    private fun sendBye() {
        val message = JSONObject().apply {
            put("type", MSG_BYE)
            put("nodeId", localNodeId)
            put("ts", System.currentTimeMillis())
        }
        sendMessage(message)
        Log.d(TAG, "👋 Sent BYE")
    }

    /**
     * 发送消息到组播组
     */
    private fun sendMessage(message: JSONObject) {
        try {
            val data = message.toString().toByteArray()
            val packet = DatagramPacket(data, data.size, multicastGroup, MULTICAST_PORT)
            socket?.send(packet)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send message", e)
        }
    }

    /**
     * 接收消息循环
     */
    private fun listenForMessages() {
        val buffer = ByteArray(MAX_PACKET_SIZE)
        
        Log.d(TAG, "Started listening for discovery messages...")
        while (isRunning.get()) {
            try {
                val packet = DatagramPacket(buffer, buffer.size)
                socket?.receive(packet)
                
                val data = String(packet.data, 0, packet.length)
                val fromAddress = packet.address.hostAddress ?: ""
                
                handleMessage(data, fromAddress)
            } catch (e: Exception) {
                if (isRunning.get()) {
                    Log.e(TAG, "Error receiving packet", e)
                }
            }
        }
        Log.d(TAG, "Stopped listening for discovery messages")
    }

    /**
     * 处理接收到的消息
     */
    private fun handleMessage(data: String, fromAddress: String) {
        try {
            val json = JSONObject(data)
            val type = json.optString("type")
            
            when (type) {
                MSG_DISCOVER -> {
                    Log.d(TAG, "📥 Received DISCOVER from $fromAddress")
                    // 响应 DISCOVER，发送 HELLO
                    sendHeartbeat()
                }
                
                MSG_HELLO -> {
                    val nodeId = json.optString("nodeId")
                    
                    // 跳过自己的消息
                    if (nodeId == localNodeId) {
                        return
                    }
                    
                    val name = json.optString("name", "Unknown")
                    val unicast = json.optJSONObject("unicast")
                    val ip = unicast?.optString("ip") ?: fromAddress
                    val port = unicast?.optInt("port", 9100) ?: 9100
                    
                    val capsArray = json.optJSONArray("caps")
                    val capabilities = mutableListOf<String>()
                    if (capsArray != null) {
                        for (i in 0 until capsArray.length()) {
                            capabilities.add(capsArray.getString(i))
                        }
                    }
                    
                    val peerInfo = PeerInfo(
                        nodeId = nodeId,
                        name = name,
                        ipAddress = ip,
                        port = port,
                        capabilities = capabilities,
                        lastSeen = System.currentTimeMillis()
                    )
                    
                    val isNew = !activePeers.containsKey(nodeId)
                    activePeers[nodeId] = peerInfo
                    
                    if (isNew) {
                        Log.d(TAG, "🆕 Discovered new peer: $name ($ip)")
                        listener.onPeerDiscovered(peerInfo)
                    } else {
                        Log.d(TAG, "🔄 Updated peer: $name ($ip)")
                        listener.onPeerUpdated(peerInfo)
                    }
                }
                
                MSG_BYE -> {
                    val nodeId = json.optString("nodeId")
                    val peer = activePeers.remove(nodeId)
                    if (peer != null) {
                        Log.d(TAG, "👋 Peer left: ${peer.name} (${peer.ipAddress})")
                        listener.onPeerLost(peer)
                    }
                }
                
                else -> {
                    Log.w(TAG, "Unknown message type: $type")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse message from $fromAddress", e)
        }
    }

    /**
     * 清理超时的设备
     */
    private fun cleanupDeadPeers() {
        val now = System.currentTimeMillis()
        val deadPeers = activePeers.values.filter { 
            now - it.lastSeen > PEER_TIMEOUT_MS 
        }
        
        deadPeers.forEach { peer ->
            activePeers.remove(peer.nodeId)
            Log.d(TAG, "💀 Peer timeout: ${peer.name} (${peer.ipAddress})")
            listener.onPeerLost(peer)
        }
    }

    /**
     * 获取本机 IP 地址
     */
    private fun getLocalIpAddress(): String {
        return try {
            val wifiInterface = getWifiNetworkInterface()
            if (wifiInterface != null) {
                val addresses = wifiInterface.inetAddresses.toList()
                val ipv4Address = addresses.find { addr ->
                    !addr.isLoopbackAddress && 
                    !addr.isLinkLocalAddress &&
                    addr.hostAddress?.contains(':') == false
                }
                ipv4Address?.hostAddress ?: "0.0.0.0"
            } else {
                "0.0.0.0"
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get local IP", e)
            "0.0.0.0"
        }
    }

    /**
     * 获取 WiFi 网络接口
     */
    private fun getWifiNetworkInterface(): NetworkInterface? {
        return try {
            NetworkInterface.getNetworkInterfaces().toList().find { iface ->
                iface.isUp && 
                !iface.isLoopback && 
                (iface.displayName.contains("wlan", ignoreCase = true) || 
                 iface.name.contains("wlan", ignoreCase = true))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get WiFi network interface", e)
            null
        }
    }
}
