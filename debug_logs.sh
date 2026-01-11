#!/bin/bash

# WebRTC测试应用调试日志脚本
# 使用方法: ./debug_logs.sh

echo "清理旧日志..."
adb logcat -c

echo "开始监听WebRTC相关日志..."
echo "=========================================="
echo "提示："
echo "1. 在两台设备上安装APK"
echo "2. 设备A: 打开应用，点击'Start Call'"
echo "3. 设备B: 应自动接收呼叫"
echo "=========================================="
echo ""

# 过滤关键日志标签 (更新为 MulticastSignaling)
adb logcat -v time \
    MulticastSignaling:V \
    RtcClient:V \
    MainActivity:V \
    *:S
