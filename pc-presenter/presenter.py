import ctypes
from ctypes import wintypes
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import socket
import sys
import threading
import time
import tkinter as tk
from tkinter import ttk
from urllib.parse import parse_qs, urlparse

from PIL import Image, ImageDraw, ImageTk
import qrcode
import win32con
import win32gui

CONFIG_PATH = Path(__file__).resolve().parent / "presenter_config.json"
ICON_PATH = Path(__file__).resolve().parent / "presenter_tray.ico"

# Theme palette (OLED #09090B)
BG_BASE = "#09090B"
BG_CARD = "#111116"
BG_INPUT = "#18181F"
BORDER_SUBTLE = "#27272F"
ACCENT_CYAN = "#22D3EE"
ACCENT_VIOLET = "#A78BFA"
ACCENT_EMERALD = "#10B981"
TEXT_PRIMARY = "#F4F4F5"
TEXT_MUTED = "#A1A1AA"

PROFILES = {
    "PowerPoint / LibreOffice": {
        "short": "PowerPoint",
        "next": "Right",
        "prev": "Left",
        "play": "B",
        "vol_up": "F5",
        "vol_down": "Esc",
    },
    "PDF / Браузер / Google Slides": {
        "short": "PDF/Slides",
        "next": "PageDown",
        "prev": "PageUp",
        "play": "Space",
        "vol_up": "F11",
        "vol_down": "Esc",
    },
    "Свои клавиши": {
        "short": "Custom",
        "next": "Right",
        "prev": "Left",
        "play": "Space",
        "vol_up": "F5",
        "vol_down": "Esc",
    },
}

# Win32 SendInput keyboard definitions
INPUT_KEYBOARD = 1
KEYEVENTF_EXTENDEDKEY = 0x0001
KEYEVENTF_KEYUP = 0x0002
MAPVK_VK_TO_VSC = 0

EXTENDED_VKS = {
    0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27, 0x28, 0x2D, 0x2E,
}

VK_MAP = {
    "LEFT": 0x25,
    "UP": 0x26,
    "RIGHT": 0x27,
    "DOWN": 0x28,
    "PAGEUP": 0x21,
    "PRIOR": 0x21,
    "PGUP": 0x21,
    "PAGEDOWN": 0x22,
    "NEXT": 0x22,
    "PGDN": 0x22,
    "HOME": 0x24,
    "END": 0x23,
    "SPACE": 0x20,
    "ENTER": 0x0D,
    "RETURN": 0x0D,
    "ESC": 0x1B,
    "ESCAPE": 0x1B,
    "TAB": 0x09,
    "BACKSPACE": 0x08,
    "CTRL": 0x11,
    "CONTROL": 0x11,
    "SHIFT": 0x10,
    "ALT": 0x12,
    "WIN": 0x5B,
    "F1": 0x70, "F2": 0x71, "F3": 0x72, "F4": 0x73,
    "F5": 0x74, "F6": 0x75, "F7": 0x76, "F8": 0x77,
    "F9": 0x78, "F10": 0x79, "F11": 0x7A, "F12": 0x7B,
}
for _ch_code in range(ord("A"), ord("Z") + 1):
    VK_MAP[chr(_ch_code)] = _ch_code
for _d_code in range(ord("0"), ord("9") + 1):
    VK_MAP[chr(_d_code)] = _d_code


class KEYBDINPUT(ctypes.Structure):
    _fields_ = [
        ("wVk", wintypes.WORD),
        ("wScan", wintypes.WORD),
        ("dwFlags", wintypes.DWORD),
        ("time", wintypes.DWORD),
        ("dwExtraInfo", ctypes.POINTER(wintypes.ULONG)),
    ]


class MOUSEINPUT(ctypes.Structure):
    _fields_ = [
        ("dx", wintypes.LONG),
        ("dy", wintypes.LONG),
        ("mouseData", wintypes.DWORD),
        ("dwFlags", wintypes.DWORD),
        ("time", wintypes.DWORD),
        ("dwExtraInfo", ctypes.POINTER(wintypes.ULONG)),
    ]


class HARDWAREINPUT(ctypes.Structure):
    _fields_ = [
        ("uMsg", wintypes.DWORD),
        ("wParamL", wintypes.WORD),
        ("wParamH", wintypes.WORD),
    ]


class INPUT_UNION(ctypes.Union):
    _fields_ = [("mi", MOUSEINPUT), ("ki", KEYBDINPUT), ("hi", HARDWAREINPUT)]


class INPUT(ctypes.Structure):
    _fields_ = [("type", wintypes.DWORD), ("union", INPUT_UNION)]


user32 = ctypes.WinDLL("user32", use_last_error=True)


def send_vk_event(vk: int, key_up: bool = False) -> None:
    scan = user32.MapVirtualKeyW(vk, MAPVK_VK_TO_VSC)
    flags = KEYEVENTF_KEYUP if key_up else 0
    if vk in EXTENDED_VKS:
        flags |= KEYEVENTF_EXTENDEDKEY
    inp = INPUT(
        type=INPUT_KEYBOARD,
        union=INPUT_UNION(
            ki=KEYBDINPUT(wVk=vk, wScan=scan, dwFlags=flags, time=0, dwExtraInfo=None)
        ),
    )
    user32.SendInput(1, ctypes.byref(inp), ctypes.sizeof(INPUT))


def press_key_combo(combo: str) -> list[str]:
    parts = [p.strip().upper() for p in combo.split("+") if p.strip()]
    vks = []
    for p in parts:
        vk = VK_MAP.get(p)
        if vk is None and len(p) == 1:
            vk = ord(p)
        if vk is not None:
            vks.append(vk)
    if not vks:
        return []
    for vk in vks:
        send_vk_event(vk, key_up=False)
        time.sleep(0.012)
    for vk in reversed(vks):
        send_vk_event(vk, key_up=True)
        time.sleep(0.008)
    return parts


def _ip_priority(ip: str) -> tuple[int, str]:
    octets = ip.split(".")
    if len(octets) != 4:
        return (99, ip)
    a, b = int(octets[0]), int(octets[1])
    if a == 192 and b == 168:
        return (0, ip)
    if a == 10:
        return (1, ip)
    if a == 172 and 16 <= b <= 31:
        # Virtual adapters (WSL/Docker/Hyper-V) often sit in 172.16-31
        return (3, ip)
    if (a == 198 and b in (18, 19)) or (a == 169 and b == 254) or a == 100:
        # TUN/VPN benchmarks (198.18.0.0/15), CGNAT/Tailscale, APIPA
        return (9, ip)
    return (2, ip)


def detect_lan_ips() -> list[str]:
    candidates: list[str] = []
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            ip = info[4][0]
            if ip and not ip.startswith("127.") and ip not in candidates:
                candidates.append(ip)
    except OSError:
        pass
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        primary = s.getsockname()[0]
        s.close()
        if primary and not primary.startswith("127.") and primary not in candidates:
            candidates.append(primary)
    except OSError:
        pass

    # Drop obvious VPN TUN (198.18/19) & APIPA (169.254) if any real LAN IP exists
    real_ips = [ip for ip in candidates if _ip_priority(ip)[0] < 9]
    pool = real_ips if real_ips else candidates
    if not pool:
        return ["127.0.0.1"]
    return sorted(pool, key=_ip_priority)


def ensure_tray_icon_file() -> Path:
    if ICON_PATH.exists():
        return ICON_PATH
    im = Image.new("RGBA", (64, 64), (9, 9, 11, 255))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((4, 4, 59, 59), radius=14, outline=(34, 211, 238, 255), width=4)
    d.polygon([(24, 20), (46, 32), (24, 44)], fill=(244, 244, 245, 255))
    im.save(ICON_PATH, format="ICO", sizes=[(32, 32), (64, 64)])
    return ICON_PATH


class PresenterState:
    def __init__(self) -> None:
        self.lock = threading.Lock()
        self.port = 8765
        self.profile_name = "PowerPoint / LibreOffice"
        self.custom_keys = dict(PROFILES["Свои клавиши"])
        self.slide_counter = 0
        self.last_status = "Ожидание команд с часов..."
        self.on_update = None
        self.load()

    def load(self) -> None:
        if not CONFIG_PATH.exists():
            return
        try:
            data = json.loads(CONFIG_PATH.read_text(encoding="utf-8"))
            self.port = int(data.get("port", 8765))
            if data.get("profile_name") in PROFILES:
                self.profile_name = data["profile_name"]
            ck = data.get("custom_keys", {})
            for k in ("next", "prev", "play", "vol_up", "vol_down"):
                if isinstance(ck.get(k), str) and ck[k].strip():
                    self.custom_keys[k] = ck[k].strip()
        except Exception:
            pass

    def save(self) -> None:
        try:
            payload = {
                "port": self.port,
                "profile_name": self.profile_name,
                "custom_keys": self.custom_keys,
            }
            CONFIG_PATH.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
        except Exception:
            pass

    def active_mapping(self) -> dict[str, str]:
        if self.profile_name == "Свои клавиши":
            return self.custom_keys
        return PROFILES[self.profile_name]

    def trigger(self, action: str, combo: str = "") -> dict:
        with self.lock:
            mapping = self.active_mapping()
            fixed_map = {
                "f5": "F5",
                "black": "B",
                "esc": "Esc",
            }
            if action == "key":
                key_str = combo.strip() or "Space"
            elif action in fixed_map:
                key_str = fixed_map[action]
            else:
                key_str = mapping.get(action, "")

            profile_short = PROFILES.get(self.profile_name, {}).get("short", "Slides")
            if not key_str:
                return {"ok": False, "label": "NO KEY", "profile": profile_short}

            press_key_combo(key_str)
            if action == "next":
                self.slide_counter += 1
                watch_label = f">> Next ({key_str})"
            elif action == "prev":
                self.slide_counter = max(0, self.slide_counter - 1)
                watch_label = f"<< Prev ({key_str})"
            else:
                watch_label = f"[{key_str}] OK"

            ts = time.strftime("%H:%M:%S")
            self.last_status = f"{ts} | {action.upper()} -> {key_str}"
            cb = self.on_update

        if cb:
            cb()
        return {
            "ok": True,
            "action": action,
            "key": key_str,
            "label": watch_label[:16],
            "profile": profile_short,
            "counter": self.slide_counter,
        }


class Win32TrayIcon:
    """Minimal native Win32 system tray icon + context menu without extra packages."""

    WM_TRAY = win32con.WM_USER + 20
    CMD_SHOW = 1001
    CMD_PROFILE_PPT = 1002
    CMD_PROFILE_PDF = 1003
    CMD_EXIT = 1004

    def __init__(self, on_show, on_profile, on_exit) -> None:
        self.on_show = on_show
        self.on_profile = on_profile
        self.on_exit = on_exit
        self.hwnd = None
        self.active = False
        self.wm_taskbar_created = 0
        self.hicon = None
        self.thread = threading.Thread(target=self._run, daemon=True)
        self.thread.start()

    def _add_tray_icon(self) -> None:
        if not self.hwnd or not self.hicon:
            return
        flags = win32gui.NIF_ICON | win32gui.NIF_MESSAGE | win32gui.NIF_TIP
        try:
            win32gui.Shell_NotifyIcon(
                win32gui.NIM_ADD,
                (self.hwnd, 1, flags, self.WM_TRAY, self.hicon, "Watch AI Presenter"),
            )
            self.active = True
        except Exception:
            self.active = False

    def _run(self) -> None:
        wc = win32gui.WNDCLASS()
        wc.hInstance = win32gui.GetModuleHandle(None)
        wc.lpszClassName = "WatchAiPresenterTrayClass"
        wc.lpfnWndProc = self._wnd_proc
        try:
            class_atom = win32gui.RegisterClass(wc)
        except Exception:
            class_atom = wc.lpszClassName

        self.wm_taskbar_created = win32gui.RegisterWindowMessage("TaskbarCreated")
        self.hwnd = win32gui.CreateWindow(
            class_atom,
            "WatchAiPresenterTray",
            win32con.WS_OVERLAPPED,
            0, 0, 0, 0,
            0, 0, wc.hInstance, None,
        )
        icon_path = str(ensure_tray_icon_file())
        try:
            self.hicon = win32gui.LoadImage(
                0,
                icon_path,
                win32con.IMAGE_ICON,
                0, 0,
                win32con.LR_LOADFROMFILE | win32con.LR_DEFAULTSIZE,
            )
        except Exception:
            self.hicon = win32gui.LoadIcon(0, win32con.IDI_APPLICATION)

        self._add_tray_icon()
        win32gui.PumpMessages()

    def _show_menu(self) -> None:
        menu = win32gui.CreatePopupMenu()
        win32gui.AppendMenu(menu, win32con.MF_STRING, self.CMD_SHOW, "Открыть окно")
        win32gui.AppendMenu(menu, win32con.MF_SEPARATOR, 0, "")
        win32gui.AppendMenu(menu, win32con.MF_STRING, self.CMD_PROFILE_PPT, "Профиль: PowerPoint / LibreOffice")
        win32gui.AppendMenu(menu, win32con.MF_STRING, self.CMD_PROFILE_PDF, "Профиль: PDF / Браузер")
        win32gui.AppendMenu(menu, win32con.MF_SEPARATOR, 0, "")
        win32gui.AppendMenu(menu, win32con.MF_STRING, self.CMD_EXIT, "Выход")
        pos = win32gui.GetCursorPos()
        win32gui.SetForegroundWindow(self.hwnd)
        win32gui.TrackPopupMenu(
            menu,
            win32con.TPM_LEFTALIGN | win32con.TPM_BOTTOMALIGN,
            pos[0], pos[1], 0, self.hwnd, None,
        )
        win32gui.PostMessage(self.hwnd, win32con.WM_NULL, 0, 0)

    def _wnd_proc(self, hwnd, msg, wparam, lparam):
        if self.wm_taskbar_created and msg == self.wm_taskbar_created:
            self._add_tray_icon()
            return 0
        if msg == self.WM_TRAY:
            if lparam in (win32con.WM_LBUTTONUP, win32con.WM_LBUTTONDBLCLK):
                self.on_show()
            elif lparam == win32con.WM_RBUTTONUP:
                self._show_menu()
            return 0
        if msg == win32con.WM_COMMAND:
            cmd = wparam & 0xFFFF
            if cmd == self.CMD_SHOW:
                self.on_show()
            elif cmd == self.CMD_PROFILE_PPT:
                self.on_profile("PowerPoint / LibreOffice")
            elif cmd == self.CMD_PROFILE_PDF:
                self.on_profile("PDF / Браузер / Google Slides")
            elif cmd == self.CMD_EXIT:
                self.on_exit()
            return 0
        if msg == win32con.WM_DESTROY:
            if self.active:
                try:
                    win32gui.Shell_NotifyIcon(win32gui.NIM_DELETE, (hwnd, 1))
                except Exception:
                    pass
                self.active = False
            win32gui.PostQuitMessage(0)
            return 0
        return win32gui.DefWindowProc(hwnd, msg, wparam, lparam)

    def stop(self) -> None:
        if self.hwnd:
            try:
                win32gui.PostMessage(self.hwnd, win32con.WM_CLOSE, 0, 0)
            except Exception:
                pass


def make_http_server(state: PresenterState) -> ThreadingHTTPServer:
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, format, *args):
            return

        def _send_json(self, code: int, obj: dict):
            raw = json.dumps(obj, ensure_ascii=False).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def do_GET(self):
            parsed = urlparse(self.path)
            if parsed.path == "/ping":
                with state.lock:
                    short = PROFILES.get(state.profile_name, {}).get("short", "Slides")
                    cnt = state.slide_counter
                self._send_json(200, {
                    "ok": True,
                    "host": socket.gethostname(),
                    "profile": short,
                    "label": "SLIDE: READY",
                    "counter": cnt,
                })
                return
            if parsed.path == "/cmd":
                qs = parse_qs(parsed.query)
                action = (qs.get("action", [""])[0] or "").strip().lower()
                combo = (qs.get("combo", [""])[0] or "").strip()
                if action not in ("next", "prev", "play", "vol_up", "vol_down", "f5", "black", "esc", "key"):
                    self._send_json(400, {"ok": False, "error": f"unknown action: {action}"})
                    return
                res = state.trigger(action, combo=combo)
                self._send_json(200, res)
                return
            self._send_json(404, {"ok": False, "error": "not found"})

        def do_POST(self):
            self.do_GET()

    return ThreadingHTTPServer(("0.0.0.0", state.port), Handler)


class PresenterApp:
    def __init__(self, state: PresenterState, server: ThreadingHTTPServer) -> None:
        self.state = state
        self.server = server
        self.ips = detect_lan_ips()
        self.ip_idx = 0

        self.root = tk.Tk()
        self.root.title("Watch AI Presenter")
        self.root.configure(bg=BG_BASE)
        self.root.geometry("460x600")
        self.root.resizable(False, False)
        try:
            self.root.iconbitmap(str(ensure_tray_icon_file()))
        except Exception:
            pass
        self.root.protocol("WM_DELETE_WINDOW", self.hide_to_tray)

        self._build_styles()
        self._build_ui()

        self.state.on_update = lambda: self.root.after(0, self.refresh_status_ui)
        self.tray = Win32TrayIcon(
            on_show=lambda: self.root.after(0, self.show_window),
            on_profile=lambda p: self.root.after(0, lambda: self.select_profile(p)),
            on_exit=lambda: self.root.after(0, self.quit_app),
        )

    def _build_styles(self) -> None:
        style = ttk.Style()
        style.theme_use("clam")
        style.configure(
            "Oled.TCombobox",
            fieldbackground=BG_INPUT,
            background=BG_INPUT,
            foreground=TEXT_PRIMARY,
            bordercolor=BORDER_SUBTLE,
            arrowcolor=ACCENT_CYAN,
        )

    def _card(self, parent: tk.Widget) -> tk.Frame:
        return tk.Frame(
            parent,
            bg=BG_CARD,
            highlightbackground=BORDER_SUBTLE,
            highlightthickness=1,
            padx=14,
            pady=12,
        )

    def _build_ui(self) -> None:
        container = tk.Frame(self.root, bg=BG_BASE, padx=16, pady=14)
        container.pack(fill="both", expand=True)

        hdr = tk.Frame(container, bg=BG_BASE)
        hdr.pack(fill="x", pady=(0, 10))
        tk.Label(
            hdr, text="Watch AI Presenter", bg=BG_BASE, fg=TEXT_PRIMARY,
            font=("Segoe UI", 16, "bold")
        ).pack(side="left")
        tk.Label(
            hdr, text="OLED", bg=BG_INPUT, fg=ACCENT_CYAN,
            font=("Consolas", 9, "bold"), padx=8, pady=2
        ).pack(side="right")

        # Network + QR card
        net_card = self._card(container)
        net_card.pack(fill="x", pady=(0, 10))

        net_row = tk.Frame(net_card, bg=BG_CARD)
        net_row.pack(fill="x")

        left_net = tk.Frame(net_row, bg=BG_CARD)
        left_net.pack(side="left", fill="both", expand=True)

        tk.Label(
            left_net, text="АДРЕС ДЛЯ ТЕЛЕФОНА", bg=BG_CARD, fg=TEXT_MUTED,
            font=("Segoe UI", 8, "bold")
        ).pack(anchor="w")

        self.addr_var = tk.StringVar()
        tk.Label(
            left_net, textvariable=self.addr_var, bg=BG_CARD, fg=ACCENT_CYAN,
            font=("Consolas", 13, "bold")
        ).pack(anchor="w", pady=(4, 8))

        btn_row = tk.Frame(left_net, bg=BG_CARD)
        btn_row.pack(anchor="w")

        self.copy_btn = tk.Button(
            btn_row, text="Копировать IP:порт", command=self.copy_address,
            bg=ACCENT_CYAN, fg=BG_BASE, activebackground="#06B6D4",
            font=("Segoe UI", 9, "bold"), bd=0, padx=10, pady=5, cursor="hand2"
        )
        self.copy_btn.pack(side="left", padx=(0, 6))

        if len(self.ips) > 1:
            tk.Button(
                btn_row, text="Сменить IP", command=self.cycle_ip,
                bg=BG_INPUT, fg=TEXT_PRIMARY, font=("Segoe UI", 9),
                bd=1, highlightbackground=BORDER_SUBTLE, padx=8, pady=4, cursor="hand2"
            ).pack(side="left")

        self.qr_label = tk.Label(net_row, bg="#FFFFFF", bd=2)
        self.qr_label.pack(side="right", padx=(10, 0))
        self.update_address_and_qr()

        # Profiles card
        prof_card = self._card(container)
        prof_card.pack(fill="x", pady=(0, 10))

        tk.Label(
            prof_card, text="ПРОФИЛЬ ГОРЯЧИХ КЛАВИШ", bg=BG_CARD, fg=TEXT_MUTED,
            font=("Segoe UI", 8, "bold")
        ).pack(anchor="w", pady=(0, 6))

        self.profile_var = tk.StringVar(value=self.state.profile_name)
        self.profile_combo = ttk.Combobox(
            prof_card, textvariable=self.profile_var,
            values=list(PROFILES.keys()), state="readonly", style="Oled.TCombobox"
        )
        self.profile_combo.pack(fill="x", pady=(0, 8))
        self.profile_combo.bind("<<ComboboxSelected>>", lambda _e: self.on_profile_changed())

        keys_grid = tk.Frame(prof_card, bg=BG_CARD)
        keys_grid.pack(fill="x")
        self.key_vars: dict[str, tk.StringVar] = {}
        self.key_entries: dict[str, tk.Entry] = {}
        labels = [
            ("next", "Next (>|)"),
            ("prev", "Prev (|<)"),
            ("play", "Play/Pause"),
            ("vol_up", "Vol +"),
            ("vol_down", "Vol -"),
        ]
        for idx, (k, title) in enumerate(labels):
            row = idx // 2
            col = (idx % 2) * 2
            tk.Label(
                keys_grid, text=title, bg=BG_CARD, fg=TEXT_MUTED, font=("Segoe UI", 9)
            ).grid(row=row, column=col, sticky="w", padx=(0, 6), pady=3)
            var = tk.StringVar()
            ent = tk.Entry(
                keys_grid, textvariable=var, width=13, bg=BG_INPUT, fg=TEXT_PRIMARY,
                insertbackground=ACCENT_CYAN, relief="flat", font=("Consolas", 10)
            )
            ent.grid(row=row, column=col + 1, sticky="w", padx=(0, 14), pady=3)
            ent.bind("<FocusOut>", lambda _e: self.save_custom_entries())
            self.key_vars[k] = var
            self.key_entries[k] = ent
        self.refresh_key_fields()

        # Test & Status card
        stat_card = self._card(container)
        stat_card.pack(fill="x", pady=(0, 10))

        tk.Label(
            stat_card, text="СТАТУС С ЧАСОВ И ТЕСТ", bg=BG_CARD, fg=TEXT_MUTED,
            font=("Segoe UI", 8, "bold")
        ).pack(anchor="w")

        self.status_var = tk.StringVar(value=self.state.last_status)
        tk.Label(
            stat_card, textvariable=self.status_var, bg=BG_CARD, fg=ACCENT_EMERALD,
            font=("Consolas", 10, "bold")
        ).pack(anchor="w", pady=(6, 8))

        test_row = tk.Frame(stat_card, bg=BG_CARD)
        test_row.pack(fill="x")
        for action_id, title in [("prev", "<< Prev"), ("play", "Play/Pause"), ("next", "Next >>")]:
            tk.Button(
                test_row, text=title, command=lambda a=action_id: self.state.trigger(a),
                bg=BG_INPUT, fg=TEXT_PRIMARY, activebackground="#272732",
                font=("Segoe UI", 9, "bold"), bd=0, padx=12, pady=6, cursor="hand2"
            ).pack(side="left", expand=True, fill="x", padx=3)

        # Footer buttons
        foot = tk.Frame(container, bg=BG_BASE)
        foot.pack(fill="x", pady=(4, 0))
        tk.Button(
            foot, text="Свернуть в трей", command=self.hide_to_tray,
            bg=BG_INPUT, fg=TEXT_MUTED, font=("Segoe UI", 9), bd=0, padx=12, pady=6, cursor="hand2"
        ).pack(side="left")
        tk.Button(
            foot, text="Выйти полностью", command=self.quit_app,
            bg="#2B141A", fg="#FB7185", font=("Segoe UI", 9), bd=0, padx=12, pady=6, cursor="hand2"
        ).pack(side="right")

    def current_ip(self) -> str:
        return self.ips[self.ip_idx % len(self.ips)]

    def update_address_and_qr(self) -> None:
        addr = f"{self.current_ip()}:{self.state.port}"
        self.addr_var.set(addr)
        qr = qrcode.QRCode(box_size=3, border=1)
        qr.add_data(addr)
        qr.make(fit=True)
        pil_qr = qr.make_image(fill_color="black", back_color="white").convert("RGB")
        pil_qr = pil_qr.resize((104, 104), Image.Resampling.NEAREST)
        self._qr_photo = ImageTk.PhotoImage(pil_qr)
        self.qr_label.configure(image=self._qr_photo)

    def cycle_ip(self) -> None:
        self.ip_idx = (self.ip_idx + 1) % len(self.ips)
        self.update_address_and_qr()

    def copy_address(self) -> None:
        addr = f"{self.current_ip()}:{self.state.port}"
        self.root.clipboard_clear()
        self.root.clipboard_append(addr)
        self.copy_btn.configure(text="Скопировано!")
        self.root.after(1200, lambda: self.copy_btn.configure(text="Копировать IP:порт"))

    def select_profile(self, profile_name: str) -> None:
        self.profile_var.set(profile_name)
        self.on_profile_changed()

    def on_profile_changed(self) -> None:
        with self.state.lock:
            self.state.profile_name = self.profile_var.get()
            self.state.save()
        self.refresh_key_fields()

    def save_custom_entries(self) -> None:
        if self.state.profile_name != "Свои клавиши":
            return
        with self.state.lock:
            for k, var in self.key_vars.items():
                val = var.get().strip()
                if val:
                    self.state.custom_keys[k] = val
            self.state.save()

    def refresh_key_fields(self) -> None:
        mapping = self.state.active_mapping()
        is_custom = (self.state.profile_name == "Свои клавиши")
        for k, var in self.key_vars.items():
            var.set(mapping.get(k, ""))
            self.key_entries[k].configure(state="normal" if is_custom else "readonly")

    def refresh_status_ui(self) -> None:
        with self.state.lock:
            self.status_var.set(self.state.last_status)

    def hide_to_tray(self) -> None:
        self.save_custom_entries()
        if self.tray.active:
            self.root.withdraw()
        else:
            self.root.iconify()

    def show_window(self) -> None:
        self.root.deiconify()
        self.root.lift()
        self.root.focus_force()

    def quit_app(self) -> None:
        self.save_custom_entries()
        self.tray.stop()
        try:
            self.server.shutdown()
        except Exception:
            pass
        self.root.destroy()

    def run(self) -> None:
        self.root.mainloop()


def main() -> None:
    state = PresenterState()
    server = make_http_server(state)
    srv_thread = threading.Thread(target=server.serve_forever, daemon=True)
    srv_thread.start()

    if "--headless" in sys.argv:
        ip = detect_lan_ips()[0]
        print(f"Watch AI Presenter headless listening on {ip}:{state.port} [{state.profile_name}]")
        try:
            while True:
                time.sleep(1)
        except KeyboardInterrupt:
            server.shutdown()
            return

    app = PresenterApp(state, server)
    app.run()


if __name__ == "__main__":
    main()
