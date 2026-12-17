#!/bin/bash
set -e

# SSH Setup
ls /etc/ssh/*_key >/dev/null 2>&1 || ssh-keygen -A

# Run Android / ROS 2 bridge
source /etc/profile.d/ros2.sh
ros2 launch android_bridge android_bridge.launch.py &

# Live app info
while :; do
  launch=$(pgrep -of 'ros2 launch android_bridge') && environ=$(tr '\0' '\n' < /proc/$launch/environ 2>/dev/null) || environ=
  {
    echo "IP=$(hostname -I | grep -oE '([0-9]+\.){3}[0-9]+' | head -n1)"
    echo "PORT=$(sshd -T | awk '$1 == "port" { print $2 }')"
    echo "ROS_DOMAIN_ID=$(sed -n 's/^ROS_DOMAIN_ID=//p' <<< "$environ")"
    echo "RMW_IMPLEMENTATION=$(sed -n 's/^RMW_IMPLEMENTATION=//p' <<< "$environ")"
  } > /run/androsid/status.tmp 2>/dev/null && mv /run/androsid/status.tmp /run/androsid/status
  sleep 1
done &

# Start SSH server
exec /usr/sbin/sshd -D -e
