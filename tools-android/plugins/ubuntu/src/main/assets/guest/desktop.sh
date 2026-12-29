#!/bin/bash
# An Xfce session on a virtual screen that only this machine can reach (loopback); the app connects over vsock.
export DISPLAY=:1 LANG="${LANG:-C.UTF-8}" XDG_SESSION_TYPE=x11
export DBUS_SESSION_BUS_ADDRESS="unix:path=$XDG_RUNTIME_DIR/bus"
rm -f /tmp/.X1-lock /tmp/.X11-unix/X1
Xtigervnc :1 -geometry "${WIDTH}x${HEIGHT}" -depth 24 -dpi "$DPI" -rfbport 5901 -localhost=1 \
    -SecurityTypes None -AcceptSetDesktopSize=1 -AlwaysShared=1 -FrameRate=60 -desktop Ubuntu &
server=$!
trap 'kill $server 2>/dev/null' EXIT
for _ in $(seq 100); do [ -S /tmp/.X11-unix/X1 ] && break; sleep 0.1; done
systemctl --user import-environment DISPLAY XDG_SESSION_TYPE 2>/dev/null
(
    for _ in $(seq 50); do xfconf-query -c xsettings -l >/dev/null 2>&1 && break; sleep 0.2; done
    xfconf-query -c xsettings -p /Xft/DPI -n -t int -s "$DPI"
    xfconf-query -c xfce4-session -p /general/SaveOnExit -n -t bool -s false
) &
startxfce4
