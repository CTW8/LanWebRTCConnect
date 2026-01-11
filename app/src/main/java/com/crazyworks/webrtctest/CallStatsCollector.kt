package com.crazyworks.webrtctest

import android.util.Log
import org.webrtc.PeerConnection
import org.webrtc.RTCStatsCollectorCallback
import org.webrtc.RTCStatsReport
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * 通话统计信息收集器
 * 定期收集WebRTC统计数据，监控视频质量和网络状态
 */
class CallStatsCollector(private val listener: StatsListener) {

    interface StatsListener {
        fun onStatsUpdated(stats: CallStats)
    }

    data class CallStats(
        val videoBitrate: Long = 0,          // 视频比特率 (bps)
        val audioBitrate: Long = 0,          // 音频比特率 (bps)
        val videoResolution: String = "",    // 视频分辨率
        val frameRate: Int = 0,              // 帧率
        val packetsLost: Long = 0,           // 丢包数
        val packetsSent: Long = 0,           // 发送包数
        val packetsReceived: Long = 0,       // 接收包数
        val roundTripTime: Double = 0.0,     // 往返时延 (ms)
        val jitter: Double = 0.0,            // 抖动 (ms)
        val connectionQuality: Quality = Quality.UNKNOWN
    ) {
        enum class Quality {
            EXCELLENT, GOOD, FAIR, POOR, UNKNOWN
        }

        fun getPacketLossRate(): Double {
            val total = packetsLost + packetsReceived
            return if (total > 0) {
                (packetsLost.toDouble() / total.toDouble()) * 100.0
            } else 0.0
        }

        fun estimateQuality(): Quality {
            return when {
                // 优秀: 丢包<1%, 延迟<50ms, 抖动<10ms
                getPacketLossRate() < 1.0 && roundTripTime < 50.0 && jitter < 10.0 -> Quality.EXCELLENT
                // 良好: 丢包<3%, 延迟<100ms, 抖动<20ms
                getPacketLossRate() < 3.0 && roundTripTime < 100.0 && jitter < 20.0 -> Quality.GOOD
                // 一般: 丢包<5%, 延迟<200ms, 抖动<40ms
                getPacketLossRate() < 5.0 && roundTripTime < 200.0 && jitter < 40.0 -> Quality.FAIR
                // 较差: 其他情况
                else -> Quality.POOR
            }
        }
    }

    private var peerConnection: PeerConnection? = null
    private var executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private var isCollecting = false
    private var statsTask: ScheduledFuture<*>? = null

    private var lastBytesSent: Long = 0
    private var lastBytesReceived: Long = 0
    private var lastTimestamp: Long = 0

    /**
     * 开始收集统计信息
     */
    fun startCollecting(pc: PeerConnection) {
        if (isCollecting) return

        peerConnection = pc
        isCollecting = true
        lastTimestamp = System.currentTimeMillis()

        if (executor.isShutdown || executor.isTerminated) {
            executor = Executors.newSingleThreadScheduledExecutor()
        }

        // 每2秒收集一次统计信息
        statsTask?.cancel(false)
        statsTask = executor.scheduleAtFixedRate({
            collectStats()
        }, 2, 2, TimeUnit.SECONDS)

        Log.d(TAG, "Started collecting call statistics")
    }

    /**
     * 停止收集统计信息
     */
    fun stopCollecting() {
        if (!isCollecting) return

        isCollecting = false
        peerConnection = null
        statsTask?.cancel(false)
        statsTask = null

        Log.d(TAG, "Stopped collecting call statistics")
    }

    /**
     * 收集统计信息
     */
    private fun collectStats() {
        val pc = peerConnection ?: return

        pc.getStats(object : RTCStatsCollectorCallback {
            override fun onStatsDelivered(report: RTCStatsReport) {
                parseStatsReport(report)
            }
        })
    }

    /**
     * 解析统计报告
     */
    private fun parseStatsReport(report: RTCStatsReport) {
        var videoBitrate: Long = 0
        var audioBitrate: Long = 0
        var videoResolution = ""
        var frameRate = 0
        var packetsLost: Long = 0
        var packetsSent: Long = 0
        var packetsReceived: Long = 0
        var roundTripTime: Double = 0.0
        var jitter: Double = 0.0

        val currentTimestamp = System.currentTimeMillis()
        val timeDelta = (currentTimestamp - lastTimestamp) / 1000.0 // 秒

        for (stats in report.statsMap.values) {
            when (stats.type) {
                "outbound-rtp" -> {
                    // 发送统计
                    val kind = stats.members["kind"] as? String
                    val bytesSent = (stats.members["bytesSent"] as? Number)?.toLong() ?: 0
                    val packetCount = (stats.members["packetsSent"] as? Number)?.toLong() ?: 0

                    if (kind == "video" && timeDelta > 0) {
                        val bytesDelta = bytesSent - lastBytesSent
                        videoBitrate = ((bytesDelta * 8) / timeDelta).toLong()
                        lastBytesSent = bytesSent

                        frameRate = (stats.members["framesPerSecond"] as? Number)?.toInt() ?: 0
                    } else if (kind == "audio" && timeDelta > 0) {
                        val bytesDelta = bytesSent - lastBytesReceived
                        audioBitrate = ((bytesDelta * 8) / timeDelta).toLong()
                    }

                    packetsSent += packetCount
                }

                "inbound-rtp" -> {
                    // 接收统计
                    val kind = stats.members["kind"] as? String
                    val bytesReceived = (stats.members["bytesReceived"] as? Number)?.toLong() ?: 0
                    val packetCount = (stats.members["packetsReceived"] as? Number)?.toLong() ?: 0
                    val lostCount = (stats.members["packetsLost"] as? Number)?.toLong() ?: 0

                    if (kind == "video") {
                        val width = (stats.members["frameWidth"] as? Number)?.toInt() ?: 0
                        val height = (stats.members["frameHeight"] as? Number)?.toInt() ?: 0
                        if (width > 0 && height > 0) {
                            videoResolution = "${width}x${height}"
                        }

                        frameRate = (stats.members["framesPerSecond"] as? Number)?.toInt() ?: 0
                    }

                    packetsReceived += packetCount
                    packetsLost += lostCount

                    // 抖动
                    val jitterValue = (stats.members["jitter"] as? Number)?.toDouble()
                    if (jitterValue != null && jitterValue > 0) {
                        jitter = jitterValue * 1000.0 // 转换为毫秒
                    }
                }

                "candidate-pair" -> {
                    // 连接统计
                    val state = stats.members["state"] as? String
                    if (state == "succeeded") {
                        val rtt = (stats.members["currentRoundTripTime"] as? Number)?.toDouble()
                        if (rtt != null && rtt > 0) {
                            roundTripTime = rtt * 1000.0 // 转换为毫秒
                        }
                    }
                }
            }
        }

        lastTimestamp = currentTimestamp

        val callStats = CallStats(
            videoBitrate = videoBitrate,
            audioBitrate = audioBitrate,
            videoResolution = videoResolution,
            frameRate = frameRate,
            packetsLost = packetsLost,
            packetsSent = packetsSent,
            packetsReceived = packetsReceived,
            roundTripTime = roundTripTime,
            jitter = jitter,
            connectionQuality = CallStats.Quality.UNKNOWN
        ).let {
            it.copy(connectionQuality = it.estimateQuality())
        }

        listener.onStatsUpdated(callStats)
    }

    companion object {
        private const val TAG = "CallStatsCollector"
    }
}
