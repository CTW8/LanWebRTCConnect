#!/bin/bash

# 简单的 multicast 测试脚本
# 在两台设备上运行查看是否能互相收到消息

MULTICAST_IP="239.255.255.250"
MULTICAST_PORT="8989"

echo "=== Multicast Test Script ==="
echo "Multicast Group: $MULTICAST_IP:$MULTICAST_PORT"
echo ""
echo "在另一台电脑上运行以下命令接收："
echo "  socat UDP4-RECV:$MULTICAST_PORT,ip-add-membership=$MULTICAST_IP:0.0.0.0,fork -"
echo ""
echo "然后在这台电脑发送测试消息..."
echo ""

# 发送测试消息
for i in {1..5}; do
    MESSAGE="{\"type\":\"test\",\"timestamp\":$(date +%s),\"count\":$i}"
    echo "发送: $MESSAGE"
    echo "$MESSAGE" | socat - UDP4-DATAGRAM:$MULTICAST_IP:$MULTICAST_PORT,broadcast
    sleep 1
done

echo ""
echo "测试完成！检查另一台设备是否收到了 5 条消息。"
