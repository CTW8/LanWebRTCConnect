package com.crazyworks.webrtctest

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log

/**
 * 网络状态监控器
 * 监听WiFi连接状态变化，当WiFi断开时通知应用
 */
class NetworkMonitor(
    private val context: Context,
    private val listener: NetworkStateListener
) {
    interface NetworkStateListener {
        fun onWifiConnected()
        fun onWifiDisconnected()
        fun onNetworkQualityChanged(quality: NetworkQuality)
    }

    enum class NetworkQuality {
        EXCELLENT, GOOD, FAIR, POOR, DISCONNECTED
    }

    private val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var wifiReceiver: BroadcastReceiver? = null
    private var isMonitoring = false

    fun startMonitoring() {
        if (isMonitoring) return
        isMonitoring = true

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            // 使用 NetworkCallback (Android 7.0+)
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()

            networkCallback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    Log.d(TAG, "WiFi network available")
                    listener.onWifiConnected()
                }

                override fun onLost(network: Network) {
                    Log.d(TAG, "WiFi network lost")
                    listener.onWifiDisconnected()
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities
                ) {
                    // 监测网络质量
                    val quality = estimateNetworkQuality(networkCapabilities)
                    listener.onNetworkQualityChanged(quality)
                }
            }

            connectivityManager.registerNetworkCallback(request, networkCallback!!)
            Log.d(TAG, "Network callback registered")
        } else {
            // 使用 BroadcastReceiver (Android 7.0以下)
            wifiReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    when (intent?.action) {
                        WifiManager.NETWORK_STATE_CHANGED_ACTION -> {
                            if (isWifiConnected()) {
                                listener.onWifiConnected()
                            } else {
                                listener.onWifiDisconnected()
                            }
                        }
                    }
                }
            }

            val filter = IntentFilter().apply {
                addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            }
            context.registerReceiver(wifiReceiver, filter)
            Log.d(TAG, "WiFi broadcast receiver registered")
        }
    }

    fun stopMonitoring() {
        if (!isMonitoring) return
        isMonitoring = false

        try {
            networkCallback?.let {
                connectivityManager.unregisterNetworkCallback(it)
                networkCallback = null
            }

            wifiReceiver?.let {
                context.unregisterReceiver(it)
                wifiReceiver = null
            }

            Log.d(TAG, "Network monitoring stopped")
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping network monitor", e)
        }
    }

    fun isWifiConnected(): Boolean {
        return try {
            val network = connectivityManager.activeNetwork ?: return false
            val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        } catch (e: Exception) {
            Log.e(TAG, "Error checking WiFi state", e)
            false
        }
    }

    fun getWifiSignalStrength(): Int {
        return try {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val wifiInfo = wifiManager.connectionInfo
            WifiManager.calculateSignalLevel(wifiInfo.rssi, 5) // 0-4 级别
        } catch (e: Exception) {
            Log.e(TAG, "Error getting WiFi signal strength", e)
            0
        }
    }

    private fun estimateNetworkQuality(capabilities: NetworkCapabilities): NetworkQuality {
        return try {
            val linkDownstream = capabilities.linkDownstreamBandwidthKbps
            val linkUpstream = capabilities.linkUpstreamBandwidthKbps

            // 根据带宽估算网络质量
            when {
                linkDownstream >= 10000 && linkUpstream >= 5000 -> NetworkQuality.EXCELLENT // >10Mbps下行, >5Mbps上行
                linkDownstream >= 5000 && linkUpstream >= 2000 -> NetworkQuality.GOOD       // >5Mbps下行, >2Mbps上行
                linkDownstream >= 2000 && linkUpstream >= 1000 -> NetworkQuality.FAIR       // >2Mbps下行, >1Mbps上行
                else -> NetworkQuality.POOR
            }
        } catch (e: Exception) {
            NetworkQuality.FAIR
        }
    }

    companion object {
        private const val TAG = "NetworkMonitor"
    }
}

