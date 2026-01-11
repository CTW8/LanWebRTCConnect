package com.crazyworks.webrtctest

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RendererCommon
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class RtcClient(
    private val context: Context,
    private val eglBase: EglBase,
    private val listener: StateListener
) {

    interface StateListener {
        fun onStateChanged(state: CallState)
        fun onError(message: String)
    }

    interface SignalingMessenger {
        fun sendOffer(description: SessionDescription)
        fun sendAnswer(description: SessionDescription)
        fun sendIceCandidate(candidate: IceCandidate)
        fun sendHangup()
    }

    enum class CallState {
        IDLE, CONNECTING, CONNECTED, ENDED, ERROR
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val peerConnectionFactory: PeerConnectionFactory
    private val sdpConstraints = MediaConstraints()

    private val rtcConfig = PeerConnection.RTCConfiguration(
        listOf(
            // 添加一个公共STUN服务器用于NAT穿透辅助（局域网也可能有NAT）
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer()
        )
    ).apply {
        sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN  // 使用现代标准
        bundlePolicy = PeerConnection.BundlePolicy.BALANCED  // 更兼容的策略
        rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
        tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED
        iceTransportsType = PeerConnection.IceTransportsType.ALL
        continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY  // 持续收集
    }

    private var localRenderer: SurfaceViewRenderer? = null
    private var remoteRenderer: SurfaceViewRenderer? = null

    private var cameraCapturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var audioSource: AudioSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var localAudioTrack: AudioTrack? = null
    private var localMediaStream: MediaStream? = null

    private var peerConnection: PeerConnection? = null
    private var signalingMessenger: SignalingMessenger? = null
    private var state: CallState = CallState.IDLE

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context)
                .setEnableInternalTracer(false)
                .createInitializationOptions()
        )
        val encoderFactory = DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true)
        val decoderFactory = DefaultVideoDecoderFactory(eglBase.eglBaseContext)
        peerConnectionFactory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
    }

    fun bindRenderers(local: SurfaceViewRenderer, remote: SurfaceViewRenderer) {
        localRenderer = local.apply {
            init(eglBase.eglBaseContext, null)
            setMirror(true)
            setEnableHardwareScaler(true)
            setZOrderMediaOverlay(true)
            setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
        }
        remoteRenderer = remote.apply {
            init(eglBase.eglBaseContext, null)
            setMirror(false)
            setEnableHardwareScaler(true)
            setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
        }
    }
    
    fun getCurrentState(): CallState = state

    fun getPeerConnection(): PeerConnection? = peerConnection

    fun attachSignaling(messenger: SignalingMessenger) {
        signalingMessenger = messenger
    }

    fun startLocalPreview() {
        executor.execute {
            if (localVideoTrack != null) return@execute
            
            Log.d(TAG, "Starting local preview")
            val capturer = createCameraCapturer() ?: run {
                notifyError("Unable to access camera")
                return@execute
            }
            
            val helper = SurfaceTextureHelper.create("CaptureThread", eglBase.eglBaseContext)
            val videoSource = peerConnectionFactory.createVideoSource(capturer.isScreencast)
            capturer.initialize(helper, context, videoSource.capturerObserver)
            
            try {
                capturer.startCapture(1280, 720, 30)
            } catch (throwable: Throwable) {
                notifyError("Unable to start camera: ${throwable.message}")
                return@execute
            }
            
            val videoTrack = peerConnectionFactory.createVideoTrack("video0", videoSource)
            videoTrack.setEnabled(true)
            Log.d(TAG, "📹 Local video track created and enabled")
            mainHandler.post {
                localRenderer?.let { 
                    Log.d(TAG, "📹 Adding local video track to renderer")
                    videoTrack.addSink(it)
                    it.requestLayout()
                } ?: Log.e(TAG, "❌ Local renderer is null!")
            }

            val audioConstraints = MediaConstraints()
            val audioSource = peerConnectionFactory.createAudioSource(audioConstraints)
            val audioTrack = peerConnectionFactory.createAudioTrack("audio0", audioSource)
            audioTrack.setEnabled(true)
            Log.d(TAG, "🎤 Local audio track created and enabled")
            
            val stream = peerConnectionFactory.createLocalMediaStream("localStream")
            stream.addTrack(videoTrack)
            stream.addTrack(audioTrack)
            Log.d(TAG, "📦 Local stream created with ${stream.videoTracks.size} video and ${stream.audioTracks.size} audio tracks")

            cameraCapturer = capturer
            surfaceTextureHelper = helper
            this.videoSource = videoSource
            this.audioSource = audioSource
            localVideoTrack = videoTrack
            localAudioTrack = audioTrack
            localMediaStream = stream
            
            Log.d(TAG, "Local media initialized: video=${videoTrack.enabled()}, audio=${audioTrack.enabled()}")
        }
    }

    fun startCallAsInitiator() {
        executor.execute {
            if (!ensureLocalMedia()) return@execute
            val pc = ensurePeerConnection() ?: return@execute
            updateState(CallState.CONNECTING)
            
            Log.d(TAG, "Creating offer as initiator")
            val constraints = MediaConstraints().apply {
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
                // 添加高质量视频约束
                optional.add(MediaConstraints.KeyValuePair("googHighStartBitrate", "true"))
                optional.add(MediaConstraints.KeyValuePair("googPayloadPadding", "true"))
            }
            
            pc.createOffer(object : SimpleSdpObserver() {
                override fun onCreateSuccess(description: SessionDescription?) {
                    description ?: return
                    Log.d(TAG, "Offer created, setting local description")
                    
                    // 优化SDP for局域网
                    val optimizedSdp = optimizeSdpForLan(description.description)
                    val optimizedDescription = SessionDescription(description.type, optimizedSdp)
                    
                    pc.setLocalDescription(object : SimpleSdpObserver() {
                        override fun onSetSuccess() {
                            Log.d(TAG, "Local description set, sending offer")
                            signalingMessenger?.sendOffer(optimizedDescription)
                        }
                        
                        override fun onSetFailure(error: String?) {
                            notifyError("Failed to set local description: $error")
                        }
                    }, optimizedDescription)
                }

                override fun onCreateFailure(error: String?) {
                    notifyError("Failed to create offer: $error")
                }
            }, constraints)
        }
    }

    fun handleRemoteOffer(description: SessionDescription) {
        executor.execute {
            if (!ensureLocalMedia()) return@execute
            val pc = ensurePeerConnection() ?: return@execute
            updateState(CallState.CONNECTING)
            
            Log.d(TAG, "Handling remote offer")
            pc.setRemoteDescription(object : SimpleSdpObserver() {
                override fun onSetSuccess() {
                    Log.d(TAG, "Remote offer set, creating answer")
                    val constraints = MediaConstraints().apply {
                        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
                        // 添加高质量视频约束
                        optional.add(MediaConstraints.KeyValuePair("googHighStartBitrate", "true"))
                        optional.add(MediaConstraints.KeyValuePair("googPayloadPadding", "true"))
                    }
                    
                    pc.createAnswer(object : SimpleSdpObserver() {
                        override fun onCreateSuccess(answer: SessionDescription?) {
                            answer ?: return
                            Log.d(TAG, "Answer created, setting local description")
                            
                            // 优化SDP for局域网
                            val optimizedSdp = optimizeSdpForLan(answer.description)
                            val optimizedAnswer = SessionDescription(answer.type, optimizedSdp)
                            
                            pc.setLocalDescription(object : SimpleSdpObserver() {
                                override fun onSetSuccess() {
                                    Log.d(TAG, "Local answer set, sending answer")
                                    signalingMessenger?.sendAnswer(optimizedAnswer)
                                }
                                
                                override fun onSetFailure(error: String?) {
                                    notifyError("Failed to set local answer: $error")
                                }
                            }, optimizedAnswer)
                        }

                        override fun onCreateFailure(error: String?) {
                            notifyError("Failed to create answer: $error")
                        }
                    }, constraints)
                }
                
                override fun onSetFailure(error: String?) {
                    notifyError("Failed to set remote offer: $error")
                }
            }, description)
        }
    }

    fun handleRemoteAnswer(description: SessionDescription) {
        executor.execute {
            Log.d(TAG, "Handling remote answer")
            peerConnection?.setRemoteDescription(object : SimpleSdpObserver() {
                override fun onSetSuccess() {
                    Log.d(TAG, "Remote answer set successfully")
                }
                
                override fun onSetFailure(error: String?) {
                    notifyError("Failed to set remote answer: $error")
                }
            }, description)
        }
    }

    fun addRemoteIceCandidate(candidate: IceCandidate) {
        executor.execute {
            peerConnection?.addIceCandidate(candidate)
        }
    }

    fun endCall(sendHangup: Boolean = false) {
        executor.execute {
            peerConnection?.close()
            peerConnection = null
            mainHandler.post { remoteRenderer?.clearImage() }
            updateState(CallState.ENDED)
            if (sendHangup) {
                signalingMessenger?.sendHangup()
            }
        }
    }

    fun setMicrophoneEnabled(enabled: Boolean) {
        executor.execute {
            localAudioTrack?.setEnabled(enabled)
        }
    }

    fun switchCamera() {
        executor.execute {
            cameraCapturer?.switchCamera(null)
        }
    }

    fun release() {
        endCall()
        executor.execute {
            try {
                cameraCapturer?.stopCapture()
            } catch (_: InterruptedException) {
            } catch (_: IllegalStateException) {
            }
            cameraCapturer?.dispose()
            cameraCapturer = null
            surfaceTextureHelper?.dispose()
            surfaceTextureHelper = null
            videoSource?.dispose()
            audioSource?.dispose()
            localMediaStream?.dispose()
            localVideoTrack?.dispose()
            localAudioTrack?.dispose()
            localMediaStream = null
            localVideoTrack = null
            localAudioTrack = null
            videoSource = null
            audioSource = null
            mainHandler.post {
                localRenderer?.release()
                remoteRenderer?.release()
                localRenderer = null
                remoteRenderer = null
            }
            executor.shutdown()
        }
    }

    private fun ensureLocalMedia(): Boolean {
        if (localVideoTrack == null || localAudioTrack == null) {
            notifyError("Local media is not ready")
            return false
        }
        return true
    }

    private fun ensurePeerConnection(): PeerConnection? {
        peerConnection?.let {
            Log.d(TAG, "Peer connection already exists, reusing")
            return it
        }

        Log.d(TAG, "Creating NEW peer connection")
        val connection = peerConnectionFactory.createPeerConnection(
            rtcConfig,
            object : PeerConnection.Observer {
                override fun onSignalingChange(newState: PeerConnection.SignalingState?) {
                    Log.d(TAG, "Signaling state: $newState")
                }

                override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
                    Log.d(TAG, "🔌 ICE connection state: $newState")
                    when (newState) {
                        PeerConnection.IceConnectionState.CHECKING -> {
                            Log.d(TAG, "🔍 ICE checking - trying to establish connection...")
                        }
                        PeerConnection.IceConnectionState.CONNECTED -> {
                            Log.d(TAG, "✅ ICE connected - media can flow now")
                        }
                        PeerConnection.IceConnectionState.COMPLETED -> {
                            Log.d(TAG, "✅ ICE completed - all checks done")
                        }
                        PeerConnection.IceConnectionState.FAILED -> {
                            Log.e(TAG, "❌ ICE connection FAILED - no valid candidate pairs found")
                            Log.e(TAG, "   Possible reasons:")
                            Log.e(TAG, "   - Firewall blocking UDP traffic")
                            Log.e(TAG, "   - No common network path")
                            Log.e(TAG, "   - ICE candidates filtered incorrectly")
                            updateState(CallState.ENDED)
                        }
                        PeerConnection.IceConnectionState.DISCONNECTED -> {
                            Log.w(TAG, "⚠️ ICE disconnected - connection lost temporarily")
                            // Don't end call immediately, wait for reconnection
                        }
                        PeerConnection.IceConnectionState.CLOSED -> {
                            Log.d(TAG, "🔒 ICE closed")
                            updateState(CallState.ENDED)
                        }
                        else -> Unit
                    }
                }

                override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
                    Log.d(TAG, "🔗 Peer connection state: $newState")
                    when (newState) {
                        PeerConnection.PeerConnectionState.NEW -> {
                            Log.d(TAG, "📝 Peer connection created")
                        }
                        PeerConnection.PeerConnectionState.CONNECTING -> {
                            Log.d(TAG, "🔄 Peer connection connecting...")
                            updateState(CallState.CONNECTING)
                        }
                        PeerConnection.PeerConnectionState.CONNECTED -> {
                            Log.d(TAG, "✅ Peer connection CONNECTED - ready for media")
                            updateState(CallState.CONNECTED)
                        }
                        PeerConnection.PeerConnectionState.DISCONNECTED -> {
                            Log.w(TAG, "⚠️ Peer connection disconnected")
                            // 不立即结束，给重连机会
                        }
                        PeerConnection.PeerConnectionState.FAILED -> {
                            Log.e(TAG, "❌ Peer connection FAILED")
                            updateState(CallState.ENDED)
                        }
                        PeerConnection.PeerConnectionState.CLOSED -> {
                            Log.d(TAG, "🔒 Peer connection closed")
                            updateState(CallState.ENDED)
                        }
                        else -> Unit
                    }
                }

                override fun onIceConnectionReceivingChange(receiving: Boolean) {
                    Log.d(TAG, "ICE receiving: $receiving")
                }

                override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) {
                    Log.d(TAG, "ICE gathering state: $newState")
                }

                override fun onIceCandidate(candidate: IceCandidate?) {
                    candidate ?: return
                    
                    val candidateSdp = candidate.sdp

                    // 打印所有候选用于调试
                    Log.d(TAG, "🔍 Local ICE Candidate generated:")
                    Log.d(TAG, "   ${candidateSdp.substringBefore(" generation")}")

                    // 局域网优化：过滤掉VPN相关的候选
                    when {
                        candidateSdp.contains("typ host") -> {
                            // 只接受WiFi局域网地址
                            val ipAddress = extractIpFromCandidate(candidateSdp)
                            when {
                                candidateSdp.contains(" 192.168.") -> {
                                    Log.d(TAG, "✅ Sending WiFi host candidate: $ipAddress")
                                    signalingMessenger?.sendIceCandidate(candidate)
                                }
                                candidateSdp.contains(" 10.10.10.") -> {
                                    Log.w(TAG, "⚠️ Filtering VPN candidate (10.10.10.x): $ipAddress")
                                    // 不发送VPN地址，会干扰局域网连接
                                }
                                candidateSdp.contains(" 10.") -> {
                                    Log.d(TAG, "✅ Sending host candidate (10.x): $ipAddress")
                                    signalingMessenger?.sendIceCandidate(candidate)
                                }
                                candidateSdp.contains(" 172.") -> {
                                    Log.d(TAG, "✅ Sending host candidate (172.x): $ipAddress")
                                    signalingMessenger?.sendIceCandidate(candidate)
                                }
                                else -> {
                                    Log.w(TAG, "⚠️ Ignoring non-LAN host candidate: $ipAddress")
                                }
                            }
                        }
                        candidateSdp.contains("typ srflx") -> {
                            // 检查srflx的raddr（反射地址）是否是VPN
                            if (candidateSdp.contains("raddr 10.10.10.")) {
                                Log.w(TAG, "⚠️ Filtering srflx via VPN (raddr 10.10.10.x)")
                                // 这些是通过VPN接口获取的公网地址，对局域网无用
                                return
                            }
                            Log.d(TAG, "📡 Sending srflx candidate (NAT traversal)")
                            signalingMessenger?.sendIceCandidate(candidate)
                        }
                        candidateSdp.contains("typ relay") -> {
                            Log.d(TAG, "🔄 Ignoring relay candidate (not needed for LAN)")
                            // 局域网不需要TURN relay
                        }
                        else -> {
                            Log.w(TAG, "⚠️ Ignoring unknown candidate type")
                        }
                    }
                }

                private fun extractIpFromCandidate(sdp: String): String {
                    // 提取IP地址用于日志
                    val parts = sdp.split(" ")
                    return if (parts.size > 4) parts[4] else "unknown"
                }

                override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {
                    Log.d(TAG, "ICE candidates removed")
                }

                override fun onAddStream(stream: MediaStream?) {
                    // UNIFIED_PLAN uses onTrack instead, but keep for compatibility
                    Log.d(TAG, "⚠️ onAddStream called (should use onTrack in UNIFIED_PLAN)")
                }

                override fun onRemoveStream(stream: MediaStream?) {
                    Log.d(TAG, "Stream removed")
                    mainHandler.post {
                        remoteRenderer?.clearImage()
                    }
                }

                override fun onDataChannel(dataChannel: org.webrtc.DataChannel?) = Unit

                override fun onRenegotiationNeeded() {
                    Log.d(TAG, "Renegotiation needed")
                }

                override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                    Log.d(TAG, "🎥 ===== onAddTrack Event =====")
                    Log.d(TAG, "🎥 Receiver: $receiver")
                    Log.d(TAG, "🎥 Streams: ${streams?.size}")

                    receiver ?: return
                    val track = receiver.track() ?: return

                    Log.d(TAG, "🎥 Track type: ${track.kind()}, id: ${track.id()}, enabled: ${track.enabled()}, state: ${track.state()}")

                    when (track.kind()) {
                        "video" -> {
                            val videoTrack = track as VideoTrack
                            videoTrack.setEnabled(true)
                            Log.d(TAG, "🎥 Remote video track enabled, adding to renderer")
                            mainHandler.post {
                                remoteRenderer?.let { renderer ->
                                    Log.d(TAG, "🎥 Renderer available: visibility=${renderer.visibility}, width=${renderer.width}, height=${renderer.height}")
                                    Log.d(TAG, "🎥 Adding remote video track to renderer NOW")
                                    videoTrack.addSink(renderer)
                                    renderer.requestLayout()
                                    Log.d(TAG, "🎥 Remote video track added to renderer successfully")
                                } ?: Log.e(TAG, "❌ Remote renderer is null!")
                            }
                        }
                        "audio" -> {
                            val audioTrack = track as AudioTrack
                            audioTrack.setEnabled(true)
                            Log.d(TAG, "🎥 Remote audio track enabled: id=${audioTrack.id()}")
                        }
                        else -> {
                            Log.w(TAG, "⚠️ Unknown track type: ${track.kind()}")
                        }
                    }

                    Log.d(TAG, "🎥 ===== onAddTrack Event Completed =====")
                }
            }
        ) ?: run {
            Log.e(TAG, "Failed to create peer connection")
            return null
        }

        // Add local tracks to peer connection (UNIFIED_PLAN requires addTrack, not addStream)
        localVideoTrack?.let { track ->
            Log.d(TAG, "Adding local video track to peer connection")
            connection.addTrack(track, listOf("localStream"))
        }
        localAudioTrack?.let { track ->
            Log.d(TAG, "Adding local audio track to peer connection")
            connection.addTrack(track, listOf("localStream"))
        }
        
        peerConnection = connection
        Log.d(TAG, "Peer connection created successfully")
        return connection
    }

    private fun createCameraCapturer(): CameraVideoCapturer? {
        val enumerator = Camera2Enumerator(context)
        val frontCamera = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
        val backCamera = enumerator.deviceNames.firstOrNull { !enumerator.isFrontFacing(it) }
        val selected = frontCamera ?: backCamera
        return selected?.let { enumerator.createCapturer(it, null) }
    }

    private fun updateState(newState: CallState) {
        if (state == newState) return
        state = newState
        mainHandler.post { listener.onStateChanged(newState) }
    }

    private fun notifyError(message: String) {
        state = CallState.ERROR
        mainHandler.post {
            listener.onError(message)
            listener.onStateChanged(CallState.ERROR)
        }
    }
    
    /**
     * 优化SDP for局域网直连
     * - 提高视频质量设置
     * - 确保正确的媒体配置
     */
    private fun optimizeSdpForLan(sdp: String): String {
        Log.d(TAG, "🔧 Optimizing SDP for LAN (original: ${sdp.length} chars)")

        var optimized = sdp

        // 1. 提高视频带宽限制（AS = Application Specific Maximum，单位 kbps）
        // 使用正则表达式匹配所有带宽设置
        optimized = optimized.replace(Regex("b=AS:\\d+"), "b=AS:2000")

        // 2. 如果没有找到带宽设置，在视频m-line后添加
        if (!sdp.contains("b=AS:")) {
            optimized = optimized.replace(
                Regex("(m=video [^\r\n]+)"),
                "$1\r\nb=AS:2000"
            )
        }

        Log.d(TAG, "🔧 SDP optimized (result: ${optimized.length} chars)")
        return optimized
    }


    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(sessionDescription: SessionDescription?) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String?) = Unit
        override fun onSetFailure(error: String?) = Unit
    }

    companion object {
        private const val TAG = "RtcClient"
    }
}