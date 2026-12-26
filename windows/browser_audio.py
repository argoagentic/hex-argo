"""Local HTTP microphone bridge: a browser page captures PCM via getUserMedia and POSTs it to 127.0.0.1."""

from __future__ import annotations

import http.server
import secrets
import socketserver
import threading
import time
import urllib.parse

PORT = 47801

HTML = r"""<!doctype html>
<html lang="ru">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Hex ArgoA microphone</title>
<style>
body { font-family: Segoe UI, Arial, sans-serif; background: #f4f4f5; color: #18181b; margin: 0; padding: 32px; }
main { max-width: 560px; margin: 0 auto; background: #fff; border: 1px solid #d4d4d8; border-radius: 12px; padding: 24px; }
button { font: inherit; padding: 10px 18px; border: 0; border-radius: 8px; background: #2563eb; color: #fff; cursor: pointer; }
p { line-height: 1.5; }
</style>
</head>
<body>
<main>
<h2>Hex ArgoA — микрофон через браузер</h2>
<p>Нажмите «Включить микрофон» и разрешите доступ. Окно можно свернуть, но вкладку не закрывайте: звук идёт только на этот компьютер.</p>
<p id="status">Микрофон ещё не включён.</p>
<button id="start">Включить микрофон</button>
</main>
<script>
const TOKEN = "__TOKEN__";
let started = false;
async function startMic() {
  const status = document.getElementById('status');
  if (started) return;
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true } });
    const ctx = new AudioContext();
    await ctx.resume();
    const rate = ctx.sampleRate;
    const source = ctx.createMediaStreamSource(stream);
    const proc = ctx.createScriptProcessor(4096, 1, 1);
    let busy = false;
    proc.onaudioprocess = (e) => {
      if (busy) return;
      const input = e.inputBuffer.getChannelData(0);
      const out = new Int16Array(input.length);
      for (let i = 0; i < input.length; i++) {
        const s = Math.max(-1, Math.min(1, input[i]));
        out[i] = s < 0 ? s * 0x8000 : s * 0x7fff;
      }
      busy = true;
      fetch('/audio?token=' + encodeURIComponent(TOKEN) + '&rate=' + rate, { method: 'POST', body: out.buffer })
        .catch(() => {}).finally(() => { busy = false; });
    };
    source.connect(proc);
    proc.connect(ctx.destination);
    started = true;
    status.textContent = 'Микрофон работает. Вкладку можно свернуть, не закрывайте её.';
    document.getElementById('start').disabled = true;
  } catch (err) {
    status.textContent = 'Ошибка микрофона: ' + err;
  }
}
document.getElementById('start').onclick = startMic;
window.addEventListener('load', () => { startMic(); });
</script>
</body>
</html>
"""


class Hub:
    def __init__(self) -> None:
        self.lock = threading.Lock()
        self.token = secrets.token_urlsafe(18)
        self.chunks: list[bytes] = []
        self.rate = 48000
        self.capturing = False
        self.last_chunk = 0.0

    def begin(self) -> None:
        with self.lock:
            self.chunks = []
            self.capturing = True
            self.last_chunk = 0.0

    def add(self, data: bytes, rate: int) -> None:
        with self.lock:
            if not self.capturing:
                return
            self.rate = max(8000, min(96000, rate))
            self.chunks.append(data)
            self.last_chunk = time.time()

    def end(self) -> tuple[bytes, int, float]:
        with self.lock:
            self.capturing = False
            return b"".join(self.chunks), self.rate, self.last_chunk

    def last_data(self) -> float:
        with self.lock:
            return self.last_chunk


class LocalServer(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = True


_servers: dict[int, tuple[LocalServer, Hub, threading.Thread]] = {}
_lock = threading.Lock()


def ensure_server(port: int = PORT) -> tuple[Hub, int]:
    with _lock:
        if port in _servers:
            server, hub, _thread = _servers[port]
            return hub, port
        hub = Hub()

        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self, fmt: str, *args) -> None:  # noqa: ANN001
                return

            def do_GET(self) -> None:  # noqa: N802
                parsed = urllib.parse.urlparse(self.path)
                if parsed.path in ("/", "/index.html"):
                    body = HTML.replace("__TOKEN__", hub.token).encode("utf-8")
                    self.send_response(200)
                    self.send_header("Content-Type", "text/html; charset=utf-8")
                    self.send_header("Cache-Control", "no-store")
                    self.send_header("Content-Length", str(len(body)))
                    self.end_headers()
                    self.wfile.write(body)
                    return
                if parsed.path == "/ping":
                    body = b"ok"
                    self.send_response(200)
                    self.send_header("Content-Length", "2")
                    self.end_headers()
                    self.wfile.write(body)
                    return
                self.send_error(404)

            def do_POST(self) -> None:  # noqa: N802
                parsed = urllib.parse.urlparse(self.path)
                if parsed.path != "/audio":
                    self.send_error(404)
                    return
                query = urllib.parse.parse_qs(parsed.query)
                if query.get("token", [""])[0] != hub.token:
                    self.send_error(403)
                    return
                try:
                    length = int(self.headers.get("Content-Length", "0"))
                    rate = int(query.get("rate", ["48000"])[0])
                except ValueError:
                    self.send_error(400)
                    return
                if length <= 0 or length > 1024 * 1024:
                    self.send_error(413)
                    return
                data = self.rfile.read(length)
                hub.add(data, rate)
                self.send_response(204)
                self.end_headers()

        server = LocalServer(("127.0.0.1", port), Handler)
        thread = threading.Thread(target=server.serve_forever, name=f"hex-browser-{port}", daemon=True)
        thread.start()
        _servers[port] = (server, hub, thread)
        return hub, port
