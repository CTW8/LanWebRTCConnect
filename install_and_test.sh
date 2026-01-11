#!/bin/bash

echo "=========================================="
echo "WebRTC 局域网测试 - 快速部署脚本"
echo "=========================================="
echo ""

# 检查是否有设备连接
DEVICES=$(adb devices | grep -v "List" | grep "device$" | wc -l)

if [ $DEVICES -eq 0 ]; then
    echo "❌ 错误: 没有检测到Android设备"
    echo "请确保:"
    echo "  1. 设备已连接并开启USB调试"
    echo "  2. 运行 'adb devices' 确认设备可见"
    exit 1
fi

echo "✓ 检测到 $DEVICES 台设备"
echo ""

# 安装APK
APK_PATH="app/build/outputs/apk/debug/app-debug.apk"

if [ ! -f "$APK_PATH" ]; then
    echo "⚠️  APK不存在，正在构建..."
    ./gradlew assembleDebug
    if [ $? -ne 0 ]; then
        echo "❌ 构建失败"
        exit 1
    fi
fi

echo "📦 正在安装APK..."
adb install -r "$APK_PATH"

if [ $? -eq 0 ]; then
    echo "✅ 安装成功!"
    echo ""
    echo "=========================================="
    echo "下一步:"
    echo "=========================================="
    echo "1. 确保两台设备连接到同一WiFi网络"
    echo "2. 在两台设备上打开应用"
    echo "3. 查看日志以确认本地IP被正确检测："
    echo ""
    echo "   运行: ./debug_logs.sh"
    echo ""
    echo "   应该看到："
    echo "   ✓ Local IP detected: 192.168.x.x"
    echo "   ✓ Multicast lock acquired"
    echo "   ✓ Starting to listen for messages..."
    echo ""
    echo "4. 在设备A上点击 'Start Call'"
    echo "5. 设备B应该自动接收呼叫"
    echo ""
    echo "=========================================="
    echo "重要: 如果看到 'Failed to get local IP address'"
    echo "请确保设备已连接WiFi（不是移动数据）"
    echo "=========================================="
else
    echo "❌ 安装失败"
    exit 1
fi
