#!/usr/bin/env python3
"""Windows hotkey bridge for the Hex GigaAM v4 Docker service.

Hold the hotkey (default: left Alt), speak, release. The script records the
microphone with winmm, sends 16 kHz mono WAV to the container's Hex local API,
copies the transcript to the clipboard and pastes it with Ctrl+V.

Select text in any window and use the popup "Исправить" button to check Russian
spelling and punctuation with the local sage-fredt5 ONNX model. The corrected
text replaces the selection only after confirmation.

No administrator rights are needed. Correction uses onnxruntime when present;
dictation itself uses only the Python standard library.
"""

from __future__ import annotations

import argparse
import ctypes
import io
import json
import logging
import os
import queue
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
import wave
from ctypes import wintypes
from pathlib import Path

try:
    import winsound
except ImportError:  # non-Windows import for tests
    winsound = None

LOG = logging.getLogger("hex-hotkey")

_HERE = Path(__file__).resolve().parent
_BASE = _HERE.parent
DEFAULT_ENDPOINT = (_BASE / "docker" / "shared" / "hex-endpoint.json") if (_BASE / "docker").is_dir() else (_BASE / "shared" / "hex-endpoint.json")
DEFAULT_HOTKEY = "lalt"
SOUND_DIR = _HERE / "sounds"


def audio_config_path() -> Path:
    env = os.environ.get("HEX_AUDIO_CONFIG")
    if env:
        return Path(env)
    if (_BASE / "docker").is_dir():
        return Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "hex-hotkey" / "audio-config.json"
    return _BASE / "audio-config.json"


def load_audio_config() -> dict | None:
    try:
        with open(audio_config_path(), "r", encoding="utf-8") as f:
            data = json.load(f)
        if data.get("backend") not in ("winmm", "wasapi", "browser", "auto"):
            return None
        return data
    except Exception:  # noqa: BLE001
        return None


def save_audio_config(config: dict) -> None:
    path = audio_config_path()
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(config, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    tmp.replace(path)


def play_capture_sound(name: str) -> None:
    """Plays the calm, attenuated Classic start/stop cue asynchronously."""
    if winsound is None:
        return
    path = SOUND_DIR / f"{name}.wav"
    if not path.is_file():
        return
    try:
        winsound.PlaySound(str(path), winsound.SND_FILENAME | winsound.SND_ASYNC | winsound.SND_NODEFAULT)
    except Exception as exc:  # noqa: BLE001
        LOG.warning("sound %s failed: %s", name, exc)

VK = {
    "lctrl": 0xA2,
    "rctrl": 0xA3,
    "lalt": 0xA4,
    "ralt": 0xA5,
    "lshift": 0xA0,
    "rshift": 0xA1,
    "space": 0x20,
    "enter": 0x0D,
    "tab": 0x09,
    "esc": 0x1B,
}
VK.update({f"f{i}": 0x6F + i for i in range(1, 25)})
for _ch in "abcdefghijklmnopqrstuvwxyz0123456789":
    VK[_ch] = ord(_ch.upper())

MODIFIER_KEYS = {"lctrl", "rctrl", "lalt", "ralt", "lshift", "rshift", "ctrl", "alt", "shift"}
MODIFIER_GROUPS = {
    "ctrl": {0xA2, 0xA3},
    "lctrl": {0xA2},
    "rctrl": {0xA3},
    "alt": {0xA4, 0xA5},
    "lalt": {0xA4},
    "ralt": {0xA5},
    "shift": {0xA0, 0xA1},
    "lshift": {0xA0},
    "rshift": {0xA1},
}


def parse_hotkey(spec: str) -> tuple[set[int], int, bool]:
    """Return (required modifier VK set, trigger VK, trigger is a modifier)."""
    parts = [p.strip().lower() for p in spec.split("+") if p.strip()]
    if not parts:
        raise ValueError("empty hotkey")
    main = parts[-1]
    if main not in VK:
        raise ValueError(f"unknown hotkey key: {main}")
    trigger = VK[main]
    mods: set[int] = set()
    for part in parts[:-1]:
        if part not in MODIFIER_GROUPS:
            raise ValueError(f"unknown modifier: {part}")
        mods |= MODIFIER_GROUPS[part]
    is_modifier = main in MODIFIER_KEYS
    if is_modifier:
        # A single modifier key is its own trigger; no other modifier required.
        trigger = VK[main]
        mods -= MODIFIER_GROUPS.get(main, {trigger})
    return mods, trigger, is_modifier


def load_endpoint(path: Path, timeout: float = 60.0) -> dict:
    deadline = time.time() + timeout
    last = ""
    while time.time() < deadline:
        try:
            with open(path, "r", encoding="utf-8") as f:
                data = json.load(f)
            if data.get("url") and data.get("token") and data.get("model"):
                return data
            last = "endpoint file is missing fields"
        except Exception as exc:  # noqa: BLE001
            last = str(exc)
        time.sleep(0.5)
    raise RuntimeError(f"Hex container endpoint not ready at {path}: {last}")


def _request(endpoint: dict, method: str, path: str, body: bytes | None = None,
             content_type: str | None = None, timeout: float = 30.0, stream: bool = False):
    headers = {"Authorization": f"Bearer {endpoint['token']}"}
    if content_type:
        headers["Content-Type"] = content_type
    if body is None and method == "POST":
        headers["Content-Length"] = "0"
    req = urllib.request.Request(endpoint["url"] + path, data=body, method=method, headers=headers)
    try:
        response = urllib.request.urlopen(req, timeout=timeout)
        return response if stream else (response.status, response.read())
    except urllib.error.HTTPError as exc:
        detail = exc.read().decode("utf-8", "replace")
        raise RuntimeError(f"HTTP {exc.code}: {detail}") from exc


def prepare_model(endpoint: dict) -> None:
    model = urllib.request.quote(endpoint["model"], safe="")
    LOG.info("preparing model %s", endpoint["model"])
    deadline = time.time() + 180.0
    while True:
        try:
            response = _request(endpoint, "POST", f"/models/{model}/prepare", timeout=180.0, stream=True)
        except RuntimeError as exc:
            if "prepare-busy" in str(exc) and time.time() < deadline:
                time.sleep(0.3)
                continue
            raise
        try:
            for raw in response:
                line = raw.decode("utf-8", "replace").strip()
                if not line.startswith("data:"):
                    continue
                try:
                    event = json.loads(line[5:].strip())
                except json.JSONDecodeError:
                    continue
                kind = event.get("type")
                if kind == "ok":
                    LOG.info("model ready")
                    return
                if kind == "error":
                    raise RuntimeError(f"model prepare failed: {event}")
        finally:
            response.close()
        raise RuntimeError("model prepare ended without an answer")


def transcribe(endpoint: dict, wav: bytes) -> str:
    model = urllib.request.quote(endpoint["model"], safe="")
    language = urllib.request.quote(endpoint.get("language", "ru"), safe="")
    path = f"/transcriptions?model={model}&language={language}"
    for attempt in (1, 2):
        try:
            _, body = _request(endpoint, "POST", path, body=wav, content_type="audio/wav", timeout=90.0)
            data = json.loads(body.decode("utf-8"))
            if "transcript" in data:
                return (data.get("transcript") or "").strip()
            if data.get("code") == "no-speech":
                return ""
            raise RuntimeError(f"transcription error: {data}")
        except RuntimeError as exc:
            text = str(exc)
            if attempt == 1 and ("model-not-ready" in text or "model-not-loaded" in text or "HTTP 409" in text):
                prepare_model(endpoint)
                continue
            raise
    raise RuntimeError("unreachable")


def prepare_if_needed(endpoint: dict) -> bool:
    try:
        _, body = _request(endpoint, "GET", "/models?language=ru", timeout=10.0)
        models = json.loads(body.decode("utf-8"))
        item = next((m for m in models if m.get("id") == endpoint["model"]), None)
        if item is None:
            LOG.warning("model %s is not listed by the container", endpoint["model"])
            return False
        if item.get("verified"):
            LOG.info("model %s is ready", endpoint["model"])
            return True
    except Exception as exc:  # noqa: BLE001
        LOG.warning("could not query models: %s", exc)
    return False


# ---------------------------------------------------------------------------
# Windows input, clipboard, and waveIn bindings

user32 = ctypes.WinDLL("user32", use_last_error=True)
kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
winmm = ctypes.WinDLL("winmm", use_last_error=True)

ULONG_PTR = ctypes.c_size_t
LRESULT = ctypes.c_ssize_t
WH_KEYBOARD_LL = 13
WM_KEYDOWN = 0x0100
WM_KEYUP = 0x0101
WM_SYSKEYDOWN = 0x0104
WM_SYSKEYUP = 0x0105
LLKHF_INJECTED = 0x10
LLKHF_UP = 0x80

user32.GetAsyncKeyState.argtypes = [ctypes.c_int]
user32.GetAsyncKeyState.restype = ctypes.c_short
user32.SetWindowsHookExW.argtypes = [ctypes.c_int, ctypes.c_void_p, wintypes.HINSTANCE, wintypes.DWORD]
user32.SetWindowsHookExW.restype = ctypes.c_void_p
user32.CallNextHookEx.argtypes = [ctypes.c_void_p, ctypes.c_int, wintypes.WPARAM, wintypes.LPARAM]
user32.CallNextHookEx.restype = LRESULT
user32.UnhookWindowsHookEx.argtypes = [ctypes.c_void_p]
user32.GetMessageW.argtypes = [ctypes.c_void_p, wintypes.HWND, wintypes.UINT, wintypes.UINT]
user32.GetMessageW.restype = wintypes.BOOL
user32.OpenClipboard.argtypes = [wintypes.HWND]
user32.OpenClipboard.restype = wintypes.BOOL
user32.EmptyClipboard.restype = wintypes.BOOL
user32.SetClipboardData.argtypes = [wintypes.UINT, ctypes.c_void_p]
user32.SetClipboardData.restype = ctypes.c_void_p
user32.GetClipboardData.argtypes = [wintypes.UINT]
user32.GetClipboardData.restype = ctypes.c_void_p
user32.IsClipboardFormatAvailable.argtypes = [wintypes.UINT]
user32.IsClipboardFormatAvailable.restype = wintypes.BOOL
user32.GetClipboardSequenceNumber.restype = wintypes.DWORD
user32.GetForegroundWindow.restype = wintypes.HWND
user32.CloseClipboard.restype = wintypes.BOOL
user32.MessageBeep.argtypes = [wintypes.UINT]
user32.MessageBeep.restype = wintypes.BOOL

kernel32.GlobalAlloc.argtypes = [wintypes.UINT, ctypes.c_size_t]
kernel32.GlobalAlloc.restype = ctypes.c_void_p
kernel32.GlobalLock.argtypes = [ctypes.c_void_p]
kernel32.GlobalLock.restype = ctypes.c_void_p
kernel32.GlobalUnlock.argtypes = [ctypes.c_void_p]
kernel32.GlobalFree.argtypes = [ctypes.c_void_p]
kernel32.GlobalSize.argtypes = [ctypes.c_void_p]
kernel32.GlobalSize.restype = ctypes.c_size_t
kernel32.GetModuleHandleW.argtypes = [wintypes.LPCWSTR]
kernel32.GetModuleHandleW.restype = wintypes.HMODULE
kernel32.CreateMutexW.argtypes = [ctypes.c_void_p, wintypes.BOOL, wintypes.LPCWSTR]
kernel32.CreateMutexW.restype = wintypes.HANDLE


class KBDLLHOOKSTRUCT(ctypes.Structure):
    _fields_ = [
        ("vkCode", wintypes.DWORD),
        ("scanCode", wintypes.DWORD),
        ("flags", wintypes.DWORD),
        ("time", wintypes.DWORD),
        ("dwExtraInfo", ULONG_PTR),
    ]


class MSLLHOOKSTRUCT(ctypes.Structure):
    _fields_ = [
        ("pt", wintypes.POINT),
        ("mouseData", wintypes.DWORD),
        ("flags", wintypes.DWORD),
        ("time", wintypes.DWORD),
        ("dwExtraInfo", ULONG_PTR),
    ]


WH_MOUSE_LL = 14
WM_MOUSEMOVE = 0x0200
WM_LBUTTONDOWN = 0x0201
WM_LBUTTONUP = 0x0202
LLMHF_INJECTED = 0x01


class KEYBDINPUT(ctypes.Structure):
    _fields_ = [
        ("wVk", wintypes.WORD),
        ("wScan", wintypes.WORD),
        ("dwFlags", wintypes.DWORD),
        ("time", wintypes.DWORD),
        ("dwExtraInfo", ULONG_PTR),
    ]


class MOUSEINPUT(ctypes.Structure):
    _fields_ = [
        ("dx", wintypes.LONG),
        ("dy", wintypes.LONG),
        ("mouseData", wintypes.DWORD),
        ("dwFlags", wintypes.DWORD),
        ("time", wintypes.DWORD),
        ("dwExtraInfo", ULONG_PTR),
    ]


class INPUTUNION(ctypes.Union):
    _fields_ = [("ki", KEYBDINPUT), ("mi", MOUSEINPUT)]


class INPUT(ctypes.Structure):
    _fields_ = [("type", wintypes.DWORD), ("u", INPUTUNION)]


INPUT_KEYBOARD = 1
KEYEVENTF_KEYUP = 0x0002
user32.SendInput.argtypes = [wintypes.UINT, ctypes.POINTER(INPUT), ctypes.c_int]
user32.SendInput.restype = wintypes.UINT


def key_down(vk: int) -> bool:
    return bool(user32.GetAsyncKeyState(vk) & 0x8000)


def set_clipboard(text: str) -> None:
    data = (text + "\0").encode("utf-16-le")
    for _ in range(20):
        if user32.OpenClipboard(None):
            break
        time.sleep(0.02)
    else:
        raise RuntimeError("could not open the clipboard")
    try:
        user32.EmptyClipboard()
        handle = kernel32.GlobalAlloc(0x0002, len(data))  # GMEM_MOVEABLE
        if not handle:
            raise RuntimeError("GlobalAlloc failed")
        pointer = kernel32.GlobalLock(handle)
        if not pointer:
            kernel32.GlobalFree(handle)
            raise RuntimeError("GlobalLock failed")
        ctypes.memmove(pointer, data, len(data))
        kernel32.GlobalUnlock(handle)
        if not user32.SetClipboardData(13, handle):  # CF_UNICODETEXT
            kernel32.GlobalFree(handle)
            raise RuntimeError("SetClipboardData failed")
    finally:
        user32.CloseClipboard()


def get_clipboard_text() -> str | None:
    if not user32.IsClipboardFormatAvailable(13):
        return None
    for _ in range(20):
        if user32.OpenClipboard(None):
            break
        time.sleep(0.02)
    else:
        return None
    try:
        handle = user32.GetClipboardData(13)
        if not handle:
            return None
        size = kernel32.GlobalSize(handle)
        pointer = kernel32.GlobalLock(handle)
        if not pointer:
            return None
        try:
            if size >= 2:
                return ctypes.wstring_at(pointer, max(0, size // 2 - 1))
            return ctypes.wstring_at(pointer)
        finally:
            kernel32.GlobalUnlock(handle)
    finally:
        user32.CloseClipboard()


def copy_selection() -> tuple[str | None, str | None]:
    """Copy the current selection and return (selected text, previous clipboard text)."""
    previous = get_clipboard_text()
    before = user32.GetClipboardSequenceNumber()
    send_input((0x11, 0), (0x43, 0), (0x43, KEYEVENTF_KEYUP), (0x11, KEYEVENTF_KEYUP))
    selected = None
    for _ in range(12):
        time.sleep(0.025)
        after = user32.GetClipboardSequenceNumber()
        if after != before:
            selected = get_clipboard_text()
            if selected is not None:
                break
    if previous is not None and selected != previous:
        try:
            set_clipboard(previous)
        except Exception:  # noqa: BLE001
            pass
    return selected, previous


def send_input(*events: tuple[int, int]) -> None:
    array = (INPUT * len(events))()
    for index, (vk, flags) in enumerate(events):
        array[index].type = INPUT_KEYBOARD
        array[index].u.ki = KEYBDINPUT(vk, 0, flags, 0, 0)
    sent = user32.SendInput(len(events), array, ctypes.sizeof(INPUT))
    if sent != len(events):
        raise RuntimeError("SendInput failed")


def paste_text(text: str) -> None:
    if not text:
        return
    set_clipboard(text)
    # Let the held hotkey go before sending Ctrl+V ourselves.
    deadline = time.time() + 1.0
    modifiers = (0xA2, 0xA3, 0xA4, 0xA5, 0xA0, 0xA1)
    while time.time() < deadline and any(key_down(v) for v in modifiers):
        time.sleep(0.01)
    time.sleep(0.04)
    send_input((0x11, 0), (0x56, 0), (0x56, KEYEVENTF_KEYUP), (0x11, KEYEVENTF_KEYUP))


# waveIn structures

WAVE_MAPPER = 0xFFFFFFFF
WHDR_DONE = 0x00000001
WAVE_FORMAT_PCM = 1
WAVEHDR_SIZE = None


class WAVEFORMATEX(ctypes.Structure):
    _pack_ = 1
    _fields_ = [
        ("wFormatTag", wintypes.WORD),
        ("nChannels", wintypes.WORD),
        ("nSamplesPerSec", wintypes.DWORD),
        ("nAvgBytesPerSec", wintypes.DWORD),
        ("nBlockAlign", wintypes.WORD),
        ("wBitsPerSample", wintypes.WORD),
        ("cbSize", wintypes.WORD),
    ]


class WAVEHDR(ctypes.Structure):
    _fields_ = [
        ("lpData", ctypes.c_void_p),
        ("dwBufferLength", wintypes.DWORD),
        ("dwBytesRecorded", wintypes.DWORD),
        ("dwUser", ULONG_PTR),
        ("dwFlags", wintypes.DWORD),
        ("dwLoops", wintypes.DWORD),
        ("lpNext", ctypes.c_void_p),
        ("reserved", ctypes.c_void_p),
    ]


WAVEHDR_SIZE = ctypes.sizeof(WAVEHDR)

class WAVEINCAPSW(ctypes.Structure):
    _fields_ = [
        ("wMid", wintypes.WORD),
        ("wPid", wintypes.WORD),
        ("vDriverVersion", wintypes.UINT),
        ("szPname", wintypes.WCHAR * 32),
        ("dwFormats", wintypes.DWORD),
        ("wChannels", wintypes.WORD),
        ("wReserved1", wintypes.WORD),
    ]


winmm.waveInGetNumDevs.argtypes = []
winmm.waveInGetNumDevs.restype = wintypes.UINT
winmm.waveInGetDevCapsW.argtypes = [ULONG_PTR, ctypes.POINTER(WAVEINCAPSW), wintypes.UINT]
winmm.waveInGetDevCapsW.restype = wintypes.UINT
winmm.waveInOpen.argtypes = [ctypes.POINTER(wintypes.HANDLE), wintypes.UINT, ctypes.POINTER(WAVEFORMATEX),
                             ULONG_PTR, ULONG_PTR, wintypes.DWORD]
winmm.waveInOpen.restype = wintypes.UINT
winmm.waveInPrepareHeader.argtypes = [wintypes.HANDLE, ctypes.POINTER(WAVEHDR), wintypes.UINT]
winmm.waveInPrepareHeader.restype = wintypes.UINT
winmm.waveInUnprepareHeader.argtypes = [wintypes.HANDLE, ctypes.POINTER(WAVEHDR), wintypes.UINT]
winmm.waveInUnprepareHeader.restype = wintypes.UINT
winmm.waveInAddBuffer.argtypes = [wintypes.HANDLE, ctypes.POINTER(WAVEHDR), wintypes.UINT]
winmm.waveInAddBuffer.restype = wintypes.UINT
winmm.waveInStart.argtypes = [wintypes.HANDLE]
winmm.waveInStart.restype = wintypes.UINT
winmm.waveInStop.argtypes = [wintypes.HANDLE]
winmm.waveInStop.restype = wintypes.UINT
winmm.waveInReset.argtypes = [wintypes.HANDLE]
winmm.waveInReset.restype = wintypes.UINT
winmm.waveInClose.argtypes = [wintypes.HANDLE]
winmm.waveInClose.restype = wintypes.UINT


def list_input_devices() -> list[dict]:
    devices = []
    count = int(winmm.waveInGetNumDevs())
    for index in range(count):
        caps = WAVEINCAPSW()
        res = winmm.waveInGetDevCapsW(index, ctypes.byref(caps), ctypes.sizeof(caps))
        if res == 0:
            devices.append({"index": index, "name": caps.szPname, "channels": int(caps.wChannels), "formats": int(caps.dwFormats)})
    return devices


def list_wasapi_devices() -> list[dict]:
    try:
        import sounddevice as sd
    except Exception:  # noqa: BLE001
        return []
    result = []
    try:
        hostapis = sd.query_hostapis()
        devices = sd.query_devices()
    except Exception:  # noqa: BLE001
        return []
    for api_index, api in enumerate(hostapis):
        name = str(api.get("name", ""))
        if "WASAPI" not in name.upper():
            continue
        default = api.get("default_input_device", -1)
        for index in api.get("devices", []):
            info = devices[index]
            if int(info.get("max_input_channels", 0)) <= 0:
                continue
            result.append({
                "index": index,
                "name": info.get("name", ""),
                "channels": int(info.get("max_input_channels", 0)),
                "rate": int(float(info.get("default_samplerate", 48000))),
                "default": index == default,
            })
    return result


def format_input_devices() -> str:
    lines = ["WinMM input devices:"]
    devices = list_input_devices()
    if not devices:
        lines.append("  none")
    for d in devices:
        lines.append(f"  {d['index']}: {d['name']} ({d['channels']} ch)")
    lines.append("WASAPI input devices (sounddevice/PortAudio):")
    wasapi = list_wasapi_devices()
    if not wasapi:
        lines.append("  none (install sounddevice to enable WASAPI fallback)")
    for d in wasapi:
        mark = " default" if d["default"] else ""
        lines.append(f"  {d['index']}: {d['name']} ({d['channels']} ch, {d['rate']} Hz{mark})")
    return "\n".join(lines)


def to_16k_mono(pcm: bytes, rate: int, channels: int) -> bytes:
    if not pcm:
        return b""
    from array import array

    samples = array("h")
    samples.frombytes(pcm[: len(pcm) - (len(pcm) % 2)])
    if channels > 1:
        frames = len(samples) // channels
        if channels == 2:
            mono = array("h", ((samples[i * 2] + samples[i * 2 + 1]) // 2 for i in range(frames)))
        else:
            mono = array("h", (sum(samples[i * channels + c] for c in range(channels)) // channels for i in range(frames)))
    else:
        mono = samples
    if rate == 16_000:
        return mono.tobytes()
    if not len(mono):
        return b""
    out_len = max(1, int(len(mono) * 16_000 / rate))
    out = array("h", [0]) * out_len
    step = rate / 16_000
    for i in range(out_len):
        pos = i * step
        left = int(pos)
        right = min(left + 1, len(mono) - 1)
        frac = pos - left
        out[i] = int(mono[left] * (1.0 - frac) + mono[right] * frac)
    return out.tobytes()


def _wasapi_candidates(sd, device: int | None, preferred_channels: int | None, preferred_rate: int | None):
    hostapis = sd.query_hostapis()
    devices = sd.query_devices()
    wasapi = next((i for i, h in enumerate(hostapis) if "WASAPI" in str(h.get("name", "")).upper()), None)
    if wasapi is None:
        return []
    api = hostapis[wasapi]
    inputs = [int(d) for d in api.get("devices", [])
              if 0 <= int(d) < len(devices) and int(devices[int(d)].get("max_input_channels", 0)) > 0]
    if not inputs:
        return []
    default = api.get("default_input_device", -1)
    ordered: list[int] = []
    if default is not None and int(default) in inputs:
        ordered.append(int(default))
    ordered.extend(d for d in inputs if d not in ordered)
    if device is not None and int(device) in inputs:
        ordered = [int(device)] + [d for d in ordered if d != int(device)]
    candidates = []
    for index in ordered:
        info = devices[index]
        max_channels = max(1, int(info.get("max_input_channels", 1)))
        default_rate = int(float(info.get("default_samplerate", 48000)))
        rates: list[int] = []
        if preferred_rate:
            rates.append(int(preferred_rate))
        for r in (default_rate, 48000, 44100, 32000, 16000):
            if r not in rates:
                rates.append(r)
        channels_list: list[int] = []
        if preferred_channels:
            channels_list.append(int(preferred_channels))
        for c in (max_channels, 4, 2, 1):
            if 1 <= c <= max_channels and c not in channels_list:
                channels_list.append(c)
        for rate in rates:
            for channels in channels_list:
                candidates.append((int(index), channels, rate, str(info.get("name", ""))))
    return candidates


def probe_wasapi_main(device: int | None = None, preferred_channels: int | None = None,
                      preferred_rate: int | None = None) -> tuple[dict | None, bytes, list[str]]:
    """Probe WASAPI in the current (main) thread, matching the standalone browser-like check."""
    try:
        import sounddevice as sd
    except Exception as exc:  # noqa: BLE001
        return None, b"", [f"sounddevice is not installed ({exc})"]
    candidates = _wasapi_candidates(sd, device, preferred_channels, preferred_rate)
    attempts: list[str] = []
    if not candidates:
        return None, b"", ["no WASAPI input device found"]
    for dev, channels, rate, name in candidates:
        stream = None
        chunks: list[bytes] = []
        try:
            def callback(indata, frames, time_info, status) -> None:  # noqa: ANN001
                if frames:
                    chunks.append(bytes(indata))

            stream = sd.RawInputStream(samplerate=rate, channels=channels, dtype="int16", device=dev, callback=callback)
            stream.start()
            time.sleep(0.15)
            stream.stop()
            stream.close()
            data = b"".join(chunks)
            if data:
                LOG.info("WASAPI main probe OK device=%s channels=%d rate=%d (%s)", dev, channels, rate, name)
                return {"backend": "wasapi", "device": dev, "channels": channels, "rate": rate,
                        "driver": "WASAPI (new)", "name": name}, data, attempts
            attempts.append(f"device={dev} channels={channels} rate={rate}: no audio data")
        except Exception as exc:  # noqa: BLE001
            line = f"device={dev} channels={channels} rate={rate}: {str(exc).splitlines()[0]}"
            attempts.append(line)
            LOG.info("WASAPI main probe failed: %s", line)
            if stream is not None:
                try:
                    stream.stop()
                except Exception:  # noqa: BLE001
                    pass
                try:
                    stream.close()
                except Exception:  # noqa: BLE001
                    pass
    return None, b"", attempts


def run_wasapi_helper(args: argparse.Namespace) -> int:
    """Child process: capture WASAPI in its main thread on start/stop commands and stream PCM16 to stdout."""
    try:
        import sounddevice as sd
    except Exception as exc:  # noqa: BLE001
        sys.stderr.write(f"FAILED sounddevice is not installed ({exc})\n")
        sys.stderr.flush()
        return 1
    while True:
        line = sys.stdin.readline()
        if not line:
            return 0
        command = line.strip()
        if command in ("", "quit"):
            return 0
        if command != "start":
            continue
        stream = None
        chosen = None
        errors: list[str] = []
        for dev, channels, rate, name in _wasapi_candidates(sd, args.device, args.channels, args.rate):
            try:
                def callback(indata, frames, time_info, status) -> None:  # noqa: ANN001
                    if frames:
                        os.write(1, bytes(indata))

                stream = sd.RawInputStream(samplerate=rate, channels=channels, dtype="int16", device=dev, callback=callback)
                stream.start()
                chosen = {"device": dev, "channels": channels, "rate": rate, "name": name}
                break
            except Exception as exc:  # noqa: BLE001
                msg = f"device={dev} channels={channels} rate={rate}: {str(exc).splitlines()[0]}"
                errors.append(msg)
                sys.stderr.write("ATTEMPT " + msg + "\n")
                sys.stderr.flush()
                if stream is not None:
                    try:
                        stream.stop()
                    except Exception:  # noqa: BLE001
                        pass
                    try:
                        stream.close()
                    except Exception:  # noqa: BLE001
                        pass
                    stream = None
        if stream is None or chosen is None:
            sys.stderr.write("FAILED WASAPI open failed: " + (errors[-1] if errors else "no working format") + "\n")
            sys.stderr.flush()
            continue
        sys.stderr.write("CONFIG " + json.dumps(chosen) + "\n")
        sys.stderr.write("READY\n")
        sys.stderr.flush()
        command = "stop"
        while True:
            line = sys.stdin.readline()
            if not line:
                command = "quit"
                break
            command = line.strip()
            if command in ("stop", "quit"):
                break
        try:
            stream.stop()
        except Exception:  # noqa: BLE001
            pass
        try:
            stream.close()
        except Exception:  # noqa: BLE001
            pass
        sys.stderr.write("STOPPED\n")
        sys.stderr.flush()
        if command == "quit":
            return 0


class WasapiClient:
    """Persistent helper process so WASAPI startup does not delay the start of dictation."""

    def __init__(self, prefs: tuple[int | None, int | None, int | None]):
        self.prefs = prefs
        cmd = [sys.executable, str(Path(__file__).resolve()), "--wasapi-helper"]
        if prefs[0] is not None:
            cmd += ["--device", str(prefs[0])]
        if prefs[1] is not None:
            cmd += ["--channels", str(prefs[1])]
        if prefs[2] is not None:
            cmd += ["--rate", str(prefs[2])]
        flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
        self.proc = subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                     creationflags=flags)
        self.capturing = False
        self.chunks: list[bytes] = []
        self.config: dict = {}
        self.error: str | None = None
        self.ready = threading.Event()
        self.stopped = threading.Event()
        self.reader = threading.Thread(target=self._read_stdout, name="hex-wasapi-out", daemon=True)
        self.stderr_reader = threading.Thread(target=self._read_stderr, name="hex-wasapi-err", daemon=True)
        self.reader.start()
        self.stderr_reader.start()

    def alive(self) -> bool:
        return self.proc.poll() is None

    def _read_stdout(self) -> None:
        while True:
            chunk = self.proc.stdout.read(8192) if self.proc.stdout else b""
            if not chunk:
                break
            if self.capturing:
                self.chunks.append(chunk)

    def _read_stderr(self) -> None:
        if not self.proc.stderr:
            return
        for raw in iter(self.proc.stderr.readline, b""):
            line = raw.decode("utf-8", "replace").strip()
            if not line:
                continue
            if line.startswith("CONFIG "):
                try:
                    self.config.update(json.loads(line[7:]))
                except Exception:  # noqa: BLE001
                    pass
            elif line == "READY":
                self.ready.set()
            elif line == "STOPPED":
                self.stopped.set()
            elif line.startswith("FAILED"):
                self.error = line[7:].strip() if line.startswith("FAILED ") else line[6:].strip()
                self.ready.set()
                self.stopped.set()
            elif line.startswith("ATTEMPT "):
                LOG.info("WASAPI helper: %s", line[8:])

    def start(self) -> tuple[dict | None, str | None]:
        if not self.alive():
            return None, "WASAPI helper is not running"
        self.error = None
        self.config = {}
        self.ready.clear()
        self.stopped.clear()
        self.chunks = []
        self.capturing = True
        try:
            self.proc.stdin.write(b"start\n")
            self.proc.stdin.flush()
        except Exception as exc:  # noqa: BLE001
            self.capturing = False
            return None, f"WASAPI helper write failed: {exc}"
        if not self.ready.wait(timeout=5.0):
            self.capturing = False
            return None, "WASAPI helper start timeout"
        if self.error:
            self.capturing = False
            return None, self.error
        if not self.config:
            self.capturing = False
            return None, "WASAPI helper did not report config"
        return self.config, None

    def stop(self) -> tuple[bytes, str | None]:
        try:
            if self.alive():
                self.proc.stdin.write(b"stop\n")
                self.proc.stdin.flush()
        except Exception:  # noqa: BLE001
            pass
        self.stopped.wait(timeout=2.0)
        time.sleep(0.05)
        self.capturing = False
        data = b"".join(self.chunks)
        self.chunks = []
        return data, None

    def close(self) -> None:
        try:
            if self.alive():
                self.proc.stdin.write(b"quit\n")
                self.proc.stdin.flush()
        except Exception:  # noqa: BLE001
            pass
        try:
            self.proc.wait(timeout=1.0)
        except Exception:  # noqa: BLE001
            try:
                self.proc.kill()
            except Exception:  # noqa: BLE001
                pass


_WASAPI_CLIENT: WasapiClient | None = None
_WASAPI_CLIENT_LOCK = threading.Lock()


def get_wasapi_client(prefs: tuple[int | None, int | None, int | None]) -> WasapiClient:
    global _WASAPI_CLIENT
    with _WASAPI_CLIENT_LOCK:
        if _WASAPI_CLIENT is not None and _WASAPI_CLIENT.alive() and _WASAPI_CLIENT.prefs == prefs:
            return _WASAPI_CLIENT
        if _WASAPI_CLIENT is not None:
            _WASAPI_CLIENT.close()
        _WASAPI_CLIENT = WasapiClient(prefs)
        return _WASAPI_CLIENT


def warm_wasapi_helper(device: int | None, channels: int | None, rate: int | None) -> None:
    try:
        get_wasapi_client((device, channels, rate))
    except Exception as exc:  # noqa: BLE001
        LOG.info("could not prewarm WASAPI helper: %s", exc)


class Recorder:
    """Records PCM16 with winmm and converts the result to 16 kHz mono."""

    def __init__(self, device: int | None = None, chunk_ms: int = 100, buffers: int = 16, backend: str = "auto",
                 rate: int | None = None, channels: int | None = None, allow_fallback: bool = True):
        self.device = device
        self.chunk_ms = chunk_ms
        self.buffer_count = buffers
        self.backend = backend
        self.preferred_rate = rate
        self.preferred_channels = channels
        self.allow_fallback = allow_fallback
        self.used_backend: str | None = None
        self.used_device: int | None = None
        self.rate = 16_000
        self.channels = 1
        self._lock = threading.Lock()
        self._thread: threading.Thread | None = None
        self._stop = threading.Event()
        self._chunks: list[bytes] = []
        self._error: str | None = None
        self.attempts: list[str] = []

    def start(self) -> None:
        self._stop.clear()
        self._chunks = []
        self._error = None
        self.attempts = []
        self.used_backend = None
        self.used_device = None
        self.rate = 16_000
        self.channels = 1
        self._thread = threading.Thread(target=self._run, name="hex-recorder", daemon=True)
        self._thread.start()

    def wait_ready(self, timeout: float = 6.0) -> bool:
        deadline = time.time() + timeout
        while time.time() < deadline:
            if self.used_backend is not None or self._error is not None:
                return True
            if self._thread is None or not self._thread.is_alive():
                return True
            time.sleep(0.02)
        return False

    def stop(self) -> tuple[bytes, str | None]:
        self._stop.set()
        if self._thread is not None:
            self._thread.join(timeout=3.0)
        data = b"".join(self._chunks)
        if self._error is None and (self.rate != 16_000 or self.channels != 1):
            data = to_16k_mono(data, self.rate, self.channels)
        return data, self._error

    def _open(self, handle) -> tuple[bool, str]:
        devices = list_input_devices()
        if not devices:
            return False, "microphone not found: no audio input devices. Connect a microphone and enable it in Windows Sound settings"
        if self.device is None:
            candidates = [WAVE_MAPPER] + [d["index"] for d in devices]
        else:
            candidates = [self.device]
        formats = [(16_000, 1), (48_000, 1), (48_000, 2), (44_100, 1), (44_100, 2), (32_000, 1)]
        last_error = 0
        for dev in candidates:
            for rate, channels in formats:
                fmt = WAVEFORMATEX(WAVE_FORMAT_PCM, channels, rate, rate * channels * 2, channels * 2, 16, 0)
                result = winmm.waveInOpen(ctypes.byref(handle), dev, ctypes.byref(fmt), 0, 0, 0)
                if result == 0:
                    self.rate = rate
                    self.channels = channels
                    self.used_device = None if dev == WAVE_MAPPER else int(dev)
                    label = "default" if dev == WAVE_MAPPER else str(dev)
                    LOG.info("recording device %s %d Hz %d ch", label, rate, channels)
                    return True, ""
                last_error = int(result)
        code = f"MMSYSERR_INVALPARAM (11)" if last_error == 11 else f"code {last_error}"
        return False, (f"waveInOpen failed: {last_error} [{code}]. Check microphone privacy access for desktop apps, "
                       f"enable an input device in Windows Sound settings, or pass --device with a device from --list-devices")

    def _reset_attempt(self) -> None:
        self._chunks = []
        self._error = None
        self.used_backend = None
        self.used_device = None
        self.rate = 16_000
        self.channels = 1

    def _run(self) -> None:
        if self.backend == "browser":
            self._run_browser()
            return
        if self.backend == "wasapi":
            self._run_wasapi(use_preferences=True)
            if self._error is None or not self.allow_fallback:
                return
            first = self._error
            LOG.info("configured WASAPI failed (%s); trying fallback", first)
            self._reset_attempt()
            self.device = None
            self.preferred_rate = None
            self.preferred_channels = None
            self._run_winmm()
            if self._error is None:
                return
            winmm_error = self._error
            self._reset_attempt()
            self._run_wasapi(use_preferences=False)
            if self._error is not None:
                self._error = f"WASAPI: {first}; WinMM: {winmm_error}; WASAPI auto: {self._error}"
            return
        if self.backend == "winmm":
            self._run_winmm()
            if self._error is None or not self.allow_fallback:
                return
            first = self._error
            LOG.info("WinMM capture unavailable (%s); trying WASAPI", first)
            self._reset_attempt()
            self.device = None
            self._run_wasapi(use_preferences=False)
            if self._error is not None:
                self._error = f"WinMM: {first}; WASAPI: {self._error}"
            return
        self._run_winmm()
        if self._error is None:
            return
        winmm_error = self._error
        LOG.info("WinMM capture unavailable (%s); trying WASAPI", winmm_error)
        self._reset_attempt()
        self._run_wasapi(use_preferences=False)
        if self._error is not None:
            self._error = f"WinMM: {winmm_error}; WASAPI: {self._error}"

    def _run_browser(self) -> None:
        try:
            from browser_audio import PORT, ensure_server

            port = int(os.environ.get("HEX_BROWSER_PORT", str(PORT)))
            hub, _ = ensure_server(port)
            hub.begin()
            self.used_backend = "browser"
            self.used_device = None
            self.rate = 48000
            self.channels = 1
            LOG.info("recording via browser page http://127.0.0.1:%d/", port)
            while not self._stop.is_set():
                time.sleep(0.02)
            data, rate, last = hub.end()
            if not data or (last and time.time() - last > 2.0):
                self.used_backend = None
                self._error = (f"no audio from browser. Open http://127.0.0.1:{port}/ in Edge or Chrome, "
                               "click the microphone button, allow access and keep the tab open")
                return
            self.rate = rate
            self.channels = 1
            self._chunks = [data]
        except Exception as exc:  # noqa: BLE001
            self.used_backend = None
            self._error = f"browser capture failed: {exc}"

    def _run_wasapi(self, use_preferences: bool = False) -> None:
        prefs = ((self.device, self.preferred_channels, self.preferred_rate) if use_preferences
                 else (None, None, None))
        try:
            client = get_wasapi_client(prefs)
            config, error = client.start()
            if error or not config:
                self.used_backend = None
                self._error = f"WASAPI helper failed: {error or 'no config'}"
                self.attempts.append(self._error)
                return
            self.used_device = config.get("device")
            self.channels = int(config.get("channels", 1))
            self.rate = int(config.get("rate", 48000))
            self.used_backend = "wasapi"
            LOG.info("recording WASAPI helper device %s %d Hz %d ch (%s)", self.used_device, self.rate,
                     self.channels, config.get("name", ""))
            while not self._stop.is_set() and client.alive():
                time.sleep(0.02)
            data, stop_error = client.stop()
            if data:
                self._chunks = [data]
            if not data and stop_error:
                self.used_backend = None
                self._error = stop_error
        except Exception as exc:  # noqa: BLE001
            self.used_backend = None
            self._error = f"WASAPI helper failed: {exc}"

    def _run_winmm(self) -> None:
        handle = wintypes.HANDLE()
        ok, error = self._open(handle)
        if not ok:
            self._error = error
            return
        self.used_backend = "winmm"
        chunk_bytes = self.rate * self.channels * 2 * self.chunk_ms // 1000
        raws = [ctypes.create_string_buffer(chunk_bytes) for _ in range(self.buffer_count)]
        headers = [
            WAVEHDR(
                lpData=ctypes.cast(raw, ctypes.c_void_p),
                dwBufferLength=chunk_bytes,
                dwBytesRecorded=0,
                dwUser=index,
                dwFlags=0,
                dwLoops=0,
                lpNext=None,
                reserved=None,
            )
            for index, raw in enumerate(raws)
        ]
        prepared: set[int] = set()
        try:
            for index, header in enumerate(headers):
                res = winmm.waveInPrepareHeader(handle, ctypes.byref(header), WAVEHDR_SIZE)
                if res == 0:
                    prepared.add(index)
                res = winmm.waveInAddBuffer(handle, ctypes.byref(header), WAVEHDR_SIZE)
                if res != 0:
                    self._error = f"waveInAddBuffer failed: {res}"
                    return
            res = winmm.waveInStart(handle)
            if res != 0:
                self._error = f"waveInStart failed: {res}"
                return
            while not self._stop.is_set():
                for index, header in enumerate(headers):
                    if header.dwFlags & WHDR_DONE:
                        if header.dwBytesRecorded:
                            self._chunks.append(ctypes.string_at(header.lpData, header.dwBytesRecorded))
                        winmm.waveInUnprepareHeader(handle, ctypes.byref(header), WAVEHDR_SIZE)
                        prepared.discard(index)
                        if not self._stop.is_set():
                            header.dwFlags = 0
                            header.dwBytesRecorded = 0
                            if winmm.waveInPrepareHeader(handle, ctypes.byref(header), WAVEHDR_SIZE) == 0:
                                prepared.add(index)
                                if winmm.waveInAddBuffer(handle, ctypes.byref(header), WAVEHDR_SIZE) != 0:
                                    self._error = "waveInAddBuffer (refill) failed"
                                    break
                time.sleep(0.012)
        finally:
            winmm.waveInStop(handle)
            winmm.waveInReset(handle)
            for index, header in enumerate(headers):
                if index in prepared:
                    winmm.waveInUnprepareHeader(handle, ctypes.byref(header), WAVEHDR_SIZE)
            winmm.waveInClose(handle)


def pcm_to_wav(pcm: bytes) -> bytes:
    out = io.BytesIO()
    with wave.open(out, "wb") as wav:
        wav.setnchannels(1)
        wav.setsampwidth(2)
        wav.setframerate(16_000)
        wav.writeframes(pcm)
    return out.getvalue()


# ---------------------------------------------------------------------------
# Hotkey state machine and hook


class HotkeyBridge:
    def __init__(self, endpoint: dict, hotkey: str, device: int | None, paste: bool = True,
                 wav_file: Path | None = None, backend: str = "auto", rate: int | None = None,
                 channels: int | None = None, allow_fallback: bool = True):
        self.endpoint = endpoint
        self.modifiers, self.trigger, self.is_modifier = parse_hotkey(hotkey)
        self.device = device
        self.backend = backend
        self.audio_rate = rate
        self.audio_channels = channels
        self.allow_fallback = allow_fallback
        self.paste = paste
        self.queue: queue.Queue = queue.Queue()
        self.recorder: Recorder | None = None
        self.active = False
        self.canceled = False
        self.start_at = 0.0
        self.busy = False
        self.hook = None
        self.passthrough = False
        self.wav_file = wav_file
        self.worker = threading.Thread(target=self._worker, name="hex-worker", daemon=True)
        self.worker.start()

    def _modifiers_held(self) -> bool:
        return all(key_down(vk) for vk in self.modifiers)

    def on_key(self, vk: int, down: bool) -> bool:
        """Handle one physical key event. Returns True to swallow it."""
        # After a chord cancel we hold a synthetic Alt for the running app. Swallow the physical Alt up
        # and let the synthetic key up through.
        if self.passthrough and vk == self.trigger:
            if not down:
                self.passthrough = False
                send_input((self.trigger, KEYEVENTF_KEYUP))
            return True
        # Auto-repeat of our own trigger while recording.
        if down and self.active and vk == self.trigger:
            return True
        if not self.active:
            if down and vk == self.trigger and not self.busy and self._modifiers_held():
                # Shift+Alt is Windows' own language switch. If Shift is already down, pass Alt through.
                if self.is_modifier and any(key_down(v) for v in (0xA0, 0xA1)):
                    return False
                self.active = True
                self.canceled = False
                self.start_at = time.time()
                self.queue.put(("start", None))
                return True
            return False
        # Recording: release trigger or a required modifier, or cancel on another key.
        if (not down) and (vk == self.trigger or vk in self.modifiers):
            self.active = False
            self.queue.put(("stop", self.canceled))
            return True
        if down and vk != self.trigger and vk not in self.modifiers:
            self.active = False
            self.canceled = True
            self.queue.put(("stop", True))
            if self.is_modifier and self.trigger in (0xA4, 0xA5):
                # Let Alt+Shift, Alt+Tab and Alt+F4 reach the system after the chord cancelled dictation.
                self.passthrough = True
                send_input((self.trigger, 0))
                LOG.info("chord passthrough: %s released to system", "left alt" if self.trigger == 0xA4 else "right alt")
            return False
        return False

    def _worker(self) -> None:
        while True:
            action, canceled = self.queue.get()
            if action == "start":
                if self.recorder is not None:
                    try:
                        self.recorder.stop()
                    except Exception:  # noqa: BLE001
                        pass
                LOG.info("recording... release the hotkey to finish")
                play_capture_sound("start")
                self.recorder = Recorder(self.device, backend=self.backend, rate=self.audio_rate,
                                         channels=self.audio_channels, allow_fallback=self.allow_fallback)
                self.recorder.start()
            elif action == "stop":
                self.busy = True
                play_capture_sound("stop")
                try:
                    recorder, self.recorder = self.recorder, None
                    pcm, error = recorder.stop() if recorder else (b"", "not recording")
                    if error:
                        LOG.error("recording failed: %s", error)
                        continue
                    if canceled:
                        LOG.info("dictation canceled")
                        continue
                    seconds = len(pcm) / 32000.0
                    if seconds < 0.3:
                        LOG.info("recording too short (%.2fs), ignored", seconds)
                        continue
                    # Keep the attenuated start cue out of the transcript, as Android zeroes its own start sound.
                    mute = min(len(pcm), 8_960)
                    if mute > 0:
                        pcm = b"\x00" * mute + pcm[mute:]
                    LOG.info("recorded %.2fs, sending to Hex", seconds)
                    text = transcribe(self.endpoint, pcm_to_wav(pcm))
                    LOG.info("transcript: %r", text)
                    if text and self.paste:
                        paste_text(text)
                except Exception as exc:  # noqa: BLE001
                    LOG.exception("dictation failed: %s", exc)
                    user32.MessageBeep(0x10)
                finally:
                    self.busy = False


HOOKPROC = ctypes.WINFUNCTYPE(LRESULT, ctypes.c_int, wintypes.WPARAM, wintypes.LPARAM)
WNDPROC = ctypes.WINFUNCTYPE(LRESULT, wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM)

user32.LoadImageW.argtypes = [wintypes.HINSTANCE, wintypes.LPCWSTR, wintypes.UINT, ctypes.c_int, ctypes.c_int, wintypes.UINT]
user32.LoadImageW.restype = wintypes.HANDLE
user32.RegisterClassW.argtypes = [ctypes.c_void_p]
user32.RegisterClassW.restype = wintypes.ATOM
user32.CreateWindowExW.argtypes = [wintypes.DWORD, wintypes.LPCWSTR, wintypes.LPCWSTR, wintypes.DWORD,
                                   ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int,
                                   wintypes.HWND, wintypes.HMENU, wintypes.HINSTANCE, wintypes.LPVOID]
user32.CreateWindowExW.restype = wintypes.HWND
user32.DefWindowProcW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
user32.DefWindowProcW.restype = LRESULT
user32.DestroyWindow.argtypes = [wintypes.HWND]
user32.DestroyWindow.restype = wintypes.BOOL
user32.PostQuitMessage.argtypes = [ctypes.c_int]
user32.SetTimer.argtypes = [wintypes.HWND, ctypes.c_size_t, wintypes.UINT, ctypes.c_void_p]
user32.SetTimer.restype = ctypes.c_size_t
user32.KillTimer.argtypes = [wintypes.HWND, ctypes.c_size_t]
user32.GetCursorPos.argtypes = [ctypes.c_void_p]
user32.GetCursorPos.restype = wintypes.BOOL
user32.CreatePopupMenu.restype = wintypes.HMENU
user32.AppendMenuW.argtypes = [wintypes.HMENU, wintypes.UINT, ctypes.c_size_t, wintypes.LPCWSTR]
user32.AppendMenuW.restype = wintypes.BOOL
user32.TrackPopupMenu.argtypes = [wintypes.HMENU, wintypes.UINT, ctypes.c_int, ctypes.c_int,
                                  ctypes.c_int, wintypes.HWND, ctypes.c_void_p]
user32.TrackPopupMenu.restype = wintypes.BOOL
user32.DestroyMenu.argtypes = [wintypes.HMENU]
user32.DestroyMenu.restype = wintypes.BOOL
user32.SetForegroundWindow.argtypes = [wintypes.HWND]
user32.SetForegroundWindow.restype = wintypes.BOOL
user32.PostMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
user32.PostMessageW.restype = wintypes.BOOL
user32.MessageBoxW.argtypes = [wintypes.HWND, wintypes.LPCWSTR, wintypes.LPCWSTR, wintypes.UINT]
user32.MessageBoxW.restype = ctypes.c_int
user32.LoadIconW.argtypes = [wintypes.HINSTANCE, ctypes.c_void_p]
user32.LoadIconW.restype = wintypes.HICON
user32.TranslateMessage.argtypes = [ctypes.POINTER(wintypes.MSG)]
user32.TranslateMessage.restype = wintypes.BOOL
user32.DispatchMessageW.argtypes = [ctypes.POINTER(wintypes.MSG)]
user32.DispatchMessageW.restype = LRESULT
user32.TrackPopupMenu.restype = ctypes.c_int
kernel32.CloseHandle.argtypes = [wintypes.HANDLE]
kernel32.CloseHandle.restype = wintypes.BOOL
shell32 = ctypes.WinDLL("shell32", use_last_error=True)


class WNDCLASSW(ctypes.Structure):
    _fields_ = [
        ("style", wintypes.UINT),
        ("lpfnWndProc", WNDPROC),
        ("cbClsExtra", ctypes.c_int),
        ("cbWndExtra", ctypes.c_int),
        ("hInstance", wintypes.HINSTANCE),
        ("hIcon", wintypes.HICON),
        ("hCursor", wintypes.HANDLE),
        ("hbrBackground", wintypes.HBRUSH),
        ("lpszMenuName", wintypes.LPCWSTR),
        ("lpszClassName", wintypes.LPCWSTR),
    ]


class GUID(ctypes.Structure):
    _fields_ = [("Data1", wintypes.DWORD), ("Data2", wintypes.WORD), ("Data3", wintypes.WORD),
                ("Data4", ctypes.c_ubyte * 8)]


class NOTIFYICONDATAW(ctypes.Structure):
    _fields_ = [
        ("cbSize", wintypes.DWORD),
        ("hWnd", wintypes.HWND),
        ("uID", wintypes.UINT),
        ("uFlags", wintypes.UINT),
        ("uCallbackMessage", wintypes.UINT),
        ("hIcon", wintypes.HICON),
        ("szTip", wintypes.WCHAR * 128),
        ("dwState", wintypes.DWORD),
        ("dwStateMask", wintypes.DWORD),
        ("szInfo", wintypes.WCHAR * 256),
        ("uVersion", wintypes.UINT),
        ("szInfoTitle", wintypes.WCHAR * 64),
        ("dwInfoFlags", wintypes.DWORD),
        ("guidItem", GUID),
        ("hBalloonIcon", wintypes.HICON),
    ]


shell32.Shell_NotifyIconW.argtypes = [wintypes.DWORD, ctypes.POINTER(NOTIFYICONDATAW)]
shell32.Shell_NotifyIconW.restype = wintypes.BOOL
NIM_ADD, NIM_MODIFY, NIM_DELETE = 0, 1, 2
NIF_MESSAGE, NIF_ICON, NIF_TIP = 1, 2, 4
WM_APP = 0x8000
WM_TIMER = 0x0113
WM_RBUTTONUP = 0x0205
WM_LBUTTONDBLCLK = 0x0203
WM_NULL = 0x0000
TPM_RETURNCMD = 0x0100
TPM_RIGHTBUTTON = 0x0002
TPM_NONOTIFY = 0x0080
IMAGE_ICON = 1
LR_LOADFROMFILE = 0x0010
IDI_APPLICATION = 32512
MENU_OPEN_LOG = 1001
MENU_EXIT = 1002
MENU_BROWSER = 1003


def open_browser_microphone(open_page: bool = True) -> str:
    from browser_audio import PORT, ensure_server

    port = int(os.environ.get("HEX_BROWSER_PORT", str(PORT)))
    ensure_server(port)
    url = f"http://127.0.0.1:{port}/"
    if open_page:
        try:
            import webbrowser

            webbrowser.open(url)
        except Exception:  # noqa: BLE001
            pass
    return url


def read_endpoint_once(path: Path) -> dict | None:
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
        if data.get("url") and data.get("token") and data.get("model"):
            return data
    except Exception:  # noqa: BLE001
        return None
    return None


class TrayApp:
    """Hidden window with a tray icon; owns the keyboard hook and bridge."""

    def __init__(self, args: argparse.Namespace, log_path: Path):
        self.args = args
        self.log_path = log_path
        self.endpoint_path = Path(args.endpoint)
        self.endpoint: dict | None = None
        self.bridge: HotkeyBridge | None = None
        self.hook_proc: HOOKPROC | None = None
        self.hook = None
        self.tip = ""
        self.instance = kernel32.GetModuleHandleW(None)
        self.class_name = "HexGigaamTrayWnd"
        self.wndproc = WNDPROC(self._wndproc)
        self.hwnd = None
        self.icon = None
        self.timer_id = 1
        self.logged_waiting = False
        self.mouse_hook_proc: HOOKPROC | None = None
        self.mouse_hook = None
        self.drag_start: tuple[int, int, float] | None = None
        self.drag_hwnd = None
        self.fix_enabled = not getattr(args, "no_fix", False)
        self.fix_lock = threading.Lock()
        self.fix_model = Path(args.text_model).resolve() if getattr(args, "text_model", None) else None
        self.ui = None
        if self.fix_enabled:
            try:
                from text_fix_ui import FixUI

                self.ui = FixUI()
            except Exception as exc:  # noqa: BLE001
                LOG.warning("fix ui unavailable: %s", exc)
                self.fix_enabled = False

    def _wndproc(self, hwnd, msg, wparam, lparam):
        try:
            if msg == WM_TIMER:
                self.poll()
                return 0
            if msg == WM_APP + 1:
                event = lparam & 0xFFFF
                if event in (WM_RBUTTONUP, WM_LBUTTONDBLCLK):
                    self.show_menu()
                return 0
            if msg == 0x0002:  # WM_DESTROY
                user32.PostQuitMessage(0)
                return 0
        except Exception as exc:  # noqa: BLE001
            LOG.exception("tray message failed: %s", exc)
        return user32.DefWindowProcW(hwnd, msg, wparam, lparam)

    def start(self) -> None:
        wc = WNDCLASSW()
        wc.style = 0
        wc.lpfnWndProc = self.wndproc
        wc.cbClsExtra = 0
        wc.cbWndExtra = 0
        wc.hInstance = self.instance
        wc.hIcon = None
        wc.hCursor = None
        wc.hbrBackground = None
        wc.lpszMenuName = None
        wc.lpszClassName = self.class_name
        if not user32.RegisterClassW(ctypes.byref(wc)):
            err = ctypes.get_last_error()
            if err != 1410:  # ERROR_CLASS_ALREADY_EXISTS
                raise RuntimeError(f"RegisterClassW failed: {err}")
        self.hwnd = user32.CreateWindowExW(0, self.class_name, "Hex GigaAM v4", 0, 0, 0, 0, 0,
                                           None, None, self.instance, None)
        if not self.hwnd:
            raise RuntimeError(f"CreateWindowExW failed: {ctypes.get_last_error()}")
        ico_path = Path(__file__).resolve().parent / "hex.ico"
        self.icon = user32.LoadImageW(None, str(ico_path), IMAGE_ICON, 0, 0, LR_LOADFROMFILE)
        if not self.icon:
            self.icon = user32.LoadIconW(None, ctypes.c_void_p(IDI_APPLICATION))
        self.tip = "Hex GigaAM v4 — запуск…"
        self._notify(NIM_ADD)
        user32.SetTimer(self.hwnd, self.timer_id, 1000, None)
        if self.fix_enabled:
            self.mouse_hook_proc = HOOKPROC(self._mouse_proc)
            self.mouse_hook = user32.SetWindowsHookExW(WH_MOUSE_LL, ctypes.cast(self.mouse_hook_proc, ctypes.c_void_p),
                                                       self.instance, 0)
            if self.mouse_hook:
                LOG.info("selection popup installed")
            else:
                LOG.warning("mouse hook failed: %s", ctypes.get_last_error())
        if getattr(self.args, "backend", None) == "wasapi":
            warm_wasapi_helper(getattr(self.args, "device", None), getattr(self.args, "audio_channels", None),
                               getattr(self.args, "audio_rate", None))
        if getattr(self.args, "backend", None) == "browser":
            open_now = not getattr(self.args, "no_browser_open", False)
            url = open_browser_microphone(open_now)
            LOG.info("browser microphone page %s: %s", "opened" if open_now else "ready", url)
        LOG.info("tray icon installed")
        self.poll()

    def _mouse_proc(self, code: int, wparam: int, lparam: int) -> int:
        try:
            if code >= 0:
                info = ctypes.cast(lparam, ctypes.POINTER(MSLLHOOKSTRUCT)).contents
                if not (info.flags & LLMHF_INJECTED):
                    if wparam == WM_LBUTTONDOWN:
                        if self.ui is not None:
                            self.ui.hide_button()
                        self.drag_start = (info.pt.x, info.pt.y, time.time())
                        self.drag_hwnd = user32.GetForegroundWindow()
                    elif wparam == WM_LBUTTONUP and self.drag_start is not None:
                        sx, sy, started = self.drag_start
                        self.drag_start = None
                        elapsed = time.time() - started
                        moved = abs(info.pt.x - sx) >= 14 or abs(info.pt.y - sy) >= 14
                        hwnd = self.drag_hwnd
                        if moved and 0.04 < elapsed < 10.0 and hwnd and hwnd != self.hwnd:
                            threading.Timer(0.18, self._check_selection, args=(info.pt.x, info.pt.y, hwnd)).start()
        except Exception as exc:  # noqa: BLE001
            LOG.debug("mouse hook failed: %s", exc)
        return user32.CallNextHookEx(None, code, wparam, lparam)

    def _check_selection(self, x: int, y: int, hwnd) -> None:
        if not self.fix_enabled or self.ui is None:
            return
        if self.bridge is not None and (self.bridge.active or self.bridge.busy):
            return
        if not self.fix_lock.acquire(blocking=False):
            return
        try:
            if user32.GetForegroundWindow() != hwnd:
                return
            selected, _ = copy_selection()
            if not selected or not selected.strip():
                return
            if len(selected) > 50_000:
                LOG.info("selection too long for fix (%d chars)", len(selected))
                return
            LOG.info("selection fix popup (%d chars)", len(selected))
            self.ui.show_button(x, y, lambda: self._begin_fix(selected, hwnd))
        except Exception as exc:  # noqa: BLE001
            LOG.debug("selection check failed: %s", exc)
        finally:
            self.fix_lock.release()

    def _begin_fix(self, text: str, hwnd) -> None:
        try:
            import text_correct

            model = self.fix_model or text_correct.default_model_dir()
            if not text_correct.model_ready(model):
                self.ui.show_info("Модель проверки текста не найдена. Укажите --text-model или разверните архив Hex целиком.")
                return
            LOG.info("fix requested (%d chars)", len(text))
            corrected = text_correct.correct_text(text, model)
            if not corrected.strip() or corrected.strip() == text.strip():
                LOG.info("fix: no changes")
                self.ui.show_info("Ошибок не найдено.")
                return
            LOG.info("fix ready (%d -> %d chars)", len(text), len(corrected))
            self.ui.show_confirm(text, corrected, lambda: self._apply_fix(hwnd, corrected))
        except Exception as exc:  # noqa: BLE001
            LOG.exception("fix failed: %s", exc)
            self.ui.show_info(f"Не удалось проверить текст: {exc}")

    def _apply_fix(self, hwnd, text: str) -> None:
        try:
            LOG.info("applying fix (%d chars)", len(text))
            user32.SetForegroundWindow(hwnd)
            time.sleep(0.08)
            paste_text(text)
        except Exception as exc:  # noqa: BLE001
            LOG.exception("apply fix failed: %s", exc)

    def _notify_data(self) -> NOTIFYICONDATAW:
        nid = NOTIFYICONDATAW()
        nid.cbSize = ctypes.sizeof(NOTIFYICONDATAW)
        nid.hWnd = self.hwnd
        nid.uID = 1
        nid.uFlags = NIF_MESSAGE | NIF_ICON | NIF_TIP
        nid.uCallbackMessage = WM_APP + 1
        nid.hIcon = self.icon
        nid.szTip = self.tip
        return nid

    def _notify(self, flag: int) -> None:
        nid = self._notify_data()
        if not shell32.Shell_NotifyIconW(flag, ctypes.byref(nid)):
            LOG.warning("Shell_NotifyIconW(%s) failed: %s", flag, ctypes.get_last_error())

    def update_tip(self, text: str) -> None:
        if text == self.tip:
            return
        self.tip = text
        if self.hwnd:
            nid = self._notify_data()
            shell32.Shell_NotifyIconW(NIM_MODIFY, ctypes.byref(nid))

    def poll(self) -> None:
        if self.bridge is None:
            endpoint = read_endpoint_once(self.endpoint_path)
            if endpoint is None:
                self.update_tip("Hex GigaAM v4 — запустите Docker (docker compose up -d)")
                if not self.logged_waiting:
                    LOG.info("waiting for container endpoint %s", self.endpoint_path)
                    self.logged_waiting = True
                return
            try:
                self._attach(endpoint)
            except Exception as exc:  # noqa: BLE001
                LOG.exception("could not start hotkey listener: %s", exc)
                self.update_tip(f"Hex GigaAM v4 — ошибка: {exc}")
                self.endpoint = endpoint
                return

    def _attach(self, endpoint: dict) -> None:
        self.endpoint = endpoint
        prepare_if_needed(endpoint)
        threading.Thread(target=lambda: _safe_prepare(endpoint), name="hex-prepare", daemon=True).start()
        self.bridge = HotkeyBridge(endpoint, self.args.hotkey, self.args.device, paste=not self.args.no_paste,
                                   backend=getattr(self.args, "backend", "auto"),
                                   rate=getattr(self.args, "audio_rate", None),
                                   channels=getattr(self.args, "audio_channels", None),
                                   allow_fallback=not getattr(self.args, "explicit_backend", False))

        def callback(code: int, wparam: int, lparam: int) -> int:
            if code >= 0:
                info = ctypes.cast(lparam, ctypes.POINTER(KBDLLHOOKSTRUCT)).contents
                if not (info.flags & LLKHF_INJECTED):
                    down = wparam in (WM_KEYDOWN, WM_SYSKEYDOWN)
                    if wparam in (WM_KEYDOWN, WM_KEYUP, WM_SYSKEYDOWN, WM_SYSKEYUP):
                        if self.bridge is not None and self.bridge.on_key(info.vkCode, down):
                            return 1
            return user32.CallNextHookEx(None, code, wparam, lparam)

        self.hook_proc = HOOKPROC(callback)
        self.hook = user32.SetWindowsHookExW(WH_KEYBOARD_LL, ctypes.cast(self.hook_proc, ctypes.c_void_p),
                                             self.instance, 0)
        if not self.hook:
            raise RuntimeError(f"SetWindowsHookExW failed: {ctypes.get_last_error()}")
        LOG.info("listening: hold %s to dictate (endpoint %s, model %s)", self.args.hotkey, endpoint["url"], endpoint["model"])
        tip_key = {"lalt": "левый Alt", "rctrl": "правый Ctrl"}.get(self.args.hotkey, self.args.hotkey)
        self.update_tip(f"Hex GigaAM v4 — удерживайте {tip_key}")

    def show_menu(self) -> None:
        menu = user32.CreatePopupMenu()
        if not menu:
            return
        try:
            user32.AppendMenuW(menu, 0, MENU_BROWSER, "Микрофон в браузере")
            user32.AppendMenuW(menu, 0, MENU_OPEN_LOG, "Открыть лог")
            user32.AppendMenuW(menu, 0x800, 0, None)  # MF_SEPARATOR
            user32.AppendMenuW(menu, 0, MENU_EXIT, "Выход")
            point = wintypes.POINT()
            user32.GetCursorPos(ctypes.byref(point))
            user32.SetForegroundWindow(self.hwnd)
            cmd = user32.TrackPopupMenu(menu, TPM_RETURNCMD | TPM_RIGHTBUTTON | TPM_NONOTIFY,
                                        point.x, point.y, 0, self.hwnd, None)
            user32.PostMessageW(self.hwnd, WM_NULL, 0, 0)
        finally:
            user32.DestroyMenu(menu)
        if cmd == MENU_BROWSER:
            try:
                open_browser_microphone()
            except Exception as exc:  # noqa: BLE001
                LOG.warning("could not open browser microphone page: %s", exc)
        elif cmd == MENU_OPEN_LOG:
            try:
                os.startfile(str(self.log_path))
            except Exception as exc:  # noqa: BLE001
                LOG.warning("could not open log: %s", exc)
        elif cmd == MENU_EXIT:
            LOG.info("exit from tray menu")
            user32.DestroyWindow(self.hwnd)

    def run(self) -> int:
        self.start()
        msg = wintypes.MSG()
        try:
            while user32.GetMessageW(ctypes.byref(msg), None, 0, 0) > 0:
                user32.TranslateMessage(ctypes.byref(msg))
                user32.DispatchMessageW(ctypes.byref(msg))
        finally:
            if self.hwnd:
                user32.KillTimer(self.hwnd, self.timer_id)
            if self.hook:
                user32.UnhookWindowsHookEx(self.hook)
                self.hook = None
            if self.mouse_hook:
                user32.UnhookWindowsHookEx(self.mouse_hook)
                self.mouse_hook = None
            if self.ui is not None:
                self.ui.hide_button()
            if self.hwnd:
                self._notify(NIM_DELETE)
        LOG.info("tray stopped")
        return 0


def run_daemon(args: argparse.Namespace) -> int:
    mutex = kernel32.CreateMutexW(None, False, "Local\\HexGigaamHotkey")
    if ctypes.get_last_error() == 183:  # ERROR_ALREADY_EXISTS
        LOG.info("another Hex hotkey process is already running")
        if sys.stderr is not None:
            print("Hex GigaAM v4 уже запущен: значок в трее.", flush=True)
        else:
            user32.MessageBoxW(None, "Hex GigaAM v4 уже запущен — значок в трее.", "Hex GigaAM v4", 0x40)
        return 0
    log_path = Path(args.log) if args.log else Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "hex-hotkey" / "hex-hotkey.log"
    app = TrayApp(args, log_path)
    try:
        return app.run()
    finally:
        if mutex:
            kernel32.CloseHandle(mutex)


def _safe_prepare(endpoint: dict) -> None:
    try:
        prepare_model(endpoint)
    except Exception as exc:  # noqa: BLE001
        LOG.warning("initial model prepare failed: %s", exc)


def run_wav(args: argparse.Namespace) -> int:
    endpoint = load_endpoint(Path(args.endpoint), timeout=args.wait)
    wav = Path(args.wav).read_bytes()
    try:
        text = transcribe(endpoint, wav)
    except Exception as exc:  # noqa: BLE001
        if "model-not-ready" in str(exc) or "HTTP 409" in str(exc) or "model" in str(exc).lower():
            prepare_model(endpoint)
            text = transcribe(endpoint, wav)
        else:
            raise
    LOG.info("transcript: %r", text)
    print(text)
    if not args.no_paste and text:
        paste_text(text)
    return 0


def run_check(args: argparse.Namespace) -> int:
    endpoint = load_endpoint(Path(args.endpoint), timeout=args.wait)
    _, health = _request(endpoint, "GET", "/health", timeout=10.0)
    print(json.dumps({"endpoint": endpoint["url"], "model": endpoint["model"], "health": json.loads(health)}, ensure_ascii=False))
    if args.prepare:
        prepare_model(endpoint)
        print("model ready")
    return 0


def run_list_devices() -> int:
    print(format_input_devices())
    return 0


def _peak(pcm: bytes) -> int:
    from array import array

    samples = array("h")
    samples.frombytes(pcm[: len(pcm) - (len(pcm) % 2)])
    return max((abs(v) for v in samples), default=0)


def run_microphone(args: argparse.Namespace) -> int:
    print("Input devices:")
    print(format_input_devices())
    recorder = Recorder(args.device, backend=args.backend, rate=getattr(args, "audio_rate", None),
                        channels=getattr(args, "audio_channels", None),
                        allow_fallback=not getattr(args, "explicit_backend", False))
    recorder.start()
    if not recorder.wait_ready(6.0):
        recorder.stop()
        print("microphone test failed: audio device did not open in time (check DION or another app using the microphone)")
        LOG.error("microphone test failed: open timeout")
        return 1
    time.sleep(1.2)
    pcm, error = recorder.stop()
    if error or not pcm:
        detail = error or "no audio data captured (if DION is running, close it or use browser capture)"
        print(f"microphone test failed: {detail}")
        LOG.error("microphone test failed: %s", detail)
        return 1
    peak = _peak(pcm)
    backend = recorder.used_backend or args.backend
    driver = "WASAPI (new)" if backend == "wasapi" else "WinMM (old)"
    print(f"microphone test OK: {len(pcm)} bytes, {recorder.rate} Hz {recorder.channels} ch, peak {peak}, "
          f"device={recorder.used_device}, backend={backend} [{driver}]")
    return 0


def run_configure_audio(args: argparse.Namespace) -> int:
    print("Input devices:")
    print(format_input_devices())
    print("Selecting audio backend and recording format...")
    # 1. WinMM quick check.
    winmm = Recorder(None, backend="winmm", allow_fallback=False)
    winmm.start()
    winmm.wait_ready(3.0)
    time.sleep(0.8)
    pcm, error = winmm.stop()
    attempts: list[str] = []
    if error is None and pcm:
        config = {"backend": "winmm", "device": winmm.used_device, "channels": winmm.channels,
                  "rate": winmm.rate, "driver": "WinMM (old)"}
        save_audio_config(config)
        print(f"Audio configured: backend=winmm [WinMM (old)], device={winmm.used_device}, "
              f"channels={winmm.channels}, rate={winmm.rate}, peak={_peak(pcm)}")
        print(f"Saved: {audio_config_path()}")
        LOG.info("audio configured: %s", config)
        return 0
    if error:
        attempts.append(f"WinMM: {error}")
        print(f"WinMM unavailable: {error}")
    # 2. WASAPI probe in the main thread (the same context as the standalone check).
    if error:
        winmm_error = error
    else:
        winmm_error = "WinMM returned no data"
    config_wasapi, raw, wasapi_attempts = probe_wasapi_main()
    attempts.extend(f"WASAPI(main): {line}" for line in wasapi_attempts)
    if config_wasapi is not None and raw:
        pcm16 = to_16k_mono(raw, int(config_wasapi["rate"]), int(config_wasapi["channels"]))
        save_audio_config(config_wasapi)
        print(f"Audio configured: backend=wasapi [WASAPI (new)], device={config_wasapi['device']}, "
              f"channels={config_wasapi['channels']}, rate={config_wasapi['rate']}, peak={_peak(pcm16)}")
        print(f"Saved: {audio_config_path()}")
        LOG.info("audio configured: %s", config_wasapi)
        return 0
    detail = f"WinMM: {winmm_error}; WASAPI: " + (wasapi_attempts[-1] if wasapi_attempts else "no working format")
    print(f"Audio configuration failed: {detail}")
    print("  If DION is running, exit DION completely and run install.cmd again.")
    print("  Direct capture is blocked; saving browser microphone backend.")
    browser_config = {"backend": "browser", "device": None, "channels": 1, "rate": 48000,
                      "driver": "Browser (getUserMedia)"}
    save_audio_config(browser_config)
    print("  Open http://127.0.0.1:47801/ in Edge or Chrome, allow the microphone and keep the tab open.")
    for line in attempts[-8:]:
        print(f"  {line}")
    LOG.error("audio configuration failed: %s", detail)
    diag_dir = Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "hex-hotkey"
    try:
        diag_dir.mkdir(parents=True, exist_ok=True)
        (diag_dir / "audio-diagnostics.txt").write_text(
            format_input_devices() + "\n\n" + detail + "\n\nAttempts:\n" + "\n".join(attempts) + "\n", encoding="utf-8")
        print(f"Diagnostics saved to {diag_dir / 'audio-diagnostics.txt'}")
    except Exception:  # noqa: BLE001
        pass
    return 1


def configure_logging(args: argparse.Namespace) -> None:
    log_path = Path(args.log) if args.log else Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "hex-hotkey" / "hex-hotkey.log"
    log_path.parent.mkdir(parents=True, exist_ok=True)
    handlers: list[logging.Handler] = [logging.FileHandler(log_path, encoding="utf-8")]
    if sys.stderr is not None:
        handlers.append(logging.StreamHandler())
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s", handlers=handlers)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--endpoint", default=os.environ.get("HEX_ENDPOINT_FILE", str(DEFAULT_ENDPOINT)))
    parser.add_argument("--hotkey", default=os.environ.get("HEX_HOTKEY", DEFAULT_HOTKEY),
                        help="hold-to-talk key or chord, e.g. rctrl, ctrl+alt+space, f9")
    parser.add_argument("--device", type=int, default=None,
                        help="audio input device index (see --list-devices; default: system microphone)")
    parser.add_argument("--channels", type=int, default=None, help=argparse.SUPPRESS)
    parser.add_argument("--rate", type=int, default=None, help=argparse.SUPPRESS)
    parser.add_argument("--backend", choices=["auto", "winmm", "wasapi", "browser"], default=os.environ.get("HEX_AUDIO_BACKEND"),
                        help="audio capture backend: auto falls back to WASAPI, browser uses the local page on 127.0.0.1")
    parser.add_argument("--no-paste", action="store_true", help="leave the transcript on the clipboard only")
    parser.add_argument("--wait", type=float, default=60.0, help="seconds to wait for the container endpoint")
    parser.add_argument("--log", default=None)
    parser.add_argument("--text-model", default=os.environ.get("HEX_TEXT_MODEL"),
                        help="folder with the local sage-fredt5 ONNX int8 text model")
    parser.add_argument("--no-fix", action="store_true", help="disable the selection Fix popup")
    parser.add_argument("--no-browser-open", action="store_true", help=argparse.SUPPRESS)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--wav", help="send an existing WAV file instead of listening")
    mode.add_argument("--check", action="store_true", help="check the container API and exit")
    mode.add_argument("--list-devices", action="store_true", help="list Windows audio input devices")
    mode.add_argument("--microphone", action="store_true", help="record a short microphone test and print the result")
    mode.add_argument("--configure-audio", action="store_true", help="probe audio devices and save audio-config.json")
    parser.add_argument("--wasapi-helper", action="store_true", help=argparse.SUPPRESS)
    parser.add_argument("--prepare", action="store_true", help="with --check, also prepare the model")
    args = parser.parse_args()
    if args.wasapi_helper:
        return run_wasapi_helper(args)
    args.explicit_backend = args.backend is not None
    args.audio_rate = None
    args.audio_channels = None
    args.audio_from_config = False
    if not args.explicit_backend:
        config = load_audio_config()
        if config:
            args.backend = config.get("backend", "auto")
            if args.device is None and config.get("device") is not None:
                try:
                    args.device = int(config["device"])
                except Exception:  # noqa: BLE001
                    pass
            args.audio_rate = config.get("rate")
            args.audio_channels = config.get("channels")
            args.audio_from_config = True
        else:
            args.backend = "auto"
    configure_logging(args)
    if args.audio_from_config:
        LOG.info("audio config: backend=%s device=%s channels=%s rate=%s", args.backend, args.device,
                 args.audio_channels, args.audio_rate)
    try:
        if args.configure_audio:
            return run_configure_audio(args)
        if args.list_devices:
            return run_list_devices()
        if args.microphone:
            return run_microphone(args)
        if args.check:
            return run_check(args)
        if args.wav:
            return run_wav(args)
        return run_daemon(args)
    except Exception as exc:  # noqa: BLE001
        LOG.exception("fatal: %s", exc)
        if sys.stderr is not None:
            print(f"hex-hotkey: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
