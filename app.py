"""Ultimate AI Plugin System — a small, dependency-free plugin host.

One process, standard library only. Plugins under ``plugins/`` are discovered
by reading their source (never importing it), loaded on demand in a worker
thread, mounted at ``/<slug>`` and unloaded again without restarting.

Layout: configuration · request authority · plugin model · source peeking ·
dependency checks · registry · HTTP handler · server lifecycle.
"""
from __future__ import annotations

__version__ = "14.4.2"
__author__ = "ZhongpengYin"
__license__ = "MIT"

import ast
import contextlib
import errno
import gc
import hashlib
import importlib.util
import ipaddress
import json
import logging
import math
import os
import platform
import re
import selectors
import signal
import socket
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any
from urllib.parse import parse_qs, unquote, urlsplit

# Rarely needed modules (argparse, gzip, importlib.metadata, logging.handlers,
# subprocess, sysconfig, webbrowser) are imported where they are used, so an
# idle host never pays for them.

# ── Configuration ───────────────────────────────────────────────────────────

HOST = "127.0.0.1"
PORT = 8000
PORT_SCAN = 20
MAX_BODY = 10 * 1024 * 1024

BASE_DIR = Path(__file__).parent.resolve()
PLUGIN_DIR = BASE_DIR / "plugins"
UI_FILE = BASE_DIR / "index.html"

PYCACHE_DIR = BASE_DIR / ".pycache"
sys.pycache_prefix = str(PYCACHE_DIR)

HEALTH_TTL = 1.0
HEALTH_TIMEOUT = 3.0  # a health() slower than this is reported as unhealthy
GZIP_MIN = 4096
GZIP_LEVEL = 1
LOOPBACK = frozenset(("127.0.0.1", "::1", "::ffff:127.0.0.1", "localhost"))
SSE_KEEPALIVE = 10.0
SSE_MAX_SECONDS = 3600.0
SSE_MAX_STREAMS = 64  # each open event stream holds one thread
CONN_TIMEOUT = 30
IDLE_POLL = 0.5  # how often an idle keep-alive connection checks for shutdown
PIP_TIMEOUT = 1800.0
ENVS_FILE = BASE_DIR / "envs.json"
FORCE_EXIT_AFTER = 2.0  # seconds a repeated stop signal is ignored for
_BUSY_STAGE = "Busy — retry unload"
UNLOAD_WAIT = 15.0  # how long an unload waits for a request still inside the plugin
DRAIN_WAIT = 3.0  # how long exit waits for requests after the plugins are unloaded

LOG_DIR = BASE_DIR / "logs"
LOG_FILE = LOG_DIR / "app.log"
LOG_MAX_BYTES = 2 * 1024 * 1024
LOG_BACKUPS = 3
LOG_FORMAT = "[%(asctime)s] %(levelname)s %(name)s: %(message)s"

RESERVED_SLUGS = {"api"}
HTML = "text/html; charset=utf-8"
JSON = "application/json; charset=utf-8"

_START_TIME = time.monotonic()

# Set by main() once the listening socket is known.
ALLOWED_AUTHORITIES: frozenset = frozenset()
BIND_ANY = False
BOUND_PORT = PORT

logging.basicConfig(level=logging.INFO, format=LOG_FORMAT, datefmt="%H:%M:%S")
log = logging.getLogger("app")


def _install_file_log(path: Path) -> None:
    import logging.handlers
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        handler = logging.handlers.RotatingFileHandler(
            path, maxBytes=LOG_MAX_BYTES, backupCount=LOG_BACKUPS,
            encoding="utf-8")
        handler.setLevel(logging.INFO)
        handler.setFormatter(logging.Formatter(LOG_FORMAT, "%Y-%m-%d %H:%M:%S"))
        logging.getLogger().addHandler(handler)
        log.info("Logging to %s", path)
    except OSError as exc:
        log.warning("File logging disabled: %s", exc)


class _HostError(RuntimeError):
    """A failure the host itself diagnosed; its message is the whole story."""


def _describe(exc: BaseException) -> str:
    name = "RuntimeError" if isinstance(exc, _HostError) else type(exc).__name__
    return f"{name}: {exc}"


# ── Request authority (DNS-rebinding and cross-origin defence) ──────────────

def _is_ip_literal(host: str) -> bool:
    if not host:
        return False
    if host.startswith("["):
        if not host.endswith("]"):
            return False
        host = host[1:-1].split("%", 1)[0]
    try:
        ipaddress.ip_address(host)
    except ValueError:
        return False
    return True


def _split_authority(authority: str) -> tuple[str, str]:
    a = authority.strip().lower()
    if a.startswith("["):
        end = a.find("]")
        if end < 0:
            return a, ""
        rest = a[end + 1:]
        return a[:end + 1], rest[1:] if rest.startswith(":") else ""
    host, _, port = a.partition(":")
    return host, port


_HOSTNAME_RE = re.compile(r"^[a-z0-9]([a-z0-9-]{0,62})(\.[a-z0-9]([a-z0-9-]{0,62}))*$")


# Tailscale's address ranges and its built-in resolver ("Quad100").
_TAILNET_NETS = ("100.64.0.0/10", "fd7a:115c:a1e0::/48")
_QUAD100 = "100.100.100.100"
_TAILNET_NAMES: dict[str, str] = {}
_TAILNET_LOCK = threading.Lock()


def _read_dns_name(data: bytes, pos: int) -> tuple[str, int]:
    """A (possibly compressed) DNS name at ``pos``; returns (name, end)."""
    labels: list[str] = []
    end = None
    for _ in range(64):  # a compression loop cannot spin for ever
        length = data[pos]
        if length >= 0xC0:
            end = pos + 2 if end is None else end
            pos = ((length & 0x3F) << 8) | data[pos + 1]
            continue
        if not length:
            return ".".join(labels), (pos + 1 if end is None else end)
        labels.append(data[pos + 1:pos + 1 + length].decode("ascii", "replace"))
        pos += 1 + length
    raise ValueError("DNS name too long")


def _quad100_ptr(ip: str, timeout: float = 1.0) -> str:
    """The PTR name Tailscale's own resolver gives ``ip``; "" if none.

    Asked of 100.100.100.100 directly, never the system resolver: a LAN DNS
    server could otherwise hand back any ``*.ts.net`` name it likes.
    """
    import struct

    qname = ipaddress.ip_address(ip).reverse_pointer
    qid = os.urandom(2)
    question = (b"".join(bytes([len(part)]) + part.encode() for part in qname.split("."))
                + b"\0" + struct.pack(">HH", 12, 1))  # PTR, IN
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
            sock.settimeout(timeout)
            sock.sendto(qid + b"\x01\x00\x00\x01\x00\x00\x00\x00\x00\x00" + question,
                        (_QUAD100, 53))
            data, sender = sock.recvfrom(1500)
        if sender[0] != _QUAD100 or data[:2] != qid or data[3] & 0x0F:
            return ""
        answers = struct.unpack(">H", data[6:8])[0]
        pos = 12 + len(question)
        for _ in range(answers):
            _, pos = _read_dns_name(data, pos)
            rtype, _, _, length = struct.unpack(">HHIH", data[pos:pos + 10])
            pos += 10
            if rtype == 12:
                return _read_dns_name(data, pos)[0].lower().rstrip(".")
            pos += length
    except (OSError, ValueError, IndexError, struct.error):
        pass
    return ""


def _tailnet_name(local_ip: str) -> str:
    """This machine's MagicDNS name (``name.tailXXXX.ts.net``) for the address
    a request arrived on, or "". Looked up once per address, so a machine
    renamed in the Tailscale console is still recognised after a restart."""
    try:
        addr = ipaddress.ip_address(local_ip.split("%", 1)[0])
    except ValueError:
        return ""
    if addr.version == 6 and addr.ipv4_mapped:
        addr = addr.ipv4_mapped
    if not any(addr in ipaddress.ip_network(net) for net in _TAILNET_NETS):
        return ""
    key = str(addr)
    with _TAILNET_LOCK:
        if key in _TAILNET_NAMES:
            return _TAILNET_NAMES[key]
    name = _quad100_ptr(key)
    name = name if name.endswith(".ts.net") and _HOSTNAME_RE.match(name) else ""
    with _TAILNET_LOCK:
        _TAILNET_NAMES[key] = name
    if name:
        log.info("MagicDNS name for %s: %s", key, name)
    return name


def _build_authorities(host: str, port: int,
                       extra: tuple[str, ...] = ()) -> frozenset[str]:
    """Host/Origin authorities that name this server: loopback, the bound
    address, and the names given with ``--allow-host``. A bare host name is
    never inferred — on a hostile LAN it can be answered by anyone (LLMNR,
    mDNS), which is exactly what DNS rebinding needs."""
    names = {"127.0.0.1", "localhost", "[::1]"}
    if host and host not in ("0.0.0.0", "::"):
        h = host.lower()
        names.add(f"[{h}]" if ":" in h and not h.startswith("[") else h)
    names |= {name.strip().lower().rstrip(".") for name in extra if name.strip()}
    out = {f"{name}:{port}" for name in names}
    if port in (80, 443):
        out |= names
    return frozenset(out)


def _authority_ok(authority: str, local_ip: str = "") -> bool:
    """True when a Host/Origin authority names this server.

    Only names built at startup pass, plus this machine's exact MagicDNS name
    for ``local_ip``, the address the request arrived on. Bound to every
    address, any IP literal on our port passes too. Any other DNS name is
    refused, which is what defeats DNS rebinding.
    """
    if not authority:
        return False
    a = authority.strip().lower()
    if a in ALLOWED_AUTHORITIES:
        return True
    host, port = _split_authority(a)
    if port != str(BOUND_PORT) and not (port == "" and BOUND_PORT in (80, 443)):
        return False
    if host.endswith(".ts.net") and local_ip and host == _tailnet_name(local_ip):
        return True
    return BIND_ANY and _is_ip_literal(host)


def _same_machine(peer: str, local: str) -> bool:
    """A connection from this computer: loopback, or one whose two ends share
    an address (a browser here opening ``http://<tailscale-ip>:8000``)."""
    return peer in LOOPBACK or peer.startswith(("127.", "::ffff:127.")) or peer == local


# ── Plugin model ────────────────────────────────────────────────────────────

class WebApp:
    """A validated WEB_PLUGIN descriptor mounted at ``/<slug>``."""

    __slots__ = ("name", "slug", "display_name", "_obj", "ok", "error")

    def __init__(self, name: str) -> None:
        self.name = name
        self.slug = name
        self.display_name = name
        self._obj: Any = None
        self.ok = False
        self.error = ""

    def page(self) -> str:
        return self._obj.page()

    def page_key(self) -> str | None:
        fn = getattr(self._obj, "page_key", None)
        if not callable(fn):
            return None
        try:
            return str(fn())
        except Exception:
            return None

    def api(self, method: str, subpath: str, query: dict[str, list],
            body: dict[str, Any]) -> tuple[int, Any]:
        return self._obj.api(method, subpath, query, body)


# One condition wakes every event stream whenever any plugin changes.
_PROGRESS = threading.Condition()
_PROGRESS_VERSION = [0]


def _bump_progress() -> None:
    with _PROGRESS:
        _PROGRESS_VERSION[0] += 1
        _PROGRESS.notify_all()


class _Gate:
    """Reader/writer lock: API requests share it, unload takes it exclusively.

    Requests to one plugin run concurrently (a folder dialog or a long
    computation never stalls status polling), while unload still waits for
    in-flight requests and blocks new ones. Waiting writers take priority so
    a steady stream of polls cannot starve an unload. The exclusive side is
    re-entrant for the owning thread.
    """

    __slots__ = ("_cond", "_readers", "_writer", "_depth", "_waiting")

    def __init__(self) -> None:
        self._cond = threading.Condition(threading.Lock())
        self._readers = 0
        self._writer: int | None = None
        self._depth = 0
        self._waiting = 0

    @contextlib.contextmanager
    def shared(self):
        owned = False
        with self._cond:
            if self._writer == threading.get_ident():
                owned = True
            else:
                while self._writer is not None or self._waiting:
                    self._cond.wait()
                self._readers += 1
        try:
            yield
        finally:
            if not owned:
                self.release_shared()

    def try_shared(self) -> bool:
        """Take the shared side only if no unload holds or awaits the gate."""
        with self._cond:
            if self._writer is not None or self._waiting:
                return False
            self._readers += 1
            return True

    def release_shared(self) -> None:
        with self._cond:
            self._readers -= 1
            if not self._readers:
                self._cond.notify_all()

    @contextlib.contextmanager
    def exclusive(self, timeout: float | None = None):
        """Wait for in-flight requests, then hold off new ones. Raises
        TimeoutError if a request is still running after ``timeout``."""
        me = threading.get_ident()
        deadline = None if timeout is None else time.monotonic() + timeout
        with self._cond:
            if self._writer == me:
                self._depth += 1
            else:
                self._waiting += 1
                try:
                    while self._writer is not None or self._readers:
                        left = None if deadline is None else deadline - time.monotonic()
                        if left is not None and left <= 0:
                            raise TimeoutError("a request is still running in this plugin")
                        self._cond.wait(left)
                finally:
                    self._waiting -= 1
                    self._cond.notify_all()  # requests held back by this wait may go
                self._writer, self._depth = me, 1
        try:
            yield
        finally:
            with self._cond:
                self._depth -= 1
                if not self._depth:
                    self._writer = None
                    self._cond.notify_all()


class Entry:
    """One plugin file and its load state.

    ``lock`` serialises load/unload, ``gate`` pins the plugin while a request
    runs, ``cond`` guards the fields published to clients.
    """

    __slots__ = ("name", "path", "display_name", "slug", "loaded", "loading",
                 "pct", "stage", "error", "lock", "gate", "cond", "version",
                 "cancelled", "worker", "description", "platforms")

    def __init__(self, name: str, path: Path) -> None:
        self.name = name
        self.path = path
        self.display_name = name
        self.description = ""
        self.platforms: tuple[str, ...] = ()
        self.slug: str | None = None
        self.loaded = False
        self.loading = False
        self.pct = 0
        self.stage = ""
        self.error = ""
        self.worker: threading.Thread | None = None
        self.cancelled = threading.Event()
        self.lock = threading.RLock()
        self.gate = _Gate()
        self.cond = threading.Condition()
        self.version = 0

    def update(self, **fields: Any) -> None:
        with self.cond:
            for key, value in fields.items():
                setattr(self, key, value)
            self.version += 1
            self.cond.notify_all()
        _bump_progress()

    def refresh(self, stat: os.stat_result | None = None) -> None:
        """Re-read an idle entry's metadata and forget its last failed load.
        A loaded or loading entry is left as it is."""
        with self.cond:
            if self.loaded or self.loading:
                return
            _apply_peek(self, stat)
            self.error, self.stage, self.pct = "", "", 0
            self.version += 1

    def snapshot(self) -> dict[str, Any]:
        with self.cond:
            state = ("ready" if self.loaded else
                     "loading" if self.loading else
                     "error" if self.error else "idle")
            return {"name": self.name, "state": state, "pct": self.pct,
                    "stage": self.stage, "error": self.error,
                    "slug": self.slug, "display_name": self.display_name,
                    **_platform_info(self), "_version": self.version}


_PLATFORM_LABELS = {"macos": "macOS", "windows": "Windows"}


def _current_platform() -> str:
    system = platform.system()
    return {"Darwin": "macos", "Windows": "windows"}.get(system, system.lower())


def _platform_info(entry: Entry) -> dict[str, Any]:
    platforms = entry.platforms
    supported = not platforms or _current_platform() in platforms
    reason = "" if supported else "Available on " + ", ".join(
        _PLATFORM_LABELS.get(p, p) for p in platforms)
    return {"description": entry.description, "platforms": list(platforms),
            "supported": supported, "unsupported_reason": reason}


def _venv_instructions() -> str:
    if _current_platform() == "windows":
        return ("py -3 -m venv .venv\n"
                "    .venv\\Scripts\\python.exe -m pip install -U pip\n"
                "    .venv\\Scripts\\python.exe app.py")
    return ("python3 -m venv .venv\n"
            "    .venv/bin/python3 -m pip install -U pip\n"
            "    .venv/bin/python3 app.py")


# ── Source peeking: plugin metadata without importing the plugin ────────────

_SLUG_RE = re.compile(r"^[a-z0-9][a-z0-9_-]*$")
_DN_CONST_RE = re.compile(r"""(?m)^DISPLAY_NAME\s*=\s*['"]([^'"]+)['"]""")
_SLUG_CONST_RE = re.compile(r"""(?m)^SLUG\s*=\s*['"]([^'"]+)['"]""")
_DN_PEEK_RE = re.compile(r"""display_name\s*[:=]\s*['"]([^'"]+)['"]""")
_SLUG_PEEK_RE = re.compile(r"""slug\s*[:=]\s*['"]([^'"]+)['"]""")
_PEEK_CONSTANTS = frozenset(("REQUIRES", "DESCRIPTION", "SUPPORTED_PLATFORMS"))

_PEEK_CACHE: dict[str, tuple[tuple[int, int], dict[str, Any]]] = {}
_PEEK_LOCK = threading.Lock()


def _peek_default(path: Path) -> dict[str, Any]:
    return {"display_name": path.stem, "slug": None, "requires": (),
            "description": "", "platforms": ()}


def _module_constants(src: str) -> dict[str, Any]:
    """Literal values of the peeked module-level constants, in one parse."""
    try:
        tree = ast.parse(src)
    except (SyntaxError, ValueError):
        return {}
    found: dict[str, Any] = {}
    for node in tree.body:
        if isinstance(node, ast.Assign):
            names = [t.id for t in node.targets if isinstance(t, ast.Name)]
        elif (isinstance(node, ast.AnnAssign) and node.value is not None
              and isinstance(node.target, ast.Name)):
            names = [node.target.id]
        else:
            continue
        for name in names:
            if name in _PEEK_CONSTANTS:
                try:
                    found[name] = ast.literal_eval(node.value)
                except (ValueError, SyntaxError, TypeError, RecursionError):
                    found[name] = None
    return found


def _as_requires(value: Any) -> tuple[str, ...]:
    return tuple(str(v) for v in value) if isinstance(value, (list, tuple)) else ()


def _extract_requires(src: str) -> tuple[str, ...]:
    return _as_requires(_module_constants(src).get("REQUIRES"))


def _peek(path: Path, stat: os.stat_result | None = None) -> dict[str, Any]:
    """Metadata read from a plugin's source, cached by (mtime, size)."""
    try:
        st = stat if stat is not None else path.stat()
        key = (st.st_mtime_ns, st.st_size)
    except OSError:
        return _peek_default(path)
    cache_key = str(path)
    with _PEEK_LOCK:
        hit = _PEEK_CACHE.get(cache_key)
    if hit is not None and hit[0] == key:
        return hit[1]
    try:
        src = path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return _peek_default(path)

    info = _peek_default(path)
    m = _DN_CONST_RE.search(src) or _DN_PEEK_RE.search(src)
    if m:
        info["display_name"] = m.group(1)
    m = _SLUG_CONST_RE.search(src) or _SLUG_PEEK_RE.search(src)
    if m:
        slug = m.group(1).strip().lower()
        if _SLUG_RE.match(slug) and slug not in RESERVED_SLUGS:
            info["slug"] = slug
    constants = _module_constants(src)
    info["requires"] = _as_requires(constants.get("REQUIRES"))
    description = constants.get("DESCRIPTION")
    if isinstance(description, str):
        info["description"] = description
    platforms = constants.get("SUPPORTED_PLATFORMS")
    if (isinstance(platforms, (tuple, list))
            and all(isinstance(p, str) for p in platforms)):
        info["platforms"] = tuple(platforms)

    with _PEEK_LOCK:
        if len(_PEEK_CACHE) > 512:
            _PEEK_CACHE.clear()
        _PEEK_CACHE[cache_key] = (key, info)
    return info


def _apply_peek(entry: Entry, stat: os.stat_result | None = None) -> None:
    info = _peek(entry.path, stat)
    entry.display_name = info["display_name"]
    entry.slug = info["slug"]
    entry.description = info["description"]
    entry.platforms = info["platforms"]


# ── Dependency checks ───────────────────────────────────────────────────────

_SPEC_RE = re.compile(r"(==|!=|>=|<=|~=|>|<)\s*([0-9][^,;\s]*)")
_COMPARE = {"==": lambda c: c == 0, "!=": lambda c: c != 0,
            ">=": lambda c: c >= 0, "<=": lambda c: c <= 0,
            ">": lambda c: c > 0, "<": lambda c: c < 0}


def _module_importable(base: str) -> bool:
    for cand in (base, base.replace("-", "_")):
        try:
            if importlib.util.find_spec(cand) is not None:
                return True
        except (ImportError, ValueError):
            pass
    return False


def _distribution(name: str) -> Any:
    """The installed distribution called ``name`` (any -/_ spelling), or None."""
    import importlib.metadata as metadata
    for cand in (name, name.replace("_", "-"), name.replace("-", "_")):
        try:
            return metadata.distribution(cand)
        except metadata.PackageNotFoundError:
            continue
        except Exception:
            return None
    return None


def _installed_version(name: str) -> str | None:
    dist = _distribution(name)
    return None if dist is None else dist.version


def _version_key(version: str) -> tuple[int, ...]:
    core = re.split(r"[+ ]", version.strip(), maxsplit=1)[0]
    key: list[int] = []
    for part in re.split(r"[.\-_]", core):
        m = re.match(r"\d+", part)
        if not m:
            break
        key.append(int(m.group()))
    return tuple(key) or (0,)


def _cmp_versions(a: str, b: str) -> int:
    ka, kb = _version_key(a), _version_key(b)
    width = max(len(ka), len(kb))
    ka += (0,) * (width - len(ka))
    kb += (0,) * (width - len(kb))
    return (ka > kb) - (ka < kb)


def _spec_satisfied(installed: str, op: str, wanted: str) -> bool:
    c = _cmp_versions(installed, wanted)
    if op == "~=":
        want = _version_key(wanted)
        prefix = want[:-1] or want
        return c >= 0 and _version_key(installed)[:len(prefix)] == prefix
    check = _COMPARE.get(op)
    return check(c) if check else True


def _in_venv() -> bool:
    return sys.prefix != sys.base_prefix


def _externally_managed() -> Path | None:
    import sysconfig
    marker = Path(sysconfig.get_path("stdlib")) / "EXTERNALLY-MANAGED"
    return marker if marker.is_file() else None


def _requirement_class() -> Any:
    """packaging's ``Requirement`` (or pip's vendored copy); ImportError if
    neither is installed."""
    try:
        from packaging.requirements import Requirement
    except ImportError:
        from pip._vendor.packaging.requirements import Requirement
    return Requirement


def _requirement_problem(req: str) -> str | None:
    """Why ``req`` is not a valid PEP 508 requirement; None when it is (or
    when no parser is available to tell)."""
    try:
        Requirement = _requirement_class()
    except ImportError:
        return None
    try:
        Requirement(req)
    except Exception as exc:
        return str(exc).splitlines()[0] if str(exc) else type(exc).__name__
    return None


_URL_RE = re.compile(r"^https?://[^\s\"'<>]{3,280}$")


def _index_url() -> str:
    """The package mirror chosen in the Upgrade Center for this OS
    (envs.json), if any."""
    try:
        data = json.loads(ENVS_FILE.read_text(encoding="utf-8"))
        url = data.get(_current_platform(), {}).get("index_url", "")
    except (OSError, ValueError, AttributeError):
        return ""
    return url if isinstance(url, str) and _URL_RE.match(url) else ""


# pip's milestones, mapped onto the load bar between 10 % and 76 %.
_PIP_MILESTONES = (("Collecting", 18), ("Downloading", 30), ("Using cached", 30),
                   ("Building", 50), ("Installing collected packages", 70),
                   ("Successfully installed", 76))


def _run_pip(entry: Entry, args: list[str], label: str) -> None:
    """Run ``python -m pip <args>`` for a loading plugin.

    Its output goes to the log and, line by line, to the plugin's load stage,
    so the dashboard shows what pip is doing instead of a frozen bar. The
    child runs in its own process group: cancelling the load stops pip and
    any build backend it started.
    """
    import queue
    import subprocess
    from collections import deque

    from plugins._process_utils import isolated_process_options, terminate_process_tree

    if entry.cancelled.is_set():
        raise _HostError("Load cancelled")
    env = {**os.environ, "PYTHONUTF8": "1", "PYTHONIOENCODING": "utf-8",
           "PIP_PROGRESS_BAR": "off"}
    env.pop("PYTHONPYCACHEPREFIX", None)  # installed packages keep their own caches
    proc = subprocess.Popen([sys.executable, "-m", "pip", *args],
                            stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT, text=True, encoding="utf-8",
                            errors="replace", bufsize=1, env=env,
                            **isolated_process_options())
    lines: queue.Queue[str | None] = queue.Queue()

    def read() -> None:
        try:
            for line in proc.stdout:  # type: ignore[union-attr]
                lines.put(line)
        except (OSError, ValueError):
            pass
        finally:
            lines.put(None)

    reader = threading.Thread(target=read, daemon=True, name=f"pip-{entry.name}")
    reader.start()
    tail: deque[str] = deque(maxlen=12)
    deadline = time.monotonic() + PIP_TIMEOUT
    shown = 0.0
    code = None
    try:
        while True:
            if entry.cancelled.is_set():
                raise _HostError("Load cancelled")
            if time.monotonic() > deadline:
                raise _HostError(f"{label} took longer than {PIP_TIMEOUT / 60:.0f} minutes")
            try:
                line = lines.get(timeout=0.2)
            except queue.Empty:
                continue
            if line is None:
                break
            line = line.strip()
            if not line:
                continue
            log.info("pip (%s): %s", entry.name, line)
            tail.append(line)
            pct = entry.pct
            for prefix, value in _PIP_MILESTONES:
                if line.startswith(prefix):
                    pct = max(pct, value)
            now = time.monotonic()
            if pct != entry.pct or now - shown >= 0.25:
                shown = now
                entry.update(pct=pct, stage=f"{label} · {line[:96]}")
        try:
            code = proc.wait(timeout=30)
        except subprocess.TimeoutExpired:
            raise _HostError(f"{label}: pip closed its output but did not exit") from None
    finally:
        if proc.poll() is None:
            terminate_process_tree(proc)
        reader.join(timeout=2)
        if proc.stdout is not None:
            proc.stdout.close()
    if code:
        detail = " | ".join(list(tail)[-3:])
        raise _HostError(f"{label} failed (pip exit status {code})"
                         + (f": {detail}" if detail else ""))


def _requirement_met(req: str) -> bool:
    """PEP 508 check via ``packaging``, extras included; a small built-in
    parser (name and version only) otherwise."""
    try:
        Requirement = _requirement_class()
    except ImportError:
        return _basic_requirement_met(req)
    try:
        return _parsed_requirement_met(Requirement(req), Requirement, set())
    except ValueError:
        return False


def _parsed_requirement_met(req: Any, Requirement: Any,
                            seen: set[tuple[str, str]]) -> bool:
    """``req`` is installed at a matching version, and so is everything its
    extras pull in (``pkg[extra]`` is not met by ``pkg`` alone)."""
    if req.marker is not None and not req.marker.evaluate({"extra": ""}):
        return True
    dist = _distribution(req.name)
    if dist is None or not req.specifier.contains(dist.version, prereleases=True):
        return False
    name = req.name.lower()
    extras = {e for e in req.extras if (name, e) not in seen}  # extras may cycle
    if not extras:
        return True
    seen |= {(name, e) for e in extras}
    for line in dist.requires or ():
        dep = Requirement(line)
        marker = dep.marker
        if (marker is None or "extra" not in str(marker)
                or not any(marker.evaluate({"extra": e}) for e in extras)):
            continue
        dep.marker = None
        if not _parsed_requirement_met(dep, Requirement, seen):
            return False
    return True


def _basic_requirement_met(req: str) -> bool:
    req = req.split(";", 1)[0].strip()
    base = re.split(r"[\[<>=!~\s]", req, maxsplit=1)[0].strip()
    if not base:
        return True
    specs = _SPEC_RE.findall(req)
    installed = _installed_version(base)
    if installed is None:
        return _module_importable(base) and not specs
    return all(_spec_satisfied(installed, op, want) for op, want in specs)


# ── Registry ────────────────────────────────────────────────────────────────

class _Probe:
    """One in-flight ``health()`` call that any number of requests wait on."""

    __slots__ = ("started", "done", "result")

    def __init__(self) -> None:
        self.started = time.monotonic()
        self.done = threading.Event()
        self.result: tuple[bool, str] = (True, "")


class PluginRegistry:
    """Discovers, loads and unloads plugins.

    Readers never lock: ``_files``, ``apps``, ``app_order`` and ``modules``
    are replaced wholesale (copy-on-write) under ``_scan_lock``, so a request
    thread always sees one consistent snapshot.
    """

    _path_lock = threading.Lock()

    def __init__(self, plugin_dir: Path) -> None:
        self.plugin_dir = plugin_dir
        self._files: tuple[dict[str, Entry], tuple[str, ...]] = ({}, ())
        self.apps: dict[str, WebApp] = {}
        self.app_order: tuple[str, ...] = ()
        self.modules: dict[str, Any] = {}
        self._scan_lock = threading.Lock()
        self._health_cache: dict[str, tuple[float, bool, str]] = {}
        self._health_probes: dict[str, _Probe] = {}
        self._health_lock = threading.Lock()
        self._page_cache: dict[str, tuple[str, bytes, str]] = {}
        self._page_lock = threading.Lock()

    def files(self) -> tuple[dict[str, Entry], tuple[str, ...]]:
        return self._files

    @property
    def entries(self) -> dict[str, Entry]:
        return self._files[0]

    @property
    def entry_order(self) -> tuple[str, ...]:
        return self._files[1]

    # ── discovery ──

    def _scan(self) -> list[tuple[str, Path, os.stat_result | None]]:
        """(name, path, stat) of every plugin file, sorted by file name."""
        found: list[tuple[str, Path, os.stat_result | None]] = []
        try:
            with os.scandir(self.plugin_dir) as it:
                for de in it:
                    stem, ext = os.path.splitext(de.name)
                    if (ext != ".py" or stem.startswith("_")
                            or stem.lower().endswith("-hidden")):
                        continue
                    try:
                        if not de.is_file():
                            continue
                        st: os.stat_result | None = de.stat()
                    except OSError:
                        st = None
                    found.append((stem, Path(de.path), st))
        except FileNotFoundError:
            log.warning("Plugin directory not found: %s", self.plugin_dir)
        except OSError as exc:
            log.warning("Cannot list %s: %s", self.plugin_dir, exc)
        found.sort(key=lambda item: item[0] + ".py")
        return found

    def discover(self) -> None:
        """Rescan the plugin directory, keeping live plugins live.

        A file keeps its Entry for as long as it exists, so a load that
        starts during a rescan never runs on an entry the rescan dropped.
        A deleted file cancels its load if one is running and unloads it if
        it was loaded.
        """
        stale: list[Entry] = []
        with self._scan_lock:
            old_entries = self._files[0]
            entries: dict[str, Entry] = {}
            for name, path, st in self._scan():
                entry = old_entries.get(name) or Entry(name, path)
                entry.path = path
                entry.refresh(st)
                entries[name] = entry
            for name, old in old_entries.items():
                if name in entries:
                    continue
                if old.loading:
                    old.cancelled.set()
                    entries[name] = old
                elif old.loaded:
                    entries[name] = old
                    stale.append(old)
                else:
                    self._invalidate(name, old.slug)
            self._files = (entries, tuple(entries))
        for old in stale:
            self.unload(old.name)
            if not old.loaded:
                with self._scan_lock:
                    entries = self._files[0]
                    if entries.get(old.name) is old:
                        entries = {k: v for k, v in entries.items()
                                   if k != old.name}
                        self._files = (entries, tuple(entries))
        _bump_progress()
        snapshot = self._files[0]
        log.info("Discovered %d plugins (%d loaded)",
                 len(snapshot), sum(e.loaded for e in snapshot.values()))

    # ── loading ──

    def load(self, name: str) -> dict[str, Any] | None:
        entry = self.entries.get(name)
        if entry is None:
            return None
        with entry.lock:
            if not entry.loaded and not entry.loading:
                _apply_peek(entry)
                support = _platform_info(entry)
                if not support["supported"]:
                    entry.update(error=support["unsupported_reason"],
                                 stage="Unsupported platform", pct=0)
                    return self.status(name)
                entry.cancelled.clear()
                entry.update(loading=True, error="", pct=2, stage="Preparing…")
                entry.worker = threading.Thread(
                    target=self._load_worker, args=(entry,), daemon=True,
                    name=f"load-{name}")
                try:
                    entry.worker.start()
                except Exception as exc:
                    entry.worker = None
                    entry.update(loading=False, pct=0, stage="Load failed",
                                 error=_describe(exc))
        return self.status(name)

    def _validated(self, entry: Entry, module: Any) -> WebApp:
        app = self._build_web(entry.name, getattr(module, "WEB_PLUGIN", None))
        if not app.ok:
            raise _HostError(app.error.removeprefix("RuntimeError: "))
        return app

    def _load_worker(self, entry: Entry) -> None:
        def check_cancelled() -> None:
            if entry.cancelled.is_set():
                raise _HostError("Load cancelled")

        module = None
        try:
            entry.update(pct=8, stage="Checking dependencies…")
            self._install_requires(entry)
            check_cancelled()
            entry.update(pct=78, stage="Importing module…")
            module = self._import_module(entry.name, entry.path)
            with self._scan_lock:
                self._validated(entry, module)
            hook = getattr(module, "on_load", None)
            if callable(hook):
                entry.update(pct=94, stage="Initialising…")

                def progress(frac: float, stage: Any) -> None:
                    check_cancelled()
                    try:
                        step = max(0, min(5, int(5 * float(frac))))
                    except (TypeError, ValueError, OverflowError):
                        step = 0
                    entry.update(pct=94 + step, stage=str(stage))
                hook(progress)
            # entry.lock makes "mounted" and "no longer loading" one step for
            # unload(): it either cancels this load or unloads the result,
            # never slips between the two. Order: entry.lock, then _scan_lock.
            with entry.lock, self._scan_lock:
                check_cancelled()
                if self.entries.get(entry.name) is not entry:
                    raise _HostError("Load cancelled")
                app = self._validated(entry, module)
                self.modules = {**self.modules, entry.name: module}
                self.apps = {**self.apps, app.slug: app}
                self.app_order = (*self.app_order, app.slug)
                entry.update(slug=app.slug, display_name=app.display_name,
                             loaded=True, loading=False, pct=100,
                             stage="Loaded")
            self._invalidate(entry.name, entry.slug)
        except BaseException as exc:
            if module is not None:
                self._teardown(entry, [module])
            cancelled = entry.cancelled.is_set()
            entry.update(loaded=False, loading=False, pct=0,
                         stage="Load cancelled" if cancelled else "Load failed",
                         error="" if cancelled else _describe(exc))
            # The traceback is what tells a broken import from a bad config.
            log.warning("Plugin %s: %s", entry.name, exc,
                        exc_info=not cancelled and not isinstance(exc, _HostError))
        finally:
            if entry.loading:
                entry.update(loading=False)

    @staticmethod
    def _install_requires(entry: Entry) -> None:
        if all(_requirement_met(req) for req in _peek(entry.path)["requires"]):
            return
        from plugins._process_utils import package_install_lock
        with package_install_lock(entry.cancelled):
            PluginRegistry._install_requires_locked(entry)

    @staticmethod
    def _install_requires_locked(entry: Entry) -> None:
        requirements = _peek(entry.path)["requires"]
        for req in requirements:
            problem = _requirement_problem(req)
            if problem:
                raise _HostError(f"Invalid REQUIRES entry {req!r} in "
                                 f"{entry.path.name}: {problem}")
        missing = [r for r in requirements if not _requirement_met(r)]
        if not missing:
            return
        if not _in_venv() and _externally_managed() is not None:
            raise _HostError(
                "This Python is externally managed (PEP 668), so pip cannot "
                "install " + ", ".join(missing) + " into it. Run the host from "
                "a virtualenv instead:\n    " + _venv_instructions())
        if importlib.util.find_spec("pip") is None:
            log.info("pip is not present in this interpreter — bootstrapping it")
            entry.update(pct=9, stage="Setting up pip…")
            import subprocess

            from plugins._process_utils import run_checked
            try:
                run_checked([sys.executable, "-m", "ensurepip", "--default-pip"],
                            entry.cancelled)
            except subprocess.CalledProcessError as exc:
                raise _HostError(f"ensurepip failed (exit status {exc.returncode})") from exc
            importlib.invalidate_caches()
        entry.update(pct=10, stage="Installing " + ", ".join(missing) + "…")
        log.info("Plugin %s: installing %s", entry.name, ", ".join(missing))
        mirror = _index_url()
        # Every requirement goes to pip, not just the missing ones, so the
        # resolver cannot push an installed package past the plugin's bounds.
        _run_pip(entry, ["install", "--disable-pip-version-check", "--no-input",
                         *(["--index-url", mirror] if mirror else []), *requirements],
                 "Installing dependencies")
        importlib.invalidate_caches()

    @staticmethod
    def _import_module(name: str, path: Path) -> Any:
        plugin_dir = str(path.parent)
        with PluginRegistry._path_lock:
            if plugin_dir not in sys.path:
                sys.path.append(plugin_dir)
        spec = importlib.util.spec_from_file_location(f"plugin_{name}", path)
        if not spec or not spec.loader:
            raise RuntimeError("cannot create import spec")
        module = importlib.util.module_from_spec(spec)
        sys.modules[spec.name] = module
        try:
            spec.loader.exec_module(module)
        except BaseException:
            if sys.modules.get(spec.name) is module:
                sys.modules.pop(spec.name, None)
            raise
        return module

    def _build_web(self, name: str, descriptor: Any) -> WebApp:
        app = WebApp(name)
        try:
            if descriptor is None:
                raise RuntimeError("module defines no WEB_PLUGIN descriptor")
            slug = str(getattr(descriptor, "slug", "")).strip().lower()
            if not _SLUG_RE.match(slug):
                raise RuntimeError(f"invalid slug {slug!r}")
            if slug in RESERVED_SLUGS:
                raise RuntimeError(f"reserved slug {slug!r}")
            existing = self.apps.get(slug)
            if existing is not None and existing.name != name:
                raise RuntimeError(f"duplicate slug {slug!r}")
            for attr in ("page", "api"):
                if not callable(getattr(descriptor, attr, None)):
                    raise RuntimeError(f"descriptor has no callable {attr}()")
            app.slug = slug
            app.display_name = getattr(descriptor, "display_name", name)
            app._obj = descriptor
            app.ok = True
        except Exception as exc:
            app.error = _describe(exc)
            log.warning("Plugin %s invalid: %s", name, app.error)
        return app

    # ── unloading ──

    def unload(self, name: str, timeout: float = UNLOAD_WAIT) -> dict[str, Any] | None:
        """Unload a plugin, or cancel its load if one is still running.

        A failing ``on_unload`` (unsaved work) keeps the plugin mounted, and so
        does a request that is still running after ``timeout`` seconds.
        """
        entry = self.entries.get(name)
        if entry is None:
            return None
        with entry.lock:
            if entry.loading:
                entry.cancelled.set()
                entry.update(stage="Cancelling…")
            elif entry.loaded:
                module = self.modules.get(name)
                hook = getattr(module, "on_unload", None)
                try:
                    with entry.gate.exclusive(timeout):
                        self._await_health(name)
                        try:
                            if callable(hook):
                                hook()
                        except Exception as exc:
                            entry.update(error=f"Unload failed: {exc}",
                                         stage="Unsaved changes — retry unload")
                            return self.status(name)
                        with self._scan_lock:
                            self._detach(entry)
                except TimeoutError:
                    entry.update(error=f"Busy: a request has run for over {timeout:.0f}s; "
                                       "switch off again when it finishes",
                                 stage=_BUSY_STAGE)
                    return self.status(name)
                sys.modules.pop(f"plugin_{name}", None)
                del hook, module
                entry.update(loaded=False, pct=0, stage="", error="")
        gc.collect()
        return self.status(name)

    def _detach(self, entry: Entry) -> None:
        """Unmount under ``_scan_lock``: drop the app, the module, the caches."""
        name, slug = entry.name, entry.slug
        app = self.apps.get(slug) if slug is not None else None
        if app is not None and app.name == name:
            self.apps = {k: v for k, v in self.apps.items() if k != slug}
            self.app_order = tuple(k for k in self.app_order if k != slug)
        if name in self.modules:
            self.modules = {k: v for k, v in self.modules.items() if k != name}
        entry.loaded = False
        self._invalidate(name, slug)

    def _teardown(self, entry: Entry, claimed: list[Any]) -> None:
        """Release a module that was imported but never mounted."""
        if not claimed:
            return
        module = claimed.pop()
        hook = getattr(module, "on_unload", None)
        if callable(hook):
            try:
                with entry.lock:
                    hook()
            except Exception as exc:
                log.warning("Plugin %s on_unload failed: %s", entry.name, exc)
        if sys.modules.get(f"plugin_{entry.name}") is module:
            sys.modules.pop(f"plugin_{entry.name}", None)
        del hook, module
        gc.collect()

    def _invalidate(self, name: str, slug: str | None = None) -> None:
        with self._health_lock:
            self._health_cache.pop(name, None)
            self._health_probes.pop(name, None)
        if slug:
            with self._page_lock:
                self._page_cache.pop(slug, None)

    # ── reporting ──

    def status(self, name: str) -> dict[str, Any] | None:
        entry = self.entries.get(name)
        if entry is None:
            return None
        snap = entry.snapshot()
        del snap["_version"]
        return snap

    def _health_start(self, name: str) -> tuple[bool, str] | _Probe:
        """A fresh cached verdict, or the probe that is producing one."""
        with self._health_lock:
            hit = self._health_cache.get(name)
            if hit is not None and time.monotonic() - hit[0] < HEALTH_TTL:
                return hit[1], hit[2]
            probe = self._health_probes.get(name)
            fresh = probe is None
            if probe is None:
                probe = self._health_probes[name] = _Probe()
        if fresh:
            worker = threading.Thread(target=self._probe_health,
                                      args=(name, probe), daemon=True,
                                      name=f"health-{name}")
            try:
                worker.start()
            except RuntimeError:
                self._probe_health(name, probe)
        return probe

    @staticmethod
    def _health_wait(probe: _Probe) -> tuple[bool, str]:
        remaining = probe.started + HEALTH_TIMEOUT - time.monotonic()
        if probe.done.wait(max(0.0, remaining)):
            return probe.result
        waited = int(time.monotonic() - probe.started)
        return False, f"health check has not answered for {waited}s"

    def _health_many(self, names: list[str]) -> dict[str, tuple[bool, str]]:
        """The plugins' own ``health()`` verdicts, cached for HEALTH_TTL.

        Every probe starts before any is waited for, each on its own thread,
        so a page of N plugins costs at most one HEALTH_TIMEOUT, not N. A
        ``health()`` that hangs is reported as unhealthy instead of stalling
        ``/api/state``.
        """
        started = {name: self._health_start(name) for name in names}
        return {name: got if isinstance(got, tuple) else self._health_wait(got)
                for name, got in started.items()}

    def _health(self, name: str) -> tuple[bool, str]:
        return self._health_many([name])[name]

    def _await_health(self, name: str) -> None:
        """Let a ``health()`` already running finish before ``on_unload``.

        The probe does not hold the gate while the plugin answers, so a hung
        ``health()`` cannot block an unload for ever: it is given
        HEALTH_TIMEOUT, then the unload goes ahead.
        """
        with self._health_lock:
            probe = self._health_probes.get(name)
        if probe is not None and not probe.done.wait(HEALTH_TIMEOUT):
            log.warning("Plugin %s: health() still running after %gs; "
                        "unloading anyway", name, HEALTH_TIMEOUT)

    def _probe_health(self, name: str, probe: _Probe) -> None:
        """Ask the plugin's ``health()``. The gate is held only to decide
        whether to ask: a plugin that is being unloaded is simply not asked,
        and ``unload`` waits for a question already put (``_await_health``)."""
        ok, msg = True, ""
        answered = False
        try:
            entry = self.entries.get(name)
            fn = None
            if entry is not None and entry.gate.try_shared():
                try:
                    if entry.loaded:
                        answered = True
                        fn = getattr(self.modules.get(name), "health", None)
                finally:
                    entry.gate.release_shared()
            if callable(fn):
                try:
                    h = fn()
                except Exception as exc:
                    ok, msg = False, f"health check failed: {exc}"
                else:
                    if isinstance(h, dict):
                        ok = bool(h.get("ok", True))
                        msg = str(h.get("msg", "") or "")
                    elif isinstance(h, (tuple, list)) and h:
                        ok, msg = bool(h[0]), str(h[1]) if len(h) > 1 else ""
                    else:
                        ok = bool(h)
        finally:
            with self._health_lock:
                if self._health_probes.get(name) is probe:
                    del self._health_probes[name]
                    if answered:
                        self._health_cache[name] = (time.monotonic(), ok, msg)
            probe.result = (ok, msg)
            probe.done.set()

    def state(self) -> dict[str, list[dict[str, Any]]]:
        entries, order = self._files
        apps = self.apps
        health = self._health_many([n for n in order if entries[n].loaded])
        out: list[dict[str, Any]] = []
        for name in order:
            e = entries[name]
            healthy, health_error = health.get(name, (True, ""))
            app = apps.get(e.slug) if e.slug else None
            if app is not None and app.name != name:
                app = None
            ok = bool(app and app.ok)
            out.append({
                "name": name,
                "slug": e.slug or name,
                "display_name": app.display_name if app else e.display_name,
                **_platform_info(e),
                "url": f"/{app.slug}" if ok else None,
                "ok": ok,
                "error": (app.error or e.error) if app else e.error,
                "loaded": e.loaded, "loading": e.loading,
                "healthy": healthy, "health_error": health_error,
            })
        return {"plugins": out}

    def health_summary(self) -> dict[str, Any]:
        entries, order = self._files
        plugins: list[dict[str, Any]] = []
        ok_overall = True
        loaded = 0
        health = self._health_many([n for n in order if entries[n].loaded])
        for name in order:
            e = entries[name]
            snap = e.snapshot()
            del snap["_version"]
            if e.loaded:
                loaded += 1
                snap["healthy"], snap["health_error"] = health.get(
                    name, (False, "plugin is unloading"))
                if not snap["healthy"] or snap["error"]:
                    ok_overall = False
            else:
                snap["healthy"], snap["health_error"] = None, ""
                if snap["state"] == "error":
                    ok_overall = False
            plugins.append(snap)
        return {"ok": ok_overall, "version": __version__,
                "uptime_s": round(time.monotonic() - _START_TIME, 1),
                "discovered": len(order), "loaded": loaded, "plugins": plugins}

    def page_bytes(self, app: WebApp) -> tuple[bytes, str]:
        """A plugin page and its ETag, cached while ``page_key()`` is stable."""
        key = app.page_key()
        if key is not None:
            with self._page_lock:
                hit = self._page_cache.get(app.slug)
            if hit is not None and hit[0] == key:
                return hit[1], hit[2]
        body = app.page().encode("utf-8")
        etag = _etag(body)
        if key is not None:
            with self._page_lock:
                self._page_cache[app.slug] = (key, body, etag)
        return body, etag


# ── Encoding helpers ────────────────────────────────────────────────────────

_json_encoder = json.JSONEncoder(ensure_ascii=False, separators=(",", ":"))


def _encode_json(payload: Any) -> bytes:
    return _json_encoder.encode(payload).encode("utf-8")


def _etag(body: bytes) -> str:
    return '"' + hashlib.md5(body, usedforsecurity=False).hexdigest()[:20] + '"'


_UI_CACHE: dict[str, Any] = {"key": None, "body": b"", "etag": ""}
_UI_LOCK = threading.Lock()


def _ui_bytes() -> tuple[bytes, str]:
    """index.html and its ETag, re-read only when the file changes."""
    st = UI_FILE.stat()
    key = (st.st_mtime_ns, st.st_size)
    with _UI_LOCK:
        if _UI_CACHE["key"] == key:
            return _UI_CACHE["body"], _UI_CACHE["etag"]
    body = UI_FILE.read_bytes()
    etag = _etag(body)
    with _UI_LOCK:
        _UI_CACHE.update(key=key, body=body, etag=etag)
    return body, etag


def _accepts_gzip(value: str) -> bool:
    """True when an Accept-Encoding header allows gzip with a usable q."""
    choices: dict[str, float] = {}
    for item in value.lower().split(","):
        coding, *params = item.strip().split(";")
        quality = 1.0
        for param in params:
            key, _, val = param.strip().partition("=")
            if key == "q":
                try:
                    quality = float(val)
                except ValueError:
                    quality = 0.0
        choices[coding.strip()] = quality
    return 0 < choices.get("gzip", choices.get("*", 0)) <= 1


def _invalid_json_constant(value: str) -> float:
    raise ValueError(f"Non-finite JSON number: {value}")


def _finite_json_float(value: str) -> float:
    number = float(value)
    if not math.isfinite(number):
        _invalid_json_constant(value)
    return number


REGISTRY = PluginRegistry(PLUGIN_DIR)


# ── HTTP ────────────────────────────────────────────────────────────────────

_PLUGIN_ROUTE_RE = re.compile(r"/api/plugins/(.+)/(status|load|unload)")
_HOST_ROUTES = {"/": "GET", "/api/state": "GET", "/api/health": "GET",
                "/api/events": "GET", "/favicon.ico": "GET",
                "/api/reload": "POST"}
_DIGITS_RE = re.compile(r"[0-9]+")
_BODY_METHODS = frozenset(("POST", "PUT", "PATCH", "DELETE"))
_QUIET_METHODS = frozenset(("GET", "HEAD", "OPTIONS"))


class Handler(BaseHTTPRequestHandler):
    """One keep-alive connection.

    Every verb enters through ``_handle``: validate framing, Host and Origin,
    read the body, then try the host's own routes before the mounted plugins.
    """

    server_version = f"PluginService/{__version__}"
    protocol_version = "HTTP/1.1"
    timeout = CONN_TIMEOUT
    disable_nagle_algorithm = True

    _streams = 0
    _streams_lock = threading.Lock()

    @property
    def registry(self) -> PluginRegistry:
        """The server's own registry when it has one, else the global one."""
        return getattr(self.server, "registry", None) or REGISTRY

    def handle_one_request(self) -> None:
        if not self._await_request():
            self.close_connection = True
            return
        try:
            super().handle_one_request()
        except (ConnectionError, TimeoutError):
            self.close_connection = True

    def finish(self) -> None:
        selector = getattr(self, "_selector", None)
        if selector is not None:
            selector.close()
        super().finish()

    def _await_request(self) -> bool:
        """Wait for the next request on this connection; False to close it.

        The wait is sliced: a stopping server is noticed within IDLE_POLL —
        on Windows, shutdown() does not wake a blocked recv(), so a plain
        blocking read kept every idle keep-alive thread (and the exit) waiting
        for CONN_TIMEOUT — and an idle connection is closed quietly at the
        timeout instead of being logged as a failed request.
        """
        stopping = getattr(self.server, "stopping", None)
        sock = self.connection
        try:
            sock.setblocking(False)
            try:
                if self.rfile.peek(1):  # already buffered, or just arrived
                    return True
            finally:
                sock.settimeout(self.timeout)
        except (OSError, ValueError):
            return False
        selector = getattr(self, "_selector", None)
        try:
            if selector is None:
                selector = self._selector = selectors.DefaultSelector()
                selector.register(sock, selectors.EVENT_READ)
            deadline = time.monotonic() + CONN_TIMEOUT
            while not (stopping is not None and stopping.is_set()):
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    return False
                if selector.select(min(IDLE_POLL, remaining)):
                    return True
        except (OSError, ValueError):
            return False
        return False

    # ── dispatch ──

    def _handle(self) -> None:
        if not self._guard() or self._bad_body():
            return
        try:
            url = urlsplit(self.path)
        except ValueError:
            self._reject(400, "malformed request target")
            return
        method = "GET" if self.command == "HEAD" else self.command
        if method in _BODY_METHODS:
            body = self._read_json()
            if body is None:
                return
        else:
            body = {}
            self._drain_body()
        if method == "OPTIONS":
            self.send_response(204)
            self.send_header("Allow", "GET, HEAD, POST, PUT, PATCH, DELETE, OPTIONS")
            self.end_headers()
        elif not (self._route_host(method, url.path.rstrip("/") or "/")
                  or self._route_web(method, url, body)):
            self._json(404, {"error": "not found"})

    do_GET = do_HEAD = do_OPTIONS = _handle
    do_POST = do_PUT = do_PATCH = do_DELETE = _handle

    def _route_host(self, method: str, path: str) -> bool:
        """The host's own endpoints. False when the path is not one of them."""
        plugin = _PLUGIN_ROUTE_RE.fullmatch(path)
        allowed = (("GET" if plugin.group(2) == "status" else "POST")
                   if plugin is not None else _HOST_ROUTES.get(path))
        if allowed is None:
            return False
        if method != allowed:
            allow = "GET, HEAD" if allowed == "GET" else allowed
            self._json(405, {"error": f"method not allowed — use {allowed}"},
                       headers={"Allow": allow})
            return True
        get = method == "GET"
        if plugin is not None:
            name, action = unquote(plugin.group(1)), plugin.group(2)
            status = (self.registry.status(name) if get else
                      self.registry.load(name) if action == "load" else
                      self.registry.unload(name))
            if status is None:
                self._json(404, {"error": "unknown plugin"})
            else:
                self._json(200, status)
        elif not get:
            self.registry.discover()
            self._json(200, self.registry.state())
        elif path == "/":
            self._serve_ui()
        elif path == "/api/state":
            self._json(200, self.registry.state())
        elif path == "/api/health":
            self._json(200, self.registry.health_summary())
        elif path == "/api/events":
            if self.command == "HEAD":
                self._json(405, {"error": "HEAD is not supported on event streams"})
            else:
                self._serve_events()
        else:  # /favicon.ico
            self.send_response(204)
            self.end_headers()
        return True

    def _route_web(self, method: str, url: Any, body: dict[str, Any]) -> bool:
        """``/<slug>`` serves a plugin's page, ``/<slug>/api/...`` its API."""
        parts = [seg for seg in url.path.split("/") if seg]
        if not parts:
            return False
        app = self.registry.apps.get(parts[0])
        if app is None or not app.ok:
            return False
        is_page = len(parts) == 1
        subpath, query = "", {}
        if is_page:
            if method != "GET":
                self._json(405, {"error": "method not allowed"})
                return True
        elif parts[1] != "api":
            return False
        else:
            subpath = "/" + "/".join(parts[2:])
            try:
                query = parse_qs(url.query, max_num_fields=1000)
            except ValueError as exc:
                self._json(400, {"error": f"Invalid query: {exc}"})
                return True
        entry = self.registry.entries.get(app.name)
        if entry is None:
            return False
        # Build the whole response while the plugin is pinned, then send it
        # after release so a slow client cannot hold up an unload.
        page = None
        with entry.gate.shared():
            if self.registry.apps.get(parts[0]) is not app:
                return False
            try:
                if is_page:
                    page = self.registry.page_bytes(app)
                else:
                    status, payload = app.api(method, subpath, query, body)
                    data = _encode_json(payload)
            except Exception as exc:
                log.exception("plugin %s %s failed", app.slug,
                              "page" if is_page else "api")
                page = None
                status, data = 500, _encode_json({"error": _describe(exc)})
        if page is not None:
            self._send(200, page[0], HTML, cache="no-cache", etag=page[1])
        else:
            self._send(status, data, JSON)
        return True

    def _serve_ui(self) -> None:
        try:
            body, etag = _ui_bytes()
        except OSError:
            self._json(500, {"error": f"UI file missing: {UI_FILE.name}"})
            return
        self._send(200, body, HTML, cache="no-cache", etag=etag)

    def _serve_events(self) -> None:
        """Server-sent events: one JSON snapshot per changed plugin."""
        cls = type(self)
        with cls._streams_lock:
            admitted = cls._streams < SSE_MAX_STREAMS
            cls._streams += admitted
        if not admitted:
            self._json(503, {"error": "too many open event streams"},
                       headers={"Retry-After": "5"})
            return
        try:
            self._stream_events()
        finally:
            with cls._streams_lock:
                cls._streams -= 1

    def _stream_events(self) -> None:
        self.close_connection = True
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("X-Accel-Buffering", "no")
        self.send_header("Connection", "close")
        self.end_headers()

        stopping = getattr(self.server, "stopping", None)
        deadline = time.monotonic() + SSE_MAX_SECONDS
        seen: dict[str, tuple[Entry, int]] = {}
        last = -1
        try:
            while time.monotonic() < deadline:
                if stopping is not None and stopping.is_set():
                    return
                with _PROGRESS:
                    if _PROGRESS_VERSION[0] == last:
                        _PROGRESS.wait(timeout=SSE_KEEPALIVE)
                    last = _PROGRESS_VERSION[0]
                entries = self.registry.entries
                chunks: list[bytes] = []
                for name, entry in entries.items():
                    snap = entry.snapshot()
                    stamp = (entry, snap.pop("_version"))
                    if seen.get(name) != stamp:
                        seen[name] = stamp
                        chunks.append(b"data: " + _encode_json(snap) + b"\n\n")
                for name in [k for k in seen if k not in entries]:
                    del seen[name]
                self.wfile.write(b"".join(chunks) or b": ping\n\n")
                self.wfile.flush()
        except (OSError, ValueError):
            return

    # ── request validation ──

    def _reject(self, status: int, message: str) -> None:
        """Answer an unusable request and drop the connection after it."""
        self.close_connection = True
        self._json(status, {"error": message})

    def _guard(self) -> bool:
        headers = self.headers
        if self.request_version < "HTTP/1.0":
            self._reject(400, "HTTP/0.9 is not supported")
        elif headers.get("Transfer-Encoding"):
            self._reject(400, "Transfer-Encoding is not supported — "
                              "send a Content-Length")
        elif len({v.strip() for v in headers.get_all("Content-Length") or ()}) > 1:
            self._reject(400, "conflicting Content-Length headers")
        elif not _authority_ok(headers.get("Host", ""), self._local_ip()):
            log.warning("Refused request from %s: Host %r is not this server",
                        self.client_address[0], headers.get("Host", ""))
            self._reject(403, "invalid Host header")
        elif not self._origin_ok():
            log.warning("Refused cross-origin %s %s from Origin %r",
                        self.command, self.path.split("?", 1)[0], headers.get("Origin"))
            self._reject(403, "cross-origin request refused")
        else:
            return True
        return False

    def _local_ip(self) -> str:
        """The address this connection arrived on."""
        try:
            return str(self.connection.getsockname()[0])
        except (OSError, IndexError):
            return ""

    def _from_this_machine(self) -> bool:
        return _same_machine(str(self.client_address[0]), self._local_ip())

    def _origin_ok(self) -> bool:
        origin = self.headers.get("Origin")
        if origin is None:
            return True
        try:
            parsed = urlsplit(origin.strip())
        except ValueError:
            return False
        return (parsed.scheme in ("http", "https")
                and _authority_ok(parsed.netloc, self._local_ip()))

    def _content_length(self) -> int | None:
        """Declared body length; 0 when absent, None when malformed."""
        text = (self.headers.get("Content-Length") or "").strip()
        if not text:
            return 0
        if len(text) > 12 or not _DIGITS_RE.fullmatch(text):
            return None
        return int(text)

    def _bad_body(self) -> bool:
        length = self._content_length()
        if length is None:
            self._reject(400, "malformed Content-Length header")
        elif length > MAX_BODY:
            self._reject(413, f"request body exceeds {MAX_BODY} bytes")
        else:
            return False
        return True

    def _drain_body(self) -> None:
        length = self._content_length() or 0
        while length > 0:
            chunk = self.rfile.read(min(length, 65536))
            if not chunk:
                self.close_connection = True
                return
            length -= len(chunk)

    def _read_json(self) -> dict[str, Any] | None:
        """The JSON object in the body ({} when empty); None after a 400."""
        length = min(self._content_length() or 0, MAX_BODY)
        if length <= 0:
            return {}
        raw = self.rfile.read(length)
        try:
            if len(raw) != length:
                raise ValueError("incomplete request body")
            parsed = json.loads(raw.decode("utf-8"),
                                parse_constant=_invalid_json_constant,
                                parse_float=_finite_json_float)
            if not isinstance(parsed, dict):
                raise ValueError("JSON body must be an object")
            return parsed
        except (ValueError, RecursionError) as exc:
            self._reject(400, f"Invalid JSON: {exc}")
            return None

    # ── responses ──

    def _json(self, status: int, payload: Any,
              headers: dict[str, str] | None = None) -> None:
        self._send(status, _encode_json(payload), JSON, extra=headers)

    def _send(self, status: int, body: bytes, ctype: str,
              cache: str = "no-store", etag: str | None = None,
              extra: dict[str, str] | None = None) -> None:
        headers = self.headers
        stopping = getattr(self.server, "stopping", None)
        if stopping is not None and stopping.is_set():
            self.close_connection = True
        not_modified = False
        if etag:
            tag = etag.removeprefix("W/")
            etag = "W/" + tag
            wanted = headers.get("If-None-Match", "") if status == 200 else ""
            not_modified = bool(wanted) and any(
                t.strip().removeprefix("W/") in (tag, "*")
                for t in wanted.split(","))
        gzipped = (not not_modified and len(body) >= GZIP_MIN
                   and not self._from_this_machine()
                   and _accepts_gzip(headers.get("Accept-Encoding", "")))
        if gzipped:
            import gzip
            body = gzip.compress(body, GZIP_LEVEL)

        self.send_response(304 if not_modified else status)
        if not not_modified:
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(body)))
            if gzipped:
                self.send_header("Content-Encoding", "gzip")
        if etag:
            self.send_header("ETag", etag)
        if etag or gzipped:
            self.send_header("Vary", "Accept-Encoding")
        self.send_header("Cache-Control", cache)
        self.send_header("X-Content-Type-Options", "nosniff")
        for key, value in (extra or {}).items():
            self.send_header(key, value)
        if ctype == HTML:
            # Pages may only be framed by this host's own dashboard.
            self.send_header("Content-Security-Policy", "frame-ancestors 'self'")
        if self.close_connection:
            self.send_header("Connection", "close")
        self.end_headers()
        if not not_modified and self.command != "HEAD":
            self.wfile.write(body)

    # ── logging ──

    def log_request(self, code: Any = "-", size: Any = "-") -> None:
        try:
            status = int(code)
        except (TypeError, ValueError):
            status = 0
        level = (logging.DEBUG
                 if self.command in _QUIET_METHODS and 200 <= status < 400
                 else logging.INFO)
        if log.isEnabledFor(level):
            log.log(level, '%s - "%s" %s', self.address_string(),
                    self.requestline, code)

    def log_message(self, fmt: str, *args: Any) -> None:
        try:
            message = fmt % args if args else fmt
        except (TypeError, ValueError):
            message = fmt
        # A client that stalls mid-request is its own problem, not the host's.
        level = logging.DEBUG if fmt.startswith("Request timed out") else logging.WARNING
        log.log(level, "%s - %s", self.address_string(), message)


# ── Server lifecycle ────────────────────────────────────────────────────────

class _Server(ThreadingHTTPServer):
    """Tracks open connections and running connection threads.

    Connection threads are daemons and ``server_close()`` does not join them:
    ``main()`` unloads the plugins first and then gives requests DRAIN_WAIT,
    so one request stuck in a plugin can neither keep the process alive nor
    stop the other plugins from saving.
    """

    daemon_threads = True
    block_on_close = False

    # SO_REUSEADDR lets a restart reclaim a port still in TIME_WAIT on POSIX.
    # On Windows it lets a second process bind a port that is in use, so two
    # copies of Tools would share 8000 silently; there the port is exclusive.
    allow_reuse_address = os.name != "nt"

    def __init__(self, *args: Any, **kwargs: Any) -> None:
        self._connections: set[socket.socket] = set()
        self._connections_lock = threading.Lock()
        self._threads_done = threading.Condition()
        self._running = 0
        self.stopping = threading.Event()
        self.registry: PluginRegistry | None = None
        super().__init__(*args, **kwargs)

    def server_bind(self) -> None:
        # HTTPServer.server_bind() resolves socket.getfqdn() of the bind
        # address, which can stall startup for seconds; nothing here uses it.
        import socketserver
        if os.name == "nt":
            with contextlib.suppress(AttributeError, OSError):
                self.socket.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        socketserver.TCPServer.server_bind(self)
        host, port = self.server_address[:2]
        self.server_name, self.server_port = str(host), port

    def process_request(self, request, client_address):
        with self._connections_lock:
            self._connections.add(request)
        super().process_request(request, client_address)

    def process_request_thread(self, request, client_address):
        with self._threads_done:
            self._running += 1
        try:
            super().process_request_thread(request, client_address)
        finally:
            with self._threads_done:
                self._running -= 1
                self._threads_done.notify_all()

    def drain(self, timeout: float) -> int:
        """Wait up to ``timeout`` for connection threads to end; how many
        are still running."""
        deadline = time.monotonic() + timeout
        with self._threads_done:
            while self._running and (left := deadline - time.monotonic()) > 0:
                self._threads_done.wait(left)
            return self._running

    def shutdown_request(self, request):
        with self._connections_lock:
            self._connections.discard(request)
        super().shutdown_request(request)

    def server_close(self):
        self.stopping.set()
        _bump_progress()
        with self._connections_lock:
            for request in self._connections:
                with contextlib.suppress(OSError):
                    request.shutdown(socket.SHUT_RD)
        super().server_close()


class _Server6(_Server):
    address_family = socket.AF_INET6

    def server_bind(self) -> None:
        if self.server_address[0] in ("::", ""):
            # Dual stack: Windows defaults to IPv6-only, which would leave
            # every IPv4 client (including 127.0.0.1) unable to connect.
            with contextlib.suppress(AttributeError, OSError):
                self.socket.setsockopt(socket.IPPROTO_IPV6, socket.IPV6_V6ONLY, 0)
        super().server_bind()


def _bind(host: str, port: int) -> ThreadingHTTPServer:
    """Listen on ``port``, walking forward past ports that are in use."""
    if not 0 <= port <= 65535:
        raise ValueError("port must be between 0 and 65535")
    server_class = _Server6 if ":" in host else _Server
    # Windows reports a port reserved by Hyper-V/WinNAT as "access denied".
    busy = {errno.EADDRINUSE, getattr(errno, "WSAEADDRINUSE", errno.EADDRINUSE)}
    if os.name == "nt":
        busy |= {errno.EACCES, getattr(errno, "WSAEACCES", errno.EACCES)}
    last: OSError | None = None
    for candidate in range(port, min(65536, port + PORT_SCAN + 1)):
        try:
            server = server_class((host, candidate), Handler)
        except OSError as exc:
            last = exc
            if exc.errno not in busy:
                raise SystemExit(
                    f"Cannot bind {host}:{candidate} — {exc}. Check --host: it "
                    f"has to be an address this machine actually has "
                    f"(127.0.0.1, or the `tailscale ip -4` address)."
                ) from None
        else:
            if candidate != port:
                log.warning("Port %d is busy — using %d instead", port, candidate)
            return server
    raise SystemExit(
        f"No free port in {port}-{port + PORT_SCAN} on {host} "
        f"(last error: {last}). Close the other instance or pass --port.")


_SHUTDOWN_LOCK = threading.Lock()
_SHUTDOWN_DONE = [False]


def shutdown_plugins() -> None:
    """Unload every live plugin exactly once, giving each its on_unload.

    Two passes: every idle plugin first, so one stuck request never makes
    another plugin's unsaved work wait behind it; then the busy ones share
    UNLOAD_WAIT. Only a plugin still busy after that is left unsaved.
    """
    with _SHUTDOWN_LOCK:
        if _SHUTDOWN_DONE[0]:
            return
        _SHUTDOWN_DONE[0] = True
    live = [e for e in REGISTRY.entries.values() if e.loaded or e.loading]
    if not live:
        return
    log.info("Unloading %d plugin(s) before exit…", len(live))
    deadline = time.monotonic() + UNLOAD_WAIT
    busy = [e for e in live if not _unload_for_exit(e, 0.2, final=False)]
    for entry in busy:
        _unload_for_exit(entry, max(0.5, deadline - time.monotonic()), final=True)


def _unload_for_exit(entry: Entry, timeout: float, final: bool) -> bool:
    """Unload ``entry`` at exit; False when it is busy and worth a retry."""
    try:
        result = REGISTRY.unload(entry.name, timeout=timeout) or {}
        if entry.worker and entry.worker.is_alive():
            entry.worker.join(timeout=5)
    except Exception as exc:
        log.warning("Unload of %s failed during shutdown: %s", entry.name, exc)
        return True
    if result.get("stage") == _BUSY_STAGE and not final:
        return False
    if result.get("error"):
        log.error("Plugin %s remains unsaved: %s", entry.name, result["error"])
    return True


def _install_signal_handlers(server: ThreadingHTTPServer) -> None:
    first: list[float] = []

    def stop(signum: int, _frame: Any) -> None:
        name = getattr(signal.Signals(signum), "name", signum)
        if first:
            # A request stuck inside a plugin keeps server_close() waiting
            # forever; a deliberate second signal must still end the process.
            if time.monotonic() - first[0] < FORCE_EXIT_AFTER:
                return
            log.warning("Received %s again — forcing exit; plugins that are "
                        "still busy were not unloaded", name)
            logging.shutdown()
            os._exit(130)
        first.append(time.monotonic())
        log.info("Received %s — shutting down… (repeat to force)", name)
        # shutdown() blocks until serve_forever() returns, and this handler
        # runs inside serve_forever()'s thread — so hand it to another one.
        threading.Thread(target=server.shutdown, daemon=True,
                         name="shutdown").start()

    # SIGHUP is what closing the terminal window sends on macOS and Linux.
    for name in ("SIGINT", "SIGTERM", "SIGBREAK", "SIGHUP"):
        with contextlib.suppress(AttributeError, ValueError, OSError):
            signal.signal(getattr(signal, name), stop)


def _parse_args() -> Any:
    import argparse
    ap = argparse.ArgumentParser(
        description="Ultimate AI Plugin System — generic plugin host")
    ap.add_argument("--host", default=HOST, help=f"bind address (default {HOST})")
    ap.add_argument("--port", type=int, default=PORT,
                    help=f"port; walks forward if busy (default {PORT})")
    ap.add_argument("--no-browser", action="store_true",
                    help="don't auto-open the dashboard in a browser")
    ap.add_argument("--no-log-file", action="store_true",
                    help=f"don't mirror the log into {LOG_FILE.name}")
    ap.add_argument("--allow-host", action="append", default=[], metavar="NAME",
                    help="also accept this host name in the address bar "
                         "(repeatable). This machine's own MagicDNS name is "
                         "accepted without it, as Tailscale's resolver reports it")
    ap.add_argument("-v", "--verbose", action="store_true",
                    help="log every request to the console (DEBUG); the log "
                         "file stays at INFO")
    return ap.parse_args()


def _open_browser(url: str) -> None:
    try:
        import webbrowser
        webbrowser.open(url)
    except Exception as exc:
        log.debug("Could not open a browser: %s", exc)


def main() -> None:
    global ALLOWED_AUTHORITIES, BIND_ANY, BOUND_PORT
    args = _parse_args()
    extra = tuple(n.strip().lower().rstrip(".") for n in args.allow_host if n.strip())
    bad = [n for n in extra if not _HOSTNAME_RE.match(n)]
    if bad:
        raise SystemExit(f"--allow-host takes a host name, not {bad[0]!r}")
    if args.verbose:
        logging.getLogger().setLevel(logging.DEBUG)
    if not args.no_log_file:
        _install_file_log(LOG_FILE)
    REGISTRY.discover()
    server = _bind(args.host, args.port)
    bind_host, bind_port = server.server_address[:2]

    BIND_ANY = args.host in ("0.0.0.0", "::", "")
    BOUND_PORT = bind_port
    ALLOWED_AUTHORITIES = _build_authorities(args.host, bind_port, extra)
    if not BIND_ANY:
        # Learn the MagicDNS name now, so the first request by name is not
        # the one that waits for the lookup.
        threading.Thread(target=_tailnet_name, args=(str(bind_host),), daemon=True,
                         name="magicdns").start()

    display_host = "127.0.0.1" if BIND_ANY else bind_host
    url_host = f"[{display_host}]" if ":" in display_host else display_host
    url = f"http://{url_host}:{bind_port}"
    log.info("Serving Ultimate AI Plugin System v%s at %s  (Ctrl+C to stop)",
             __version__, url)
    if BIND_ANY:
        log.warning("Bound to %s — anyone who can reach this port can switch "
                    "plugins on and use them. Bind the Tailscale address "
                    "instead (--host <tailscale ip -4>).", args.host)
    if not _in_venv() and _externally_managed() is not None:
        log.warning("This Python is externally managed (PEP 668) and is not a "
                    "virtualenv — switching on any plugin that needs a "
                    "dependency will fail. Use:\n    %s", _venv_instructions())
    for entry in REGISTRY.entries.values():
        log.info("  plugin available (lazy): %s", entry.display_name)
    if not args.no_browser:
        timer = threading.Timer(0.5, _open_browser, (url,))
        timer.daemon = True
        timer.start()
    _install_signal_handlers(server)
    import atexit
    atexit.register(shutdown_plugins)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        log.info("Shutting down…")
    finally:
        server.server_close()  # stop listening; idle connections close within IDLE_POLL
        shutdown_plugins()     # every plugin saves; a busy one waits UNLOAD_WAIT at most
        still = server.drain(DRAIN_WAIT)
        if still:
            log.warning("Exiting with %d request(s) still running", still)


if __name__ == "__main__":
    if platform.system() == "Windows":
        from _windows_env import relaunch_if_needed

        relaunch_if_needed(Path(__file__), sys.argv[1:])
    else:
        # A direct start (VS Code, python app.py) adopts an environment the
        # upgrade centre left staged, as start.command does.
        try:
            from plugins._envs import adopt_on_start

            adopt_on_start()
        except Exception as exc:
            log.warning("Could not switch to the environment the Upgrade Center "
                        "prepared: %s", exc)
    main()
