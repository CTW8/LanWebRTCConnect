package com.crazyworks.webrtctest

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.crazyworks.webrtctest.databinding.ActivityMainBinding
import org.json.JSONObject
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.SessionDescription
import org.webrtc.SurfaceViewRenderer
import java.net.InetAddress

class MainActivity : AppCompatActivity(), RtcClient.StateListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var rtcClient: RtcClient
    private lateinit var eglBase: EglBase
    private lateinit var signalingClient: MulticastSignalingClient
    private lateinit var discoveryManager: PeerDiscoveryManager
    private lateinit var peerAdapter: PeerAdapter
    private lateinit var networkMonitor: NetworkMonitor
    private lateinit var audioManager: CallAudioManager
    private lateinit var statsCollector: CallStatsCollector

    private var wakeLock: PowerManager.WakeLock? = null

    private val localDeviceName: String by lazy {
        Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android Device"
    }

    private var isCallActive = false
    private var remotePeerAddress: InetAddress? = null
    private var hasInitiatedCall = false
    private var selectedPeer: PeerDiscoveryManager.PeerInfo? = null
    
    private var connectionTimeoutRunnable: Runnable? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    private val requiredPermissions = arrayOf(
        Manifest.permission.CAMERA,
        Manifest.permission.RECORD_AUDIO
    )

    private val requestPermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val granted = result.values.all { it }
            if (granted) {
                initializeWebRTC()
            } else {
                showPermissionError()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (hasAllPermissions()) {
            initializeWebRTC()
        } else {
            requestPermissionsLauncher.launch(requiredPermissions)
        }
    }

    private fun initializeWebRTC() {
        eglBase = EglBase.create()
        rtcClient = RtcClient(this, eglBase, this)
        
        // 初始化音频管理器
        audioManager = CallAudioManager(this)

        // 初始化统计收集器
        statsCollector = CallStatsCollector(object : CallStatsCollector.StatsListener {
            override fun onStatsUpdated(stats: CallStatsCollector.CallStats) {
                runOnUiThread {
                    updateCallStats(stats)
                }
            }
        })

        // 初始化网络监控
        networkMonitor = NetworkMonitor(this, object : NetworkMonitor.NetworkStateListener {
            override fun onWifiConnected() {
                runOnUiThread {
                    Log.d(TAG, "WiFi connected")
                    Toast.makeText(this@MainActivity, "WiFi已连接", Toast.LENGTH_SHORT).show()
                }
            }

            override fun onWifiDisconnected() {
                runOnUiThread {
                    Log.w(TAG, "WiFi disconnected - ending call if active")
                    Toast.makeText(
                        this@MainActivity,
                        "WiFi已断开，通话将结束",
                        Toast.LENGTH_LONG
                    ).show()
                    if (isCallActive) {
                        endCall(notifyRemote = false)
                    }
                }
            }

            override fun onNetworkQualityChanged(quality: NetworkMonitor.NetworkQuality) {
                runOnUiThread {
                    updateNetworkQualityIndicator(quality)
                }
            }
        })
        networkMonitor.startMonitoring()

        rtcClient.attachSignaling(object : RtcClient.SignalingMessenger {
            override fun sendOffer(description: SessionDescription) {
                sendSignalingMessage("offer", JSONObject().put("sdp", description.description))
            }

            override fun sendAnswer(description: SessionDescription) {
                sendSignalingMessage("answer", JSONObject().put("sdp", description.description))
            }

            override fun sendIceCandidate(candidate: IceCandidate) {
                sendSignalingMessage(
                    "candidate",
                    JSONObject()
                        .put("sdpMid", candidate.sdpMid)
                        .put("sdpMLineIndex", candidate.sdpMLineIndex)
                        .put("sdp", candidate.sdp)
                )
            }

            override fun sendHangup() {
                sendSignalingMessage("bye")
            }
        })

        signalingClient = MulticastSignalingClient(this, object : MulticastSignalingClient.Listener {
            override fun onMessage(message: JSONObject, from: InetAddress) {
                runOnUiThread {
                    handleSignalingMessage(message, from)
                }
            }

            override fun onError(message: String) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
                }
            }
        })

        // 初始化设备发现
        setupDeviceDiscovery()

        setupListeners()
        
        // 先显示设备列表界面，再初始化视频（避免 Surface 创建后立即被隐藏）
        showDeviceListUI()
        
        // 延迟绑定渲染器和启动预览，确保在需要时才初始化
        // 这样可以避免在设备列表界面浪费资源
        signalingClient.start()
    }
    
    private fun initializeVideoRenderers(onComplete: (() -> Unit)? = null) {
        // 只在第一次需要时初始化视频渲染器
        if (localRenderer != null) {
            onComplete?.invoke()
            return
        }
        
        Log.d(TAG, "Initializing video renderers - making views visible first")
        binding.callOverlayContainer.visibility = View.VISIBLE
        binding.remoteVideoView.visibility = View.VISIBLE
        binding.localVideoCard.visibility = View.VISIBLE

        // 简单延迟等待Surface创建完成
        binding.localVideoView.postDelayed({
            Log.d(TAG, "✅ Surfaces should be ready now, initializing renderers")
            initializeRenderersInternal(onComplete)
        }, 100) // 100ms足够让Surface创建完成
    }
    
    private fun initializeRenderersInternal(onComplete: (() -> Unit)? = null) {
        Log.d(TAG, "🎬 Both surfaces ready - binding renderers and starting preview")
        rtcClient.bindRenderers(binding.localVideoView, binding.remoteVideoView)
        rtcClient.startLocalPreview()
        localRenderer = binding.localVideoView
        remoteRenderer = binding.remoteVideoView
        
        // 初始化完成，调用回调
        onComplete?.invoke()
    }
    
    private var localRenderer: SurfaceViewRenderer? = null
    private var remoteRenderer: SurfaceViewRenderer? = null
    
    private fun setupDeviceDiscovery() {
        // 设置 RecyclerView
        peerAdapter = PeerAdapter { peer ->
            onPeerSelected(peer)
        }
        binding.deviceListRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = peerAdapter
        }
        
        // 初始化发现管理器
        discoveryManager = PeerDiscoveryManager(this, object : PeerDiscoveryManager.Listener {
            override fun onPeerDiscovered(peer: PeerDiscoveryManager.PeerInfo) {
                runOnUiThread {
                    Log.d(TAG, "Peer discovered: ${peer.name} (${peer.ipAddress})")
                    refreshPeerList()
                }
            }

            override fun onPeerUpdated(peer: PeerDiscoveryManager.PeerInfo) {
                runOnUiThread {
                    refreshPeerList()
                }
            }

            override fun onPeerLost(peer: PeerDiscoveryManager.PeerInfo) {
                runOnUiThread {
                    Log.d(TAG, "Peer lost: ${peer.name}")
                    refreshPeerList()
                }
            }

            override fun onError(message: String) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
                }
            }
        })
        
        // 启动发现
        discoveryManager.start()
    }
    
    private fun refreshPeerList() {
        val peers = discoveryManager.getActivePeers()
        peerAdapter.submitList(peers)
        
        // 更新状态文本
        binding.discoveryStatusText.text = if (peers.isEmpty()) {
            "正在搜索设备..."
        } else {
            "发现 ${peers.size} 台设备"
        }
        
        // 更新空状态显示
        binding.emptyDeviceListText.visibility = if (peers.isEmpty()) View.VISIBLE else View.GONE
        binding.deviceListRecyclerView.visibility = if (peers.isEmpty()) View.GONE else View.VISIBLE
    }
    
    private fun onPeerSelected(peer: PeerDiscoveryManager.PeerInfo) {
        selectedPeer = peer
        Log.d(TAG, "Peer selected: ${peer.name} (${peer.ipAddress})")
        val address = resolveInetAddress(peer.ipAddress)
        if (address == null) {
            Toast.makeText(this, "无法解析 ${peer.ipAddress}", Toast.LENGTH_SHORT).show()
            return
        }
        setRemotePeer(address, peer.name)
        
        // 显示提示
        Toast.makeText(this, "正在呼叫 ${peer.name}...", Toast.LENGTH_SHORT).show()
        
        // 切换到通话界面
        showCallUI()
        
        // 初始化视频渲染器（如果还没初始化），完成后开始通话
        if (localRenderer != null) {
            // 已经初始化过，但视图刚从INVISIBLE变为VISIBLE，Surface需要重新创建
            // 等待100ms确保Surface准备好
            Log.d(TAG, "Renderers exist, waiting for surfaces to recreate...")
            binding.localVideoView.postDelayed({
                Log.d(TAG, "✅ Surfaces recreated, starting call now")
                startCall()
            }, 100)
        } else {
            // 首次初始化，等待Surface创建完成后再开始通话
            initializeVideoRenderers {
                Log.d(TAG, "✅ Renderers initialized, starting call now")
                startCall()
            }
        }
    }
    
    private fun showDeviceListUI() {
        binding.deviceListPanel.visibility = View.VISIBLE
        binding.remoteVideoView.visibility = View.GONE
        binding.callOverlayContainer.visibility = View.GONE
    }
    
    private fun showCallUI() {
        Log.d(TAG, "🎬 Showing call UI - hiding device list, showing video views")
        binding.deviceListPanel.visibility = View.GONE
        
        // Show remote video (full screen)
        binding.remoteVideoView.visibility = View.VISIBLE

        // Show call overlay with controls
        binding.callOverlayContainer.visibility = View.VISIBLE

        // Show status and controls - 确保控制按钮立即可见
        binding.callInfoContainer.visibility = View.VISIBLE
        binding.controlPanel.visibility = View.VISIBLE
        binding.localVideoCard.visibility = View.VISIBLE

        // Ensure overlay controls stay above the video SurfaceView
        binding.callOverlayContainer.bringToFront()
        binding.callInfoContainer.bringToFront()
        binding.controlPanel.bringToFront()
        binding.localVideoCard.bringToFront()

        // 启用挂断按钮
        binding.hangUpButton.isEnabled = true

        updateRemotePeerUi()
        updateStatusText("正在连接到 ${selectedPeer?.name}...")

        Log.d(TAG, "🎬 Call UI displayed with controls visible")
    }

    override fun onDestroy() {
        super.onDestroy()
        networkMonitor.stopMonitoring()
        statsCollector.stopCollecting()
        audioManager.stopCallAudio()
        discoveryManager.stop()
        signalingClient.close()
        rtcClient.release()
        eglBase.release()
    }

    override fun onStateChanged(state: RtcClient.CallState) {
        updateUiForState(state)
    }

    override fun onError(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun setupListeners() {
        binding.startCallButton.setOnClickListener {
            if (!isCallActive) {
                startCall()
            }
        }

        binding.hangUpButton.setOnClickListener {
            endCall()
        }

        binding.switchCameraButton.setOnClickListener {
            rtcClient.switchCamera()
        }

        // New FAB microphone button
        var isMicOn = true
        binding.microphoneButton.setOnClickListener {
            isMicOn = !isMicOn
            rtcClient.setMicrophoneEnabled(isMicOn)
            audioManager.setMute(!isMicOn)

            // Update button appearance
            binding.microphoneButton.backgroundTintList = if (isMicOn) {
                android.content.res.ColorStateList.valueOf(0xFF4CAF50.toInt())
            } else {
                android.content.res.ColorStateList.valueOf(0xFF757575.toInt())
            }
            binding.microphoneLabel.text = if (isMicOn) "Mute" else "Unmute"
        }

        // New FAB speaker button
        var isSpeakerOn = true
        binding.speakerButton.setOnClickListener {
            isSpeakerOn = !isSpeakerOn
            audioManager.setSpeakerphoneOn(isSpeakerOn)

            // Update button appearance
            binding.speakerButton.backgroundTintList = if (isSpeakerOn) {
                android.content.res.ColorStateList.valueOf(0xFF2196F3.toInt())
            } else {
                android.content.res.ColorStateList.valueOf(0xFF757575.toInt())
            }
            binding.speakerLabel.text = if (isSpeakerOn) "Speaker" else "Earpiece"
        }
        
        // Keep old toggles for compatibility (hidden)
        binding.microphoneToggle.isChecked = true
        binding.speakerToggle.isChecked = true
        binding.hangUpButton.isEnabled = false
    }

    private fun startCall() {
        Log.d(TAG, "Starting call - initiating WebRTC connection")
        val targetAddress = remotePeerAddress
        if (targetAddress == null) {
            Toast.makeText(this, "未选择可呼叫的设备", Toast.LENGTH_SHORT).show()
            return
        }

        // 检查WiFi连接
        if (!networkMonitor.isWifiConnected()) {
            Toast.makeText(this, "未连接WiFi，无法建立通话", Toast.LENGTH_LONG).show()
            return
        }

        isCallActive = true
        hasInitiatedCall = true

        // 更新UI状态
        binding.startCallButton.isEnabled = false
        binding.hangUpButton.isEnabled = true
        binding.controlPanel.visibility = View.VISIBLE  // 确保控制面板可见

        updateStatusText("正在呼叫 ${selectedPeer?.name ?: targetAddress.hostAddress}...")

        // 保持屏幕常亮
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // 获取唤醒锁，防止CPU休眠
        acquireWakeLock()

        // 启动音频管理
        audioManager.startCallAudio()

        // 启动连接超时检测（15秒）
        startConnectionTimeout()
        
        // Start the call which will broadcast the offer
        rtcClient.startCallAsInitiator()
        Log.d(TAG, "Call initiated, waiting for peer response")
    }
    
    private fun startConnectionTimeout() {
        // 取消之前的超时检测
        cancelConnectionTimeout()
        
        // 15秒后检查是否已连接
        connectionTimeoutRunnable = Runnable {
            if (isCallActive && rtcClient.getCurrentState() != RtcClient.CallState.CONNECTED) {
                Log.w(TAG, "⏰ Connection timeout - peer did not respond")
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "连接超时\n\n对端设备 ${selectedPeer?.name} 没有响应\n请确保对端应用正在运行",
                        Toast.LENGTH_LONG
                    ).show()
                    endCall()
                }
            }
        }
        handler.postDelayed(connectionTimeoutRunnable!!, 15000)
    }
    
    private fun cancelConnectionTimeout() {
        connectionTimeoutRunnable?.let {
            handler.removeCallbacks(it)
            connectionTimeoutRunnable = null
        }
    }

    private fun endCall(notifyRemote: Boolean = true) {
        Log.d(TAG, "Ending call (notifyRemote=$notifyRemote)")
        
        // 取消连接超时检测
        cancelConnectionTimeout()
        
        // 停止统计收集
        statsCollector.stopCollecting()

        // 停止音频管理
        audioManager.stopCallAudio()

        // 释放唤醒锁
        releaseWakeLock()

        // 清除屏幕常亮标志
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val shouldSendHangup = notifyRemote && remotePeerAddress != null
        isCallActive = false
        hasInitiatedCall = false
        binding.startCallButton.isEnabled = true
        binding.hangUpButton.isEnabled = false
        rtcClient.endCall(sendHangup = shouldSendHangup)
        
        // 返回设备列表界面
        showDeviceListUI()
        selectedPeer = null
        setRemotePeer(null)
    }

    private fun handleSignalingMessage(message: JSONObject, from: InetAddress) {
        val type = message.optString("type")
        Log.d(TAG, "Handling message type: $type from ${from.hostAddress}")
        Log.d(TAG, "Current state: isCallActive=$isCallActive, hasInitiatedCall=$hasInitiatedCall, remotePeerAddress=$remotePeerAddress")
        val nameHint = message.optString("fromName").takeIf { it.isNotBlank() }
        
        when (type) {
            "offer" -> {
                Log.d(TAG, "Received offer from ${from.hostAddress}")
                
                // Handle glare: both sides called at the same time
                if (hasInitiatedCall) {
                    Log.w(TAG, "⚠️ Glare detected! Both sides initiated a call.")
                    Log.d(TAG, "Resetting our call and accepting remote offer as answerer")
                    // Reset our outgoing call state
                    rtcClient.endCall(sendHangup = false)
                    hasInitiatedCall = false
                }
                
                val sdp = message.optString("sdp")
                if (sdp.isEmpty()) {
                    Log.e(TAG, "Received offer without SDP")
                    return
                }
                setRemotePeer(from, nameHint)
                
                if (!isCallActive) {
                    // Auto-accept incoming call
                    Log.d(TAG, "Auto-accepting incoming call")
                    
                    isCallActive = true

                    // 更新UI状态
                    binding.startCallButton.isEnabled = false
                    binding.hangUpButton.isEnabled = true
                    binding.controlPanel.visibility = View.VISIBLE

                    // 切换到通话界面
                    showCallUI()
                    updateStatusText("来自 ${selectedPeer?.name ?: from.hostAddress} 的呼叫")

                    // 保持屏幕常亮
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    acquireWakeLock()
                    audioManager.startCallAudio()

                    // 启动连接超时检测
                    startConnectionTimeout()

                    // 初始化视频渲染器，完成后再处理offer
                    if (localRenderer != null) {
                        // 已经初始化过，等待Surface重建
                        Log.d(TAG, "Renderers exist, waiting for surfaces before processing offer...")
                        binding.localVideoView.postDelayed({
                            Log.d(TAG, "✅ Surfaces ready, processing offer now")
                            rtcClient.handleRemoteOffer(SessionDescription(SessionDescription.Type.OFFER, sdp))
                        }, 100)
                    } else {
                        // 首次初始化
                        initializeVideoRenderers {
                            Log.d(TAG, "✅ Renderers initialized, processing offer now")
                            rtcClient.handleRemoteOffer(SessionDescription(SessionDescription.Type.OFFER, sdp))
                        }
                    }
                } else {
                    // 通话已活动，直接处理offer
                    Log.d(TAG, "Processing remote offer SDP (${sdp.length} chars)")
                    setRemotePeer(from, nameHint)
                    rtcClient.handleRemoteOffer(SessionDescription(SessionDescription.Type.OFFER, sdp))
                }
            }
            "answer" -> {
                Log.d(TAG, "Received answer from ${from.hostAddress}")
                
                if (!hasInitiatedCall) {
                    Log.w(TAG, "⚠️ Received answer but we didn't initiate a call - ignoring")
                    return
                }
                
                setRemotePeer(from, nameHint)
                
                val sdp = message.optString("sdp")
                if (sdp.isNotEmpty()) {
                    Log.d(TAG, "Processing remote answer SDP (${sdp.length} chars)")
                    rtcClient.handleRemoteAnswer(SessionDescription(SessionDescription.Type.ANSWER, sdp))
                } else {
                    Log.e(TAG, "Received answer without SDP")
                }
            }
            "candidate" -> {
                Log.d(TAG, "Received ICE candidate from ${from.hostAddress}")
                setRemotePeer(from, nameHint)
                val sdpMid = message.optString("sdpMid")
                val mLineIndex = message.optInt("sdpMLineIndex")
                val sdp = message.optString("sdp")
                if (sdpMid.isNotEmpty() && sdp.isNotEmpty()) {
                    Log.d(TAG, "📥 Remote ICE candidate: $sdpMid")
                    Log.d(TAG, "   SDP: ${sdp.substringBefore(" generation")}")

                    // 检查是否是10.x.x.x的候选
                    if (sdp.contains(" 10.")) {
                        Log.w(TAG, "⚠️ Remote sent 10.x.x.x candidate, they may have VPN enabled!")
                        Log.w(TAG, "   This may cause connection failure")
                    }

                    rtcClient.addRemoteIceCandidate(IceCandidate(sdpMid, mLineIndex, sdp))
                } else {
                    Log.e(TAG, "Received incomplete ICE candidate")
                }
            }
            "bye" -> {
                Log.d(TAG, "Received bye from ${from.hostAddress}")
                setRemotePeer(from, nameHint)
                if (from == remotePeerAddress) {
                    runOnUiThread {
                        endCall(notifyRemote = false)
                        Toast.makeText(this, "Peer disconnected", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            else -> {
                Log.w(TAG, "Unknown message type: $type")
            }
        }
    }

    private fun sendSignalingMessage(
        type: String,
        payload: JSONObject? = null,
        targetOverride: InetAddress? = null
    ) {
        val wrapper = JSONObject().put("type", type).put("fromName", localDeviceName)
        payload?.let {
            val keys = it.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                wrapper.put(key, it.get(key))
            }
        }
        val target = targetOverride ?: remotePeerAddress
        if (target == null) {
            Log.w(TAG, "Sending $type without remote target, falling back to broadcast")
        }
        signalingClient.send(wrapper, target)
    }

    private fun resolveInetAddress(ipAddress: String): InetAddress? {
        return try {
            InetAddress.getByName(ipAddress)
        } catch (error: Exception) {
            Log.e(TAG, "Failed to resolve IP: $ipAddress", error)
            null
        }
    }

    private fun setRemotePeer(address: InetAddress?, nameHint: String? = null) {
        remotePeerAddress = address
        if (address == null) {
            updateRemotePeerUi()
            return
        }
        val ip = address.hostAddress ?: "0.0.0.0"
        val matchedPeer = if (::discoveryManager.isInitialized) {
            discoveryManager.getActivePeers().find { it.ipAddress == ip }
        } else {
            null
        }
        if (matchedPeer != null) {
            selectedPeer = matchedPeer
        } else if (selectedPeer?.ipAddress != ip) {
            selectedPeer = PeerDiscoveryManager.PeerInfo(
                nodeId = ip,
                name = nameHint ?: ip,
                ipAddress = ip,
                capabilities = listOf("audio", "video")
            )
        }
        updateRemotePeerUi()
    }

    private fun updateRemotePeerUi() {
        val displayName = selectedPeer?.name
            ?: remotePeerAddress?.hostAddress
            ?: remotePeerAddress?.hostName
            ?: getString(R.string.app_name)
        binding.callPeerNameText.text = displayName
    }

    private fun hasAllPermissions(): Boolean =
        requiredPermissions.all { permission ->
            ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
        }

    private fun showPermissionError() {
        updateStatusText("Camera and microphone permissions required")
        Toast.makeText(this, "Camera and microphone permissions are required", Toast.LENGTH_LONG).show()
    }

    private fun updateUiForState(state: RtcClient.CallState) {
        val statusText = when (state) {
            RtcClient.CallState.IDLE -> "Ready"
            RtcClient.CallState.CONNECTING -> "Connecting..."
            RtcClient.CallState.CONNECTED -> {
                // 取消连接超时检测
                cancelConnectionTimeout()
                
                // 开始收集统计信息
                rtcClient.getPeerConnection()?.let { pc ->
                    statsCollector.startCollecting(pc)
                }

                // 确保控制面板可见
                binding.controlPanel.visibility = View.VISIBLE
                binding.hangUpButton.isEnabled = true

                // 显示连接成功提示
                runOnUiThread {
                    Toast.makeText(this, "✅ 连接成功！", Toast.LENGTH_SHORT).show()

                    // 调试：检查视图状态
                    Log.d(TAG, "📺 UI State Check:")
                    Log.d(TAG, "  - deviceListPanel visible: ${binding.deviceListPanel.visibility == View.VISIBLE}")
                    Log.d(TAG, "  - remoteVideoView visible: ${binding.remoteVideoView.visibility == View.VISIBLE}")
                    Log.d(TAG, "  - localVideoView visible: ${binding.localVideoView.visibility == View.VISIBLE}")
                    Log.d(TAG, "  - remoteVideoView size: ${binding.remoteVideoView.width}x${binding.remoteVideoView.height}")
                    Log.d(TAG, "  - deviceListPanel Z-order: ${binding.deviceListPanel.z}, remoteVideo Z-order: ${binding.remoteVideoView.z}")
                    
                    // 强制确保控制层在SurfaceView之上
                    binding.callOverlayContainer.bringToFront()
                    binding.callInfoContainer.bringToFront()
                    binding.controlPanel.bringToFront()
                    binding.localVideoCard.bringToFront()
                }
                "Connected - Receiving video"
            }
            RtcClient.CallState.ENDED -> {
                if (isCallActive) {
                    endCall()
                }
                "Call ended"
            }
            RtcClient.CallState.ERROR -> "Error occurred"
        }
        updateStatusText(statusText)
    }

    private fun updateStatusText(text: String) {
        runOnUiThread {
            binding.statusTextView.text = text
        }
    }

    private fun updateCallStats(stats: CallStatsCollector.CallStats) {
        // 更新通话质量显示
        val qualityText = when (stats.connectionQuality) {
            CallStatsCollector.CallStats.Quality.EXCELLENT -> "优秀"
            CallStatsCollector.CallStats.Quality.GOOD -> "良好"
            CallStatsCollector.CallStats.Quality.FAIR -> "一般"
            CallStatsCollector.CallStats.Quality.POOR -> "较差"
            CallStatsCollector.CallStats.Quality.UNKNOWN -> "未知"
        }

        val qualityIcon = when (stats.connectionQuality) {
            CallStatsCollector.CallStats.Quality.EXCELLENT -> "🟢"
            CallStatsCollector.CallStats.Quality.GOOD -> "🟡"
            CallStatsCollector.CallStats.Quality.FAIR -> "🟠"
            CallStatsCollector.CallStats.Quality.POOR -> "🔴"
            CallStatsCollector.CallStats.Quality.UNKNOWN -> "⚪"
        }

        // 格式化比特率
        val videoBitrateKbps = stats.videoBitrate / 1000
        val audioBitrateKbps = stats.audioBitrate / 1000

        // 更新状态文本，显示详细信息
        val detailText = buildString {
            append("$qualityIcon 质量: $qualityText\n")
            if (stats.videoResolution.isNotEmpty()) {
                append("📺 ${stats.videoResolution} @ ${stats.frameRate}fps\n")
            }
            append("📊 视频: ${videoBitrateKbps}kbps | 音频: ${audioBitrateKbps}kbps\n")
            if (stats.roundTripTime > 0) {
                append("⏱️ 延迟: ${String.format("%.0f", stats.roundTripTime)}ms")
            }
            if (stats.getPacketLossRate() > 0) {
                append(" | 丢包: ${String.format("%.1f", stats.getPacketLossRate())}%")
            }
        }

        updateStatusText(detailText)

        // 如果质量较差，提示用户
        if (stats.connectionQuality == CallStatsCollector.CallStats.Quality.POOR) {
            Log.w(TAG, "Poor connection quality detected")
        }
    }

    private fun updateNetworkQualityIndicator(quality: NetworkMonitor.NetworkQuality) {
        // 可以在UI上显示网络质量指示器
        Log.d(TAG, "Network quality: $quality")
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "WebRTCTest::CallWakeLock"
            ).apply {
                acquire(60 * 60 * 1000L) // 最多持有1小时
            }
            Log.d(TAG, "Wake lock acquired")
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) {
                it.release()
                Log.d(TAG, "Wake lock released")
            }
            wakeLock = null
        }
    }

    companion object {
        private const val TAG = "MainActivity"
    }
}
