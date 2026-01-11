package com.crazyworks.webrtctest

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.MulticastSocket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MulticastSignalingClient(
    private val context: Context,
    private val listener: Listener
) {

    interface Listener {
        fun onMessage(message: JSONObject, from: InetAddress)
        fun onError(message: String)
    }

    private val executor: ExecutorService = Executors.newCachedThreadPool()
    private var socket: MulticastSocket? = null
    private val isRunning = AtomicBoolean(false)
    private var multicastLock: WifiManager.MulticastLock? = null
    private var multicastGroup: InetAddress? = null
    
    // 使用唯一ID来标识本机消息，而不是IP地址
    private val deviceId: String = java.util.UUID.randomUUID().toString()
    
    // 去重：记录最近收到的消息 (deviceId + type + timestamp)
    private val recentMessages = mutableSetOf<String>()
    private val recentMessagesLock = Any()

    fun start() {
        if (isRunning.get()) return
        
        executor.execute {
            try {
                Log.d(TAG, "Device ID: $deviceId")
                
                // Acquire multicast lock to receive broadcast packets on Android
                val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                multicastLock = wifiManager.createMulticastLock("webrtc_broadcast").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                Log.d(TAG, "Multicast lock acquired for broadcast")
                
                // Create socket for broadcast
                socket = MulticastSocket(MULTICAST_PORT).apply {
                    reuseAddress = true
                    soTimeout = 0 // No timeout for blocking receive
                    broadcast = true  // Enable broadcast mode
                }
                
                // Set broadcast address
                multicastGroup = InetAddress.getByName(MULTICAST_ADDRESS)
                
                isRunning.set(true)
                
                Log.d(TAG, "Broadcast signaling started on port $MULTICAST_PORT")
                Log.d(TAG, "Socket bound to: ${socket?.localAddress}:${socket?.localPort}")
                listenForMessages()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start multicast signaling", e)
                listener.onError("Failed to start: ${e.message}")
                close()
            }
        }
    }

    fun send(message: JSONObject, target: InetAddress? = null) {
        if (!isRunning.get()) {
            Log.w(TAG, "Cannot send message, client not running")
            return
        }
        
        executor.execute {
            try {
                // 添加设备ID到消息中，用于过滤自己的消息
                message.put("_deviceId", deviceId)
                
                val data = message.toString().toByteArray()
                val msgType = message.optString("type")
                val destination = target ?: multicastGroup
                if (destination == null) {
                    Log.w(TAG, "No destination available for message type=$msgType")
                    return@execute
                }
                
                // 对于大型消息（offer/answer），发送多次以提高可靠性
                val sendCount = when {
                    target != null -> 1
                    msgType == "offer" || msgType == "answer" -> 3
                    else -> 1
                }
                val destinationLabel = target?.hostAddress ?: MULTICAST_ADDRESS
                
                repeat(sendCount) { attempt ->
                    val packet = DatagramPacket(data, data.size, destination, MULTICAST_PORT)
                    socket?.send(packet)
                    
                    if (sendCount > 1) {
                        Log.d(
                            TAG,
                            "Multicast sent (${attempt + 1}/$sendCount): type=$msgType, size=${data.size} bytes to $destinationLabel:$MULTICAST_PORT"
                        )
                        // 短暂延迟避免网络拥塞
                        if (attempt < sendCount - 1) {
                            Thread.sleep(50)
                        }
                    } else {
                        Log.d(
                            TAG,
                            if (target != null) {
                                "Direct send: type=$msgType, size=${data.size} bytes to ${target.hostAddress}:$MULTICAST_PORT"
                            } else {
                                "Multicast sent: type=$msgType, size=${data.size} bytes to $MULTICAST_ADDRESS:$MULTICAST_PORT"
                            }
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to send multicast", e)
                listener.onError("Failed to send: ${e.message}")
            }
        }
    }

    fun close() {
        isRunning.set(false)
        executor.execute {
            try {
                socket?.close()
                socket = null
                multicastLock?.release()
                multicastLock = null
                Log.d(TAG, "Broadcast signaling closed, lock released")
            } catch (e: Exception) {
                Log.e(TAG, "Error closing socket", e)
            }
        }
        executor.shutdown()
    }

    private fun listenForMessages() {
        val buffer = ByteArray(MAX_PACKET_SIZE)
        
        Log.d(TAG, "Starting to listen for multicast messages... (Device ID: $deviceId)")
        Log.d(TAG, "Socket info: localPort=${socket?.localPort}, localAddress=${socket?.localAddress}")
        
        while (isRunning.get()) {
            try {
                val packet = DatagramPacket(buffer, buffer.size)
                socket?.receive(packet)
                
                val data = String(packet.data, 0, packet.length)
                val fromAddress = packet.address
                val fromIp = fromAddress.hostAddress ?: ""
                
                Log.d(TAG, "📦 Raw packet from $fromIp (port=${packet.port}), size=${packet.length} bytes")
                
                try {
                    val json = JSONObject(data)
                    val msgDeviceId = json.optString("_deviceId", "")
                    val msgType = json.optString("type", "unknown")
                    
                    Log.d(TAG, "📥 Parsed message: type=$msgType, deviceId=$msgDeviceId, from=$fromIp")
                    
                    // Skip messages from ourselves using device ID
                    if (msgDeviceId.isNotEmpty() && msgDeviceId == deviceId) {
                        Log.d(TAG, "⚠️ Skipping message from self (deviceId=$deviceId)")
                        continue
                    }
                    
                    if (msgDeviceId.isEmpty()) {
                        Log.w(TAG, "⚠️ Message has no deviceId - might be from old version or different app")
                    }
                    
                    // 去重：对于 offer/answer 消息，检查是否最近已经处理过
                    val isDuplicate = if (msgType == "offer" || msgType == "answer") {
                        val messageKey = "$msgDeviceId:$msgType:${json.optString("sdp", "").take(50)}"
                        synchronized(recentMessagesLock) {
                            val duplicate = recentMessages.contains(messageKey)
                            if (!duplicate) {
                                recentMessages.add(messageKey)
                                // 保持集合大小在合理范围内
                                if (recentMessages.size > 10) {
                                    recentMessages.clear()
                                }
                            }
                            duplicate
                        }
                    } else {
                        false
                    }
                    
                    if (isDuplicate) {
                        Log.d(TAG, "⚠️ Skipping duplicate $msgType from $fromIp")
                        continue
                    }
                    
                    Log.d(TAG, "✅ Forwarding message to listener: type=$msgType from $fromIp")
                    
                    // 移除内部字段后再传递给监听器
                    json.remove("_deviceId")
                    listener.onMessage(json, fromAddress)
                } catch (e: Exception) {
                    Log.w(TAG, "❌ Invalid JSON received from $fromIp: ${data.take(100)}", e)
                }
            } catch (e: Exception) {
                if (isRunning.get()) {
                    Log.e(TAG, "Error receiving packet", e)
                }
            }
        }
        Log.d(TAG, "Stopped listening for multicast messages")
    }


    companion object {
        private const val TAG = "MulticastSignaling"
        private const val MULTICAST_ADDRESS = "255.255.255.255" // Broadcast - more reliable for large packets
        private const val MULTICAST_PORT = 8989
        private const val MAX_PACKET_SIZE = 65507 // Max UDP packet size
    }
}
