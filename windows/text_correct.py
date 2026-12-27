"""Local Russian spelling and punctuation correction for the Hex bridge.

Uses the MIT-licensed ai-forever/sage-fredt5-distilled-95m model exported to
ONNX int8. Only onnxruntime is needed at runtime; the BPE tokenizer is pure
Python so the bridge stays light when correction is not used.
"""

from __future__ import annotations

import json
import os
import re
import threading
from pathlib import Path

MODEL_SUBDIR = "int8"
TOKENIZER_SUBDIR = "tokenizer"


def default_model_dir() -> Path:
    here = Path(__file__).resolve().parent
    candidates = [
        here.parent / "model",
        Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "hex-hotkey" / "text-model",
        here / "model",
    ]
    for path in candidates:
        if (path / MODEL_SUBDIR / "encoder_model_int8.onnx").is_file() and (path / TOKENIZER_SUBDIR / "tokenizer.json").is_file():
            return path
    return candidates[0]


def model_ready(model_dir: Path | None = None) -> bool:
    base = model_dir or default_model_dir()
    for name in ("encoder_model_int8.onnx", "decoder_model_int8.onnx", "decoder_with_past_model_int8.onnx"):
        if not (base / MODEL_SUBDIR / name).is_file():
            return False
    return (base / TOKENIZER_SUBDIR / "tokenizer.json").is_file() and (base / TOKENIZER_SUBDIR / "vocab.json").is_file()


def _bytes_to_unicode() -> dict[int, str]:
    bs = list(range(ord("!"), ord("~") + 1)) + list(range(ord("¡"), ord("¬") + 1)) + list(range(ord("®"), ord("ÿ") + 1))
    cs = bs[:]
    n = 0
    for b in range(256):
        if b not in bs:
            bs.append(b)
            cs.append(256 + n)
            n += 1
    return dict(zip(bs, [chr(c) for c in cs]))


class SageTokenizer:
    def __init__(self, folder: Path):
        data = json.loads((folder / "tokenizer.json").read_text(encoding="utf-8"))
        self.vocab = data["model"]["vocab"]
        self.inv = {v: k for k, v in self.vocab.items()}
        added = {a["content"]: a["id"] for a in data["added_tokens"]}
        self.lm_id = added.get("<LM>", 50357)
        self.pad_id = self.vocab.get("<pad>", 0)
        self.eos_id = self.vocab.get("</s>", 2)
        self.unk_id = self.vocab.get("<unk>", 3)
        self.merges: dict[tuple[str, str], int] = {}
        for i, merge in enumerate(data["model"]["merges"]):
            if isinstance(merge, str):
                left, right = merge.split(" ", 1)
            else:
                left, right = merge
            self.merges[(left, right)] = i
        self.byte_encoder = _bytes_to_unicode()
        self.byte_decoder = {v: k for k, v in self.byte_encoder.items()}
        self.pat = re.compile(r"""'s|'t|'re|'ve|'m|'ll|'d| ?[^\W\d_]+| ?\d+| ?[^\s\w]+|\s+(?!\S)|\s+""")

    def _bpe(self, token: str) -> list[str]:
        word = list(token)
        if len(word) <= 1:
            return word
        while True:
            best = None
            best_rank = None
            for i in range(len(word) - 1):
                pair = (word[i], word[i + 1])
                rank = self.merges.get(pair)
                if rank is not None and (best_rank is None or rank < best_rank):
                    best, best_rank = pair, rank
            if best is None:
                break
            left, right = best
            merged = []
            i = 0
            while i < len(word):
                if i < len(word) - 1 and word[i] == left and word[i + 1] == right:
                    merged.append(left + right)
                    i += 2
                else:
                    merged.append(word[i])
                    i += 1
            word = merged
            if len(word) == 1:
                break
        return word

    def encode(self, text: str) -> list[int]:
        ids = [self.lm_id]
        for match in self.pat.findall(text):
            encoded = "".join(self.byte_encoder[b] for b in match.encode("utf-8"))
            for piece in self._bpe(encoded):
                ids.append(self.vocab.get(piece, self.unk_id))
        return ids

    def decode(self, ids: list[int]) -> str:
        text = "".join(self.inv.get(i, "") for i in ids if i not in (self.pad_id, self.eos_id))
        data = bytearray()
        for ch in text:
            value = self.byte_decoder.get(ch)
            if value is not None:
                data.append(value)
        return data.decode("utf-8", "replace")


class TextCorrector:
    def __init__(self, model_dir: Path):
        self.model_dir = Path(model_dir)
        self._lock = threading.Lock()
        self._tokenizer: SageTokenizer | None = None
        self._enc = None
        self._dec0 = None
        self._dec1 = None

    def _load(self) -> None:
        if self._enc is not None:
            return
        import numpy as np  # noqa: F401
        import onnxruntime as ort

        self._tokenizer = SageTokenizer(self.model_dir / TOKENIZER_SUBDIR)
        options = ort.SessionOptions()
        options.intra_op_num_threads = max(1, min(4, os.cpu_count() or 1))
        options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
        folder = self.model_dir / MODEL_SUBDIR
        providers = ["CPUExecutionProvider"]
        self._enc = ort.InferenceSession(str(folder / "encoder_model_int8.onnx"), options, providers=providers)
        self._dec0 = ort.InferenceSession(str(folder / "decoder_model_int8.onnx"), options, providers=providers)
        self._dec1 = ort.InferenceSession(str(folder / "decoder_with_past_model_int8.onnx"), options, providers=providers)

    def _run_chunk(self, text: str) -> str:
        import numpy as np

        tok = self._tokenizer
        assert tok is not None
        input_ids = np.array([tok.encode(text)], dtype=np.int64)
        if input_ids.shape[1] > 480:
            input_ids = input_ids[:, :480]
        attention = np.ones_like(input_ids)
        hidden = self._enc.run(None, {"input_ids": input_ids, "attention_mask": attention})[0]
        dec_input = np.array([[tok.pad_id]], dtype=np.int64)
        out_ids: list[int] = []
        max_new = max(8, int(input_ids.shape[1] * 1.5) + 4)
        past = None
        for step in range(max_new):
            feed = {"encoder_attention_mask": attention, "input_ids": dec_input, "encoder_hidden_states": hidden}
            if past is None:
                outputs = self._dec0.run(None, feed)
            else:
                feed.update(past)
                outputs = self._dec1.run(None, feed)
            logits = outputs[0][0, -1]
            nxt = int(np.argmax(logits))
            if nxt == tok.eos_id:
                break
            out_ids.append(nxt)
            if step == 0:
                past = {o.name.replace("present.", "past_key_values."): v for o, v in zip(self._dec0.get_outputs()[1:], outputs[1:])}
            else:
                for o, v in zip(self._dec1.get_outputs()[1:], outputs[1:]):
                    past[o.name.replace("present.", "past_key_values.")] = v
            dec_input = np.array([[nxt]], dtype=np.int64)
        return tok.decode(out_ids)

    @staticmethod
    def _chunk_line(line: str, limit: int = 700) -> list[str]:
        if len(line) <= limit:
            return [line]
        pieces = re.split(r"(?<=[.!?…])\s+", line)
        chunks: list[str] = []
        current = ""
        for piece in pieces:
            words = piece.split(" ") if len(piece) > limit else [piece]
            for word in words:
                while len(word) > limit:
                    if current:
                        chunks.append(current)
                        current = ""
                    chunks.append(word[:limit])
                    word = word[limit:]
                if not current:
                    current = word
                elif len(current) + 1 + len(word) <= limit:
                    current += " " + word
                else:
                    chunks.append(current)
                    current = word
        if current:
            chunks.append(current)
        return chunks

    def correct(self, text: str) -> str:
        if not text or not text.strip():
            return text
        with self._lock:
            self._load()
            core = text.strip()
            leading = text[: len(text) - len(text.lstrip())]
            trailing = text[len(text.rstrip()):]
            parts: list[str] = []
            for line in core.splitlines():
                stripped = line.strip()
                if not stripped:
                    parts.append("")
                    continue
                for chunk in self._chunk_line(stripped):
                    parts.append(self._run_chunk(chunk))
            result = "\n".join(parts)
            return leading + result.strip() + trailing


_CORRECTOR: TextCorrector | None = None
_CORRECTOR_LOCK = threading.Lock()

_RU_LEADING = ["важно отметить", "стоит подчеркнуть", "необходимо понимать", "важно понимать",
               "в заключение", "подводя итог", "в целом", "таким образом",
               "в современном быстро меняющемся мире"]
_RU_WORDS = {
    "важно отметить": "", "стоит подчеркнуть": "", "необходимо понимать": "", "важно понимать": "",
    "в современном быстро меняющемся мире": "", "давайте рассмотрим": "рассмотрим",
    "давайте погрузимся": "перейдём к делу", "в заключение": "", "подводя итог": "",
    "играет ключевую роль": "важен", "играют ключевую роль": "важны",
    "ключевой": "главный", "ключевая": "главная", "ключевое": "главное", "ключевые": "главные",
    "поворотный": "важный", "бесшовный": "плавный", "бесшовная": "плавная",
    "бесшовное": "плавное", "бесшовные": "плавные", "многоаспектный": "сложный",
    "раскрыть потенциал": "развить", "синергия": "совместная работа",
    "является свидетельством": "показывает",
}


def human_text(original: str, generated: str) -> str:
    """Keep corrected text close to the person's voice: no introduced em dashes or AI clichés."""
    if not generated.strip():
        return generated
    text = generated
    original_dashes = original.count("—") + original.count("–")
    if text.count("—") + text.count("–") > original_dashes:
        if original_dashes == 0:
            text = re.sub(r"\s*[—–]+\s*", ", ", text)
        else:
            left = original_dashes

            def keep_dash(match: re.Match[str]) -> str:
                nonlocal left
                if left > 0:
                    left -= 1
                    return match.group(0)
                return ","

            text = re.sub(r"[—–]", keep_dash, text)
    lower_original = original.lower()
    for phrase in _RU_LEADING:
        if phrase in lower_original:
            continue
        text = re.sub(r"(?iu)(^|(?<=[.!?]\s)|(?<=\n))\s*(?:" + re.escape(phrase) + r")(?:\s*[,:;—–-]\s*|\s+)", r"\1", text)
    for old, new in _RU_WORDS.items():
        if old in lower_original:
            continue
        def replace(match: re.Match[str], replacement: str = new) -> str:
            source = match.group(0)
            if not replacement:
                return ""
            if source[:1].isupper():
                replacement = replacement[:1].upper() + replacement[1:]
            return replacement
        text = re.sub(r"(?iu)(?<![\w])" + re.escape(old) + r"(?![\w])", replace, text)
    text = re.sub(r"[ \t]+([,.;:!?])", r"\1", text)
    text = re.sub(r",\s*([.!?;:])", r"\1", text)
    text = re.sub(r"\s{2,}", " ", text)
    return "\n".join(line.strip() for line in text.splitlines()).strip()


def correct_text(text: str, model_dir: Path | None = None) -> str:
    """Return text with Russian spelling, punctuation and case corrected."""
    global _CORRECTOR
    base = Path(model_dir) if model_dir else default_model_dir()
    with _CORRECTOR_LOCK:
        if _CORRECTOR is None or _CORRECTOR.model_dir != base:
            _CORRECTOR = TextCorrector(base)
        corrector = _CORRECTOR
    return human_text(text, corrector.correct(text))
