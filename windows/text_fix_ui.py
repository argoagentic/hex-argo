"""Tk popup and confirmation dialog for Fix selection on Windows."""

from __future__ import annotations

import queue
import threading


class FixUI:
    def __init__(self) -> None:
        self._queue: queue.Queue = queue.Queue()
        self._button = None
        self._after_id = None
        self._thread = threading.Thread(target=self._loop, name="hex-fix-ui", daemon=True)
        self._thread.start()

    def _loop(self) -> None:
        import tkinter as tk

        self._tk = tk.Tk()
        self._tk.withdraw()
        self._tk.after(40, self._poll)
        self._tk.mainloop()

    def _poll(self) -> None:
        try:
            while True:
                kind, payload = self._queue.get_nowait()
                if kind == "button":
                    self._show_button(*payload)
                elif kind == "confirm":
                    self._show_confirm(*payload)
                elif kind == "info":
                    self._show_info(*payload)
                elif kind == "hide":
                    self._hide_button()
        except queue.Empty:
            pass
        try:
            self._tk.after(40, self._poll)
        except Exception:  # noqa: BLE001
            pass

    def show_button(self, x: int, y: int, on_click) -> None:
        self._queue.put(("button", (x, y, on_click)))

    def hide_button(self) -> None:
        self._queue.put(("hide", None))

    def show_confirm(self, original: str, corrected: str, on_apply, on_cancel=None) -> None:
        self._queue.put(("confirm", (original, corrected, on_apply, on_cancel)))

    def show_info(self, message: str) -> None:
        self._queue.put(("info", message))

    def _hide_button(self) -> None:
        if self._after_id is not None:
            try:
                self._tk.after_cancel(self._after_id)
            except Exception:  # noqa: BLE001
                pass
            self._after_id = None
        if self._button is not None:
            try:
                self._button.destroy()
            except Exception:  # noqa: BLE001
                pass
            self._button = None

    def _show_button(self, x: int, y: int, on_click) -> None:
        import tkinter as tk

        self._hide_button()
        top = tk.Toplevel(self._tk)
        top.overrideredirect(True)
        top.attributes("-topmost", True)
        top.configure(bg="#2b3038")
        btn = tk.Button(
            top, text="Исправить", font=("Segoe UI", 10), bg="#2b3038", fg="#ffffff",
            activebackground="#3a414d", activeforeground="#ffffff", relief="flat", bd=0,
            padx=12, pady=6, cursor="hand2",
        )
        btn.pack(padx=2, pady=2)

        def clicked() -> None:
            self._hide_button()
            threading.Thread(target=on_click, name="hex-fix-run", daemon=True).start()

        btn.configure(command=clicked)
        self._button = top
        sw = top.winfo_screenwidth()
        sh = top.winfo_screenheight()
        top.update_idletasks()
        w = max(96, top.winfo_reqwidth())
        h = max(32, top.winfo_reqheight())
        px = min(max(4, x + 14), sw - w - 4)
        py = min(max(4, y + 14), sh - h - 4)
        top.geometry(f"+{px}+{py}")
        self._after_id = self._tk.after(9000, self._hide_button)

    def _show_confirm(self, original: str, corrected: str, on_apply, on_cancel) -> None:
        import tkinter as tk

        self._hide_button()
        top = tk.Toplevel(self._tk)
        top.title("Hex — Исправить текст")
        top.attributes("-topmost", True)
        top.configure(bg="#f4f4f5")
        top.geometry("640x440")
        sw = top.winfo_screenwidth()
        sh = top.winfo_screenheight()
        top.geometry(f"640x440+{max(0, (sw - 640) // 2)}+{max(0, (sh - 440) // 2)}")

        def label(text: str) -> None:
            tk.Label(top, text=text, font=("Segoe UI", 9, "bold"), bg="#f4f4f5", fg="#18181b", anchor="w").pack(
                fill="x", padx=14, pady=(10, 2))

        def viewer(text: str, height: int) -> None:
            frame = tk.Frame(top, bg="#ffffff", highlightbackground="#d4d4d8", highlightthickness=1)
            frame.pack(fill="both", expand=True, padx=14, pady=(0, 8))
            scroll = tk.Scrollbar(frame)
            scroll.pack(side="right", fill="y")
            box = tk.Text(frame, wrap="word", font=("Segoe UI", 10), bg="#ffffff", fg="#18181b", relief="flat",
                          height=height, padx=8, pady=6, yscrollcommand=scroll.set)
            scroll.configure(command=box.yview)
            box.insert("1.0", text)
            box.configure(state="disabled")
            box.pack(side="left", fill="both", expand=True)

        label("Исходный текст")
        viewer(original, 4)
        label("Исправленный текст")
        viewer(corrected, 4)
        row = tk.Frame(top, bg="#f4f4f5")
        row.pack(fill="x", padx=14, pady=(0, 12))

        def apply() -> None:
            top.destroy()
            if on_apply:
                threading.Thread(target=on_apply, name="hex-fix-apply", daemon=True).start()

        def cancel() -> None:
            top.destroy()
            if on_cancel:
                on_cancel()

        tk.Button(row, text="Отмена", font=("Segoe UI", 10), bg="#e4e4e7", fg="#18181b", relief="flat",
                  padx=14, pady=6, command=cancel).pack(side="right", padx=(8, 0))
        tk.Button(row, text="Применить", font=("Segoe UI", 10), bg="#2563eb", fg="#ffffff", relief="flat",
                  padx=14, pady=6, command=apply).pack(side="right")
        top.protocol("WM_DELETE_WINDOW", cancel)
        top.focus_force()

    def _show_info(self, message: str) -> None:
        import tkinter as tk

        self._hide_button()
        top = tk.Toplevel(self._tk)
        top.title("Hex — Исправить текст")
        top.attributes("-topmost", True)
        top.configure(bg="#f4f4f5")
        top.geometry("380x150")
        sw = top.winfo_screenwidth()
        sh = top.winfo_screenheight()
        top.geometry(f"380x150+{max(0, (sw - 380) // 2)}+{max(0, (sh - 150) // 2)}")
        tk.Label(top, text=message, font=("Segoe UI", 10), bg="#f4f4f5", fg="#18181b", wraplength=340,
                 justify="left").pack(fill="both", expand=True, padx=14, pady=(16, 4))
        tk.Button(top, text="Закрыть", font=("Segoe UI", 10), bg="#e4e4e7", fg="#18181b", relief="flat",
                  padx=14, pady=6, command=top.destroy).pack(anchor="e", padx=14, pady=(0, 12))
        top.focus_force()
