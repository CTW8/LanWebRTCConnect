package com.crazyworks.webrtctest

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log

/**
 * 音频管理器
 * 处理音频焦点、扬声器/听筒切换、音量控制
 */
class CallAudioManager(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null
    private var previousAudioMode: Int = AudioManager.MODE_NORMAL
    private var wasSpeakerOn: Boolean = false
    private var isMuted: Boolean = false

    enum class AudioDevice {
        SPEAKER_PHONE,  // 扬声器
        EARPIECE,       // 听筒
        WIRED_HEADSET,  // 有线耳机
        BLUETOOTH       // 蓝牙耳机
    }

    /**
     * 开始通话音频模式
     */
    fun startCallAudio() {
        Log.d(TAG, "Starting call audio mode")

        // 保存当前音频模式
        previousAudioMode = audioManager.mode

        // 请求音频焦点
        requestAudioFocus()

        // 设置通话模式
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION

        // 默认使用扬声器（视频通话）
        setSpeakerphoneOn(true)

        Log.d(TAG, "Call audio mode started")
    }

    /**
     * 停止通话音频模式
     */
    fun stopCallAudio() {
        Log.d(TAG, "Stopping call audio mode")

        // 恢复扬声器状态
        if (audioManager.isSpeakerphoneOn) {
            audioManager.isSpeakerphoneOn = false
        }

        // 恢复音频模式
        audioManager.mode = previousAudioMode

        // 释放音频焦点
        abandonAudioFocus()

        Log.d(TAG, "Call audio mode stopped")
    }

    /**
     * 切换扬声器开关
     */
    fun toggleSpeakerphone(): Boolean {
        val newState = !audioManager.isSpeakerphoneOn
        setSpeakerphoneOn(newState)
        return newState
    }

    /**
     * 设置扬声器开关
     */
    fun setSpeakerphoneOn(on: Boolean) {
        if (audioManager.isSpeakerphoneOn != on) {
            audioManager.isSpeakerphoneOn = on
            wasSpeakerOn = on
            Log.d(TAG, "Speakerphone: ${if (on) "ON" else "OFF"}")
        }
    }

    /**
     * 检查扬声器是否开启
     */
    fun isSpeakerphoneOn(): Boolean = audioManager.isSpeakerphoneOn

    /**
     * 设置静音
     */
    fun setMute(mute: Boolean) {
        audioManager.isMicrophoneMute = mute
        isMuted = mute
        Log.d(TAG, "Microphone muted: $mute")
    }

    /**
     * 检查是否静音
     */
    fun isMuted(): Boolean = audioManager.isMicrophoneMute

    /**
     * 获取当前音频设备
     */
    fun getCurrentAudioDevice(): AudioDevice {
        return when {
            audioManager.isBluetoothScoOn -> AudioDevice.BLUETOOTH
            audioManager.isWiredHeadsetOn -> AudioDevice.WIRED_HEADSET
            audioManager.isSpeakerphoneOn -> AudioDevice.SPEAKER_PHONE
            else -> AudioDevice.EARPIECE
        }
    }

    /**
     * 请求音频焦点
     */
    private fun requestAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()

            audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(audioAttributes)
                .setAcceptsDelayedFocusGain(false)
                .setWillPauseWhenDucked(false)
                .build()

            val result = audioManager.requestAudioFocus(audioFocusRequest!!)
            Log.d(TAG, "Audio focus request result: $result")
        } else {
            @Suppress("DEPRECATION")
            val result = audioManager.requestAudioFocus(
                null,
                AudioManager.STREAM_VOICE_CALL,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
            )
            Log.d(TAG, "Audio focus request result (legacy): $result")
        }
    }

    /**
     * 释放音频焦点
     */
    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let {
                audioManager.abandonAudioFocusRequest(it)
                audioFocusRequest = null
            }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(null)
        }
        Log.d(TAG, "Audio focus abandoned")
    }

    companion object {
        private const val TAG = "CallAudioManager"
    }
}

