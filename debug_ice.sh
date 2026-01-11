#!/bin/bash

# WebRTC局域网连接调试脚本
# 用于同时监控两台设备的ICE连接状态

echo "================================================"
echo "  WebRTC局域网连接调试"
echo "================================================"
echo ""

# 检查adb
if ! command -v adb &> /dev/null; then
    echo "❌ adb未安装或不在PATH中"
    exit 1
fi

# 获取连接的设备
devices=$(adb devices | grep -v "List" | grep "device$" | awk '{print $1}')
device_count=$(echo "$devices" | wc -l | tr -d ' ')

echo "🔍 检测到 $device_count 台设备："
echo "$devices"
echo ""

if [ "$device_count" -lt 2 ]; then
    echo "⚠️  只检测到$device_count台设备，需要至少2台设备"
    echo "   请确保两台设备都通过USB连接并开启USB调试"
    exit 1
fi

device1=$(echo "$devices" | sed -n '1p')
device2=$(echo "$devices" | sed -n '2p')

echo "📱 设备A: $device1"
echo "📱 设备B: $device2"
echo ""
echo "开始监控ICE连接..."
echo "================================================"
echo ""

# 清空两台设备的日志
adb -s $device1 logcat -c
adb -s $device2 logcat -c

# 创建临时文件存储日志
temp_dir=$(mktemp -d)
log1="$temp_dir/device1.log"
log2="$temp_dir/device2.log"

# 后台监控设备1
(
    echo "=== 设备A ($device1) ==="
    adb -s $device1 logcat | grep --line-buffered -E "Sending WiFi ICE|Remote ICE candidate|ICE connection state|Frames received|Direct send.*candidate" | while read line; do
        echo "[设备A] $line" | tee -a "$log1"
    done
) &
pid1=$!

# 后台监控设备2
(
    echo "=== 设备B ($device2) ==="
    adb -s $device2 logcat | grep --line-buffered -E "Sending WiFi ICE|Remote ICE candidate|ICE connection state|Frames received|Direct send.*candidate" | while read line; do
        echo "[设备B] $line" | tee -a "$log2"
    done
) &
pid2=$!

echo "✅ 日志监控已启动"
echo "   日志保存在: $temp_dir"
echo "   按 Ctrl+C 停止监控"
echo ""
echo "现在请在任一设备上发起通话..."
echo ""

# 等待用户中断
trap "echo ''; echo '停止监控...'; kill $pid1 $pid2 2>/dev/null; echo ''; echo '日志已保存在:'; echo '  设备A: $log1'; echo '  设备B: $log2'; exit 0" INT

# 保持脚本运行
wait

