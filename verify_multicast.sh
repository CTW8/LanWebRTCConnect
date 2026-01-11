#!/bin/bash

echo "=========================================="
echo "WebRTC Multicast 测试验证"
echo "=========================================="
echo ""

# 检查构建
echo "1️⃣ 检查构建..."
if [ -f "app/build/outputs/apk/debug/app-debug.apk" ]; then
    echo "✅ APK 已存在"
    APK_SIZE=$(du -h app/build/outputs/apk/debug/app-debug.apk | cut -f1)
    echo "   大小: $APK_SIZE"
else
    echo "⚠️  APK 不存在，开始构建..."
    ./gradlew assembleDebug
fi

echo ""
echo "2️⃣ 检查 MulticastSignalingClient..."
if [ -f "app/src/main/java/com/crazyworks/webrtctest/MulticastSignalingClient.kt" ]; then
    echo "✅ MulticastSignalingClient.kt 存在"
    LINE_COUNT=$(wc -l < app/src/main/java/com/crazyworks/webrtctest/MulticastSignalingClient.kt)
    echo "   代码行数: $LINE_COUNT"
else
    echo "❌ MulticastSignalingClient.kt 不存在"
    exit 1
fi

echo ""
echo "3️⃣ 验证组播配置..."
MULTICAST_ADDR=$(grep "MULTICAST_ADDRESS" app/src/main/java/com/crazyworks/webrtctest/MulticastSignalingClient.kt | head -1)
MULTICAST_PORT=$(grep "MULTICAST_PORT" app/src/main/java/com/crazyworks/webrtctest/MulticastSignalingClient.kt | grep -v "ADDRESS" | head -1)
echo "✅ 组播配置:"
echo "   $MULTICAST_ADDR"
echo "   $MULTICAST_PORT"

echo ""
echo "4️⃣ 检查 MainActivity 集成..."
if grep -q "MulticastSignalingClient" app/src/main/java/com/crazyworks/webrtctest/MainActivity.kt; then
    echo "✅ MainActivity 已更新使用 MulticastSignalingClient"
else
    echo "❌ MainActivity 未更新"
    exit 1
fi

echo ""
echo "=========================================="
echo "验证完成！"
echo "=========================================="
echo ""
echo "📱 现在可以安装测试："
echo ""
echo "   单设备测试:"
echo "   $ adb install -r app/build/outputs/apk/debug/app-debug.apk"
echo "   $ ./debug_logs.sh"
echo ""
echo "   双设备测试:"
echo "   $ ./install_and_test.sh"
echo ""
echo "=========================================="
echo "预期看到的关键日志："
echo "=========================================="
echo "✓ MulticastSignaling: Local IP detected: x.x.x.x"
echo "✓ MulticastSignaling: Multicast lock acquired"
echo "✓ MulticastSignaling: Joined multicast group 239.255.255.250:8989"
echo "✓ MulticastSignaling: Starting to listen for multicast messages..."
echo "✓ MulticastSignaling: ⚠️ Skipping message from self"
echo "✓ MulticastSignaling: 📥 Received multicast from x.x.x.x"
echo "=========================================="
