#!/system/bin/sh
# Auto-enable Wi-Fi ADB (Wireless Debugging + static TCP 5555) when on your trusted Wi-Fi.
# Automatically disables TCP 5555 when away from it.
# Set HOME_SUBNET_RE to match your own wlan0 subnet (example: 192.168.0.0/24 -> 'inet 192\.168\.0\.').
HOME_SUBNET_RE='inet 192\.168\.1\.'

# Wait for Android boot to complete
while [ "$(getprop sys.boot_completed)" != "1" ]; do
    sleep 2
done

(
    while true; do
        if ip -4 addr show wlan0 2>/dev/null | grep -qE "$HOME_SUBNET_RE"; then
            if [ "$(settings get global adb_wifi_enabled 2>/dev/null)" != "1" ]; then
                settings put global adb_wifi_enabled 1
            fi
            if [ "$(getprop service.adb.tcp.port)" != "5555" ]; then
                setprop service.adb.tcp.port 5555
                stop adbd
                start adbd
            fi
        else
            if [ "$(getprop service.adb.tcp.port)" = "5555" ]; then
                setprop service.adb.tcp.port -1
                stop adbd
                start adbd
            fi
        fi
        sleep 15
    done
) &
