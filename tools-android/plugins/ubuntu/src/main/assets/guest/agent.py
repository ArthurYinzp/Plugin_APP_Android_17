#!/usr/bin/python3
"""Serves the Tools app over vsock. Each connection starts with one JSON line and gets one JSON line back.

Only the Android side (CID 2) is accepted; nothing listens on the network.
"""
import fcntl, glob, json, os, pty, pwd, shutil, signal, socket, struct, subprocess, sys, termios, threading, time

PORT = 5000
HOST_CID = 2
USER = sys.argv[1] if len(sys.argv) > 1 else "ubuntu"
LIB = "/usr/local/lib/tools-vm"
VNC_PORT = 5901


def read_line(conn):
    data = bytearray()
    while not data.endswith(b"\n"):
        block = conn.recv(1)  # one at a time: what follows the line belongs to the stream
        if not block or len(data) > 4 << 20:
            raise ConnectionError("no request")
        data += block
    return json.loads(data)


def read_exact(conn, size):
    data = bytearray()
    while len(data) < size:
        block = conn.recv(size - len(data))
        if not block:
            raise ConnectionError("closed")
        data += block
    return bytes(data)


def answer(conn, **values):
    conn.sendall(json.dumps(values).encode() + b"\n")


def as_user(*args, **kw):
    entry = pwd.getpwnam(USER)
    env = dict(HOME=entry.pw_dir, USER=USER, LOGNAME=USER, PATH="/usr/local/bin:/usr/bin:/bin", LANG="C.UTF-8", DISPLAY=":1")
    return subprocess.run(args, user=entry.pw_uid, group=entry.pw_gid, extra_groups=os.getgrouplist(USER, entry.pw_gid),
                          cwd=entry.pw_dir, env=env, **kw)


def downloads():
    entry = pwd.getpwnam(USER)
    path = os.path.join(entry.pw_dir, "Downloads")
    if not os.path.isdir(path):
        os.mkdir(path)
        os.chown(path, entry.pw_uid, entry.pw_gid)
    return path, entry


def desktop_installed():
    return shutil.which("Xtigervnc") is not None and shutil.which("startxfce4") is not None


def desktop_old():
    """Installed by an earlier version of the app, without the packages desktop-style.py needs."""
    return desktop_installed() and not (os.path.isdir("/usr/share/themes/Yaru-dark")
                                        and glob.glob("/usr/lib/*/xfce4/panel/plugins/libdocklike.so"))


def addresses():
    try:
        links = json.loads(subprocess.run(["ip", "-j", "-4", "addr"], capture_output=True, timeout=5).stdout)
        return [a["local"] for l in links if l["ifname"] != "lo" for a in l["addr_info"]]
    except Exception:
        return []


def op_info(conn, req):
    release = {}
    with open("/etc/os-release") as f:
        for line in f:
            key, _, value = line.strip().partition("=")
            release[key] = value.strip('"')
    disk = shutil.disk_usage("/")
    answer(conn, ok=True, release=release.get("PRETTY_NAME", "Ubuntu"), kernel=os.uname().release, desktop=desktop_installed(),
           oldDesktop=desktop_old(),
           addresses=addresses(), diskTotal=disk.total, diskFree=disk.free, cpus=os.cpu_count())


def op_shell(conn, req):
    size = struct.pack("HHHH", req["rows"], req["cols"], 0, 0)
    pid, fd = pty.fork()
    if pid == 0:
        try:
            fcntl.ioctl(0, termios.TIOCSWINSZ, size)
            for number in (signal.SIGPIPE, signal.SIGINT, signal.SIGCHLD):
                signal.signal(number, signal.SIG_DFL)
            env = dict(TERM="xterm-256color", COLORTERM="truecolor", LANG="C.UTF-8",
                       PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", HOME="/root")
            if req.get("run") == "install-desktop":
                os.execve("/bin/bash", ["bash", LIB + "/install-desktop.sh", USER], env)
            os.execve("/usr/bin/login", ["login", "-p", "-f", USER], env)
        finally:
            os._exit(127)
    answer(conn, ok=True)

    def to_shell():
        try:
            while True:
                kind, length = struct.unpack(">BI", read_exact(conn, 5))
                data = read_exact(conn, length)
                if kind == 0:
                    while data:
                        data = data[os.write(fd, data):]
                elif kind == 1:
                    cols, rows = struct.unpack(">HH", data)
                    fcntl.ioctl(fd, termios.TIOCSWINSZ, struct.pack("HHHH", rows, cols, 0, 0))
        except (OSError, ConnectionError):
            pass
        if not ended.is_set():  # afterwards the number may belong to another process
            os.kill(pid, signal.SIGHUP)

    ended = threading.Event()
    threading.Thread(target=to_shell, daemon=True).start()
    status = 0
    try:
        while True:
            try:
                data = os.read(fd, 65536)
            except OSError:
                # Also happens for a moment while login reopens the terminal, so only believe it once the shell is gone.
                status = status or os.waitpid(pid, os.WNOHANG)[0]
                if status:
                    break
                time.sleep(0.02)
                continue
            conn.sendall(data)
    except OSError:
        pass
    finally:
        try:
            conn.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass
        if not status:
            os.kill(pid, signal.SIGHUP)
            os.waitpid(pid, 0)
        ended.set()
        os.close(fd)


def pump(src, dst):
    try:
        while True:
            data = src.recv(262144)
            if not data:
                break
            dst.sendall(data)
    except OSError:
        pass
    try:
        dst.shutdown(socket.SHUT_WR)
    except OSError:
        pass


def op_tcp(conn, req):
    try:
        peer = socket.create_connection(("127.0.0.1", req["port"]), timeout=10)
    except OSError as e:
        answer(conn, ok=False, error=str(e))
        return
    with peer:
        peer.settimeout(None)
        peer.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        answer(conn, ok=True)
        back = threading.Thread(target=pump, args=(peer, conn), daemon=True)
        back.start()
        pump(conn, peer)
        back.join()


def op_put(conn, req):
    folder, entry = downloads()
    name = os.path.basename(req["name"]).strip() or "file"
    if name in (".", ".."):
        name = "file"
    stem, ext = os.path.splitext(name)
    path, n = os.path.join(folder, name), 1
    while os.path.exists(path):
        path, n = os.path.join(folder, "%s (%d)%s" % (stem, n, ext)), n + 1
    answer(conn, ok=True)
    part = path + ".part"
    try:
        # Length-prefixed blocks, because the sender may not know the size; an empty one ends the file.
        with open(part, "wb") as f:
            os.chown(part, entry.pw_uid, entry.pw_gid)
            while True:
                length = struct.unpack(">I", read_exact(conn, 4))[0]
                if length == 0:
                    break
                f.write(read_exact(conn, length))
        os.rename(part, path)
    except BaseException:
        if os.path.exists(part):
            os.unlink(part)
        raise
    answer(conn, ok=True, path=path)


def op_list(conn, req):
    folder, _ = downloads()
    files = [dict(name=e.name, size=e.stat().st_size) for e in os.scandir(folder) if e.is_file() and not e.name.endswith(".part")]
    answer(conn, ok=True, files=sorted(files, key=lambda f: f["name"].lower()))


def op_get(conn, req):
    folder, _ = downloads()
    with open(os.path.join(folder, os.path.basename(req["name"])), "rb") as f:
        size = os.fstat(f.fileno()).st_size
        answer(conn, ok=True, size=size)
        while size:
            data = f.read(min(size, 262144))
            if not data:
                break
            conn.sendall(data)
            size -= len(data)


def listening(port):
    try:
        socket.create_connection(("127.0.0.1", port), timeout=1).close()
        return True
    except OSError:
        return False


def op_desktop(conn, req):
    if not desktop_installed():
        answer(conn, ok=False, error="The desktop is not installed")
        return
    if not listening(VNC_PORT):
        width, height, dpi = int(req["width"]), int(req["height"]), int(req["dpi"])
        with open("/run/tools-vm-desktop.env", "w") as f:
            f.write("WIDTH=%d\nHEIGHT=%d\nDPI=%d\n" % (width, height, dpi))
        subprocess.run(["systemctl", "restart", "tools-vm-desktop.service"], timeout=30)
        for _ in range(100):
            if listening(VNC_PORT):
                break
            time.sleep(0.2)
        else:
            log = subprocess.run(["journalctl", "-u", "tools-vm-desktop", "-n", "15", "--no-pager", "-o", "cat"],
                                 capture_output=True, text=True).stdout
            answer(conn, ok=False, error="The desktop did not start\n" + log)
            return
    answer(conn, ok=True, port=VNC_PORT)


def op_clip_set(conn, req):
    # xclip stays in the background to serve the text, so its output must not be waited for.
    done = as_user("xclip", "-selection", "clipboard", "-i", input=req["text"].encode(),
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=10)
    answer(conn, ok=done.returncode == 0)


def op_clip_get(conn, req):
    done = as_user("timeout", "3", "xclip", "-selection", "clipboard", "-o", capture_output=True)
    answer(conn, ok=True, text=done.stdout.decode(errors="replace") if done.returncode == 0 else "")


def op_time(conn, req):
    if abs(time.time() - req["epoch"]) > 2:
        time.clock_settime(time.CLOCK_REALTIME, req["epoch"])
    answer(conn, ok=True)


def op_poweroff(conn, req):
    answer(conn, ok=True)
    subprocess.run(["systemctl", "poweroff", "--no-block"])


OPS = {name[3:]: f for name, f in list(globals().items()) if name.startswith("op_")}


def serve(conn):
    with conn:
        try:
            req = read_line(conn)
            OPS[req["op"]](conn, req)
        except (ConnectionError, BrokenPipeError):
            pass
        except Exception as e:
            try:
                answer(conn, ok=False, error="%s: %s" % (type(e).__name__, e))
            except OSError:
                pass


def main():
    server = socket.socket(socket.AF_VSOCK, socket.SOCK_STREAM)
    server.bind((socket.VMADDR_CID_ANY, PORT))
    server.listen(64)
    print("ready", flush=True)
    while True:
        conn, (cid, _) = server.accept()
        if cid != HOST_CID:
            conn.close()
            continue
        threading.Thread(target=serve, args=(conn,), daemon=True).start()


if __name__ == "__main__":
    main()
