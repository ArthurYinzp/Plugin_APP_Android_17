"""Gives the Xfce session its look: dark top bar, dock, Yaru theme, sizes that fit the screen's density.

Runs as the user before every session. The look is written once per STYLE number, so later changes made in the
settings stay; when the density changes, only the sizes are adapted.
"""
import glob, os, sys
from xml.sax.saxutils import quoteattr

STYLE = "1"
HOME = os.path.expanduser("~")
CONF = HOME + "/.config/"
XFCONF = CONF + "xfce4/xfconf/xfce-perchannel-xml/"
MARK = CONF + "tools-vm-style"
FIREFOX = "/var/lib/snapd/desktop/applications/firefox_firefox.desktop"

dpi = int(sys.argv[1])
scale = dpi / 96


def px(size):
    return round(size * scale)


def variant():
    return "" if scale < 1.25 else "-hdpi" if scale < 1.75 else "-xhdpi"


def write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as f:
        f.write(text)


def prop(name, value, inner=""):
    if value is None:
        head = 'type="empty"'
    elif isinstance(value, list):
        head = 'type="array"'
        inner = "".join('<value type="%s" value=%s/>' % (kind(v), quoteattr(text(v))) for v in value) + inner
    else:
        head = 'type="%s" value=%s' % (kind(value), quoteattr(text(value)))
    return '<property name="%s" %s>%s</property>' % (name, head, inner)


def kind(v):
    return "bool" if isinstance(v, bool) else "int" if isinstance(v, int) else "double" if isinstance(v, float) else "string"


def text(v):
    return str(v).lower() if isinstance(v, bool) else str(v)


def tree(values):
    """{"a/b": 1} as nested properties."""
    root = {}
    for path, value in values.items():
        *parents, last = path.split("/")
        node = root
        for part in parents:
            node = node.setdefault(part, [None, {}])[1]
        node.setdefault(last, [None, {}])[0] = value

    def render(nodes):
        return "".join(prop(name, value, render(below)) for name, (value, below) in nodes.items())
    return render(root)


def channel(name, values):
    write(XFCONF + name + ".xml", '<?xml version="1.1" encoding="UTF-8"?>\n<channel name="%s" version="1.0">%s</channel>\n'
          % (name, tree(values)))


def sizes():
    """Everything that depends on the density, as channel -> property -> value."""
    return {
        "xsettings": {"Xft/DPI": dpi, "Gtk/CursorThemeSize": px(24)},
        "xfwm4": {"general/theme": "Yaru-dark" + variant()},
        "xfce4-panel": {"panels/panel-1/size": px(30), "panels/panel-1/icon-size": px(18),
                        "panels/panel-2/size": px(50), "panels/panel-2/icon-size": px(38),
                        "plugins/plugin-1/menu-width": px(460), "plugins/plugin-1/menu-height": px(520)},
        "xfce4-desktop": {"desktop-icons/icon-size": px(48)},
    }


def wallpaper():
    for pattern in ("manuej-Vor*", "Resolute*", "xfce/*"):
        found = sorted(glob.glob("/usr/share/backgrounds/" + pattern))
        if found:
            return found[0]
    return ""


def launcher(name, icon):
    """Xfce's programs bring their own old icons; a copy of the menu entry uses the theme's instead."""
    source, target = "/usr/share/applications/%s.desktop" % name, HOME + "/.local/share/applications/%s.desktop" % name
    if not os.path.exists(source):
        return None
    with open(source) as f:
        write(target, "".join("Icon=" + icon + "\n" if line.startswith("Icon=") else line for line in f))
    return target


def style():
    size = sizes()
    channel("xsettings", {
        "Net/ThemeName": "Yaru-dark", "Net/IconThemeName": "Yaru-dark", "Net/EnableEventSounds": False,
        "Gtk/FontName": "Ubuntu 11", "Gtk/MonospaceFontName": "Ubuntu Mono 13", "Gtk/CursorThemeName": "Yaru",
        "Gtk/DecorationLayout": ":minimize,maximize,close", "Gtk/DialogsUseHeader": True,
        "Xft/Antialias": 1, "Xft/Hinting": 1, "Xft/HintStyle": "hintslight", "Xft/RGBA": "none", **size["xsettings"]})
    channel("xfwm4", {
        "general/title_font": "Ubuntu Bold 11", "general/title_alignment": "center", "general/button_layout": "|HMC",
        "general/use_compositing": True, "general/show_frame_shadow": True, "general/show_popup_shadow": True,
        "general/show_dock_shadow": False, "general/workspace_count": 1, "general/placement_ratio": 100,
        "general/borderless_maximize": True, "general/tile_on_move": True, **size["xfwm4"]})
    bar, dock = "panels/panel-1/", "panels/panel-2/"
    channel("xfce4-panel", {
        "configver": 2, "panels": [1, 2], "panels/dark-mode": True,
        bar + "position": "p=6;x=0;y=0", bar + "position-locked": True, bar + "length": 100.0,
        bar + "plugin-ids": [1, 2, 3, 4, 5, 6, 7],
        dock + "position": "p=10;x=0;y=0", dock + "position-locked": True, dock + "length": 1.0,
        dock + "length-adjust": True, dock + "plugin-ids": [21],
        "plugins/plugin-1": "whiskermenu", "plugins/plugin-1/button-icon": "view-app-grid-symbolic",
        "plugins/plugin-1/show-button-title": False, "plugins/plugin-1/show-button-icon": True,
        "plugins/plugin-1/launcher-icon-size": 3, "plugins/plugin-1/category-icon-size": 1,
        "plugins/plugin-1/position-search-alternate": False, "plugins/plugin-1/favorites": [
            "firefox_firefox.desktop", "thunar.desktop", "xfce4-terminal.desktop", "org.xfce.mousepad.desktop",
            "xfce4-taskmanager.desktop", "xfce-settings-manager.desktop"],
        "plugins/plugin-2": "separator", "plugins/plugin-2/expand": True, "plugins/plugin-2/style": 0,
        "plugins/plugin-3": "clock", "plugins/plugin-3/digital-layout": 3,
        "plugins/plugin-3/digital-time-font": "Ubuntu Medium 11", "plugins/plugin-3/digital-time-format": "%a %-d %b   %H:%M",
        "plugins/plugin-4": "separator", "plugins/plugin-4/expand": True, "plugins/plugin-4/style": 0,
        "plugins/plugin-5": "systray", "plugins/plugin-5/square-icons": True,
        "plugins/plugin-6": "notification-plugin",
        "plugins/plugin-7": "separator", "plugins/plugin-7/style": 0,
        "plugins/plugin-21": "docklike", **size["xfce4-panel"]})
    image = wallpaper()
    backdrop = "backdrop/screen0/monitorVNC-0/workspace0/"
    channel("xfce4-desktop", {
        backdrop + "last-image": image, backdrop + "image-style": 5, backdrop + "color-style": 0,
        "desktop-icons/style": 2, "desktop-icons/file-icons/show-home": False,
        "desktop-icons/file-icons/show-filesystem": False, "desktop-icons/file-icons/show-trash": False,
        "desktop-icons/file-icons/show-removable": False, **size["xfce4-desktop"]})
    apps = [FIREFOX] + [launcher(*app) for app in (
        ("thunar", "system-file-manager"), ("xfce4-terminal", "utilities-terminal"),
        ("org.xfce.mousepad", "accessories-text-editor"), ("xfce4-taskmanager", "utilities-system-monitor"),
        ("xfce-settings-manager", "preferences-system"))]
    write(CONF + "xfce4/panel/docklike-21.rc", "[user]\npinned=%s;\nindicatorStyle=3\nindicatorColorFromTheme=false\n"
          "indicatorColor=rgb(233,84,32)\ninactiveColor=rgb(170,170,170)\nshowPreviews=false\nmiddleButtonBehavior=2\n"
          % ";".join(app for app in apps if app))
    write(CONF + "gtk-3.0/gtk.css", """/* Written by the Tools app. */
.xfce4-panel.background { background-color: rgba(22, 22, 26, 0.88); color: #f4f4f5; border: none; }
.xfce4-panel button { border: none; border-radius: 8px; box-shadow: none; }
""")
    channel("xfce4-terminal", {
        "font-name": "Ubuntu Mono 13", "misc-menubar-default": False, "scrolling-bar": "TERMINAL_SCROLLBAR_NONE",
        "color-background": "#1b1b1f", "color-foreground": "#ececf1"})


try:
    with open(MARK) as f:
        done, old = f.read().split()
except (OSError, ValueError):
    done, old = "", ""
if done != STYLE:
    style()
elif old != str(dpi):
    # Printed for desktop.sh, which applies them once the settings service runs.
    for name, values in sizes().items():
        for path, value in values.items():
            print(name, "/" + path, kind(value), text(value))
write(MARK, STYLE + " " + str(dpi) + "\n")
