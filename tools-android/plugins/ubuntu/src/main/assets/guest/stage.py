# Runs inside the virtual machine as process 1 at every start, before systemd: the kernel command line says
#   init=/usr/bin/python3 -- -c exec(open('/dev/vdb','rb').read(65536))
# /dev/vdb is written by the plugin: this script padded to 64 KiB, then a length line and a JSON document.
# /dev/vdc is the .deb with the modules of the kernel that is running. Every step can be repeated safely.
import json, os, shutil, subprocess, time, traceback

os.environ.update(PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", LC_ALL="C.UTF-8", HOME="/root")
LIB = "/usr/local/lib/tools-vm"


def log(text):
    print("[tools-vm] " + text, flush=True)


def run(*args, **kw):
    return subprocess.run(args, stdin=subprocess.DEVNULL, **kw).returncode


def write(path, text, mode=0o644):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    data = text.encode()
    try:
        with open(path, "rb") as f:
            same = f.read() == data
    except OSError:
        same = False
    if not same:
        if os.path.islink(path):
            os.unlink(path)
        tmp = path + ".tools-new"
        with open(tmp, "wb") as f:
            f.write(data)
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp, path)
    os.chmod(path, mode)


def link(target, path):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    if os.path.lexists(path):
        if os.path.islink(path) and os.readlink(path) == target:
            return
        os.unlink(path)
    os.symlink(target, path)


def mounts():
    for kind, where in (("proc", "/proc"), ("sysfs", "/sys"), ("tmpfs", "/run")):
        if not os.path.ismount(where):
            run("mount", "-t", kind, kind, where)


def modules(size):
    release = os.uname().release
    target = "/usr/lib/modules/" + release
    if os.path.exists(target + "/.tools-vm") or not size:
        return
    log("installing kernel modules " + release)
    work = "/var/tmp/tools-vm-modules"
    shutil.rmtree(work, ignore_errors=True)
    os.makedirs(work)
    with open("/dev/vdc", "rb") as src, open(work + "/m.deb", "wb") as dst:
        while size:
            block = src.read(min(size, 1 << 20))
            if not block:
                raise OSError("module package is cut off")
            dst.write(block)
            size -= len(block)
    subprocess.run(["dpkg-deb", "-x", work + "/m.deb", work + "/x"], check=True)
    found = next(p for p in (work + "/x/usr/lib/modules/", work + "/x/lib/modules/") if os.path.isdir(p + release))
    shutil.rmtree(target, ignore_errors=True)
    shutil.move(found + release, target)
    subprocess.run(["depmod", release], check=True)
    os.sync()
    write(target + "/.tools-vm", "ok\n")
    shutil.rmtree(work, ignore_errors=True)


def user(name):
    if run("id", name, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL) != 0:
        log("creating user " + name)
        with open("/etc/group") as f:
            have = {line.split(":")[0] for line in f}
        groups = [g for g in ("adm", "sudo", "audio", "video", "render", "plugdev", "netdev", "dialout", "users") if g in have]
        subprocess.run(["useradd", "-m", "-s", "/bin/bash", "-G", ",".join(groups), name], check=True)
    write("/etc/sudoers.d/90-tools-vm", name + " ALL=(ALL) NOPASSWD:ALL\n", 0o440)
    hush = "/home/" + name + "/.hushlogin"
    if not os.path.exists(hush):
        write(hush, "")


def system(cfg):
    write("/etc/cloud/cloud-init.disabled", "Set up by the Tools app\n")
    write("/etc/fstab", "/dev/vda / ext4 rw,noatime,discard,errors=remount-ro 0 0\n")
    write("/etc/hostname", cfg["hostname"] + "\n")
    write("/etc/hosts", "127.0.0.1 localhost\n127.0.1.1 " + cfg["hostname"] + "\n::1 localhost ip6-localhost ip6-loopback\n")
    if os.path.exists("/usr/share/zoneinfo/" + cfg["timezone"]):
        link("/usr/share/zoneinfo/" + cfg["timezone"], "/etc/localtime")
        write("/etc/timezone", cfg["timezone"] + "\n")
    write("/etc/netplan/50-cloud-init.yaml",
          "network:\n  version: 2\n  ethernets:\n    vm:\n      match: {name: \"e*\"}\n      dhcp4: true\n"
          "      dhcp6: true\n      optional: true\n", 0o600)
    write("/etc/modules-load.d/tools-vm.conf", "vmw_vsock_virtio_transport\n")
    # The kernel comes with the plugin, so packages that would install another one are held back.
    write("/etc/apt/preferences.d/tools-vm-kernel",
          "Package: linux-image-* linux-modules-* linux-headers-* linux-virtual* linux-generic*\nPin: release *\nPin-Priority: -1\n")
    for unit in ("serial-getty@ttyS0.service", "serial-getty@hvc0.service", "getty@tty1.service",
                 "systemd-networkd-wait-online.service", "multipathd.service", "multipathd.socket",
                 "ModemManager.service", "grub-common.service", "grub-initrd-fallback.service"):
        link("/dev/null", "/etc/systemd/system/" + unit)
    run("ssh-keygen", "-A", stdout=subprocess.DEVNULL)


def main():
    mounts()
    with open("/dev/vdb", "rb") as f:
        f.seek(65536)
        cfg = json.loads(f.read(int(f.readline())))
    if cfg["epoch"] > time.time():
        time.clock_settime(time.CLOCK_REALTIME, cfg["epoch"])
    run("resize2fs", "/dev/vda", stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    modules(cfg["modulesSize"])
    system(cfg)
    user(cfg["user"])
    write(LIB + "/agent.py", cfg["agent"], 0o755)
    write(LIB + "/desktop.sh", cfg["desktop"], 0o755)
    write(LIB + "/desktop-style.py", cfg["desktopStyle"])
    write(LIB + "/install-desktop.sh", cfg["installDesktop"], 0o755)
    write("/etc/systemd/system/tools-vm-agent.service", cfg["agentUnit"])
    write("/etc/systemd/system/tools-vm-desktop.service", cfg["desktopUnit"])
    link("/etc/systemd/system/tools-vm-agent.service", "/etc/systemd/system/multi-user.target.wants/tools-vm-agent.service")
    os.sync()
    log("setup done")


try:
    main()
except BaseException:
    traceback.print_exc()
    log("setup failed, starting anyway")
os.execv("/sbin/init", ["/sbin/init"])
