#!/bin/bash
# Shown in a terminal of the app. $1 is the user.
export DEBIAN_FRONTEND=noninteractive
fail() { echo; echo "=== Not finished: $1. Check the network and try again. ==="; sleep 2; exit 1; }
apt-get -o DPkg::Lock::Timeout=300 update || fail "package lists"
apt-get -o DPkg::Lock::Timeout=300 install -y --no-install-recommends \
    xfce4 xfce4-terminal xfce4-taskmanager xfce4-notifyd thunar mousepad ristretto \
    tigervnc-standalone-server tigervnc-tools dbus-user-session dbus-x11 xclip x11-xserver-utils \
    yaru-theme-gtk yaru-theme-icon fonts-ubuntu ubuntu-wallpapers-resolute librsvg2-common \
    xfce4-whiskermenu-plugin xfce4-docklike-plugin \
    adwaita-icon-theme elementary-xfce-icon-theme fonts-noto-cjk fonts-noto-color-emoji fonts-dejavu-core || fail "desktop packages"
echo; echo "=== Firefox (from the Snap Store) ==="
snap wait system seed.loaded
snap install firefox || echo "Firefox was not installed. Later: sudo snap install firefox"
echo; echo "=== The desktop is ready. ==="
