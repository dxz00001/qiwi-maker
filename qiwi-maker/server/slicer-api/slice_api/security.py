"""Bearer token storage, QIWI pairing codes and log redaction.

- The long-lived bearer token is generated on first run and stored in a file
  with permission 0600. Comparison is always constant-time (hmac.compare_digest).
- The QR payload printed by ``python -m slice_api pair`` carries a SHORT-LIVED,
  SINGLE-USE pairing token (prefix ``qp_``), never the long-lived one
  (Plano §38.2: "sem credenciais de longo prazo no QR"). The app exchanges it at
  ``POST /v1/pairing/exchange`` for the long-lived token.
- ``pair`` also prints a SHORT typeable code (8 characters from an alphabet
  without ambiguous letters, shown as ``ABCD-EFGH``; 10 min; single use). The QR
  token and the short code of the same ``pair`` run form one group: using either
  one burns both.
- This QR is QIWI's own format. It is NOT the QIDI pairing QR and has nothing to
  do with the printer.
"""

from __future__ import annotations

import hashlib
import hmac
import json
import logging
import os
import re
import secrets
import stat
import threading
import time
from pathlib import Path

log = logging.getLogger("slice_api.security")

TOKEN_PREFIX = "qs_"
PAIRING_PREFIX = "qp_"
MAX_PAIRING_TTL_S = 3600
# Sem 0/O, 1/I/L e U (evita confusão e palavras): 30 símbolos ^ 8 ≈ 6,6·10^11 (≈ 2^39).
SHORT_CODE_ALPHABET = "ABCDEFGHJKMNPQRSTVWXYZ23456789"
SHORT_CODE_LENGTH = 8
MAX_FAILURES_PER_MINUTE = 10

_TOKEN_RE = re.compile(r"\b(qs|qp)_[A-Za-z0-9_\-]{8,}")
_BEARER_RE = re.compile(r"(?i)(bearer\s+)[^\s\"',]+")


def redact(text: str) -> str:
    """Remove anything that looks like a QIWI token or a bearer credential."""
    text = _TOKEN_RE.sub(lambda m: m.group(1) + "_***", text)
    return _BEARER_RE.sub(lambda m: m.group(1) + "***", text)


class RedactingFilter(logging.Filter):
    """Logging filter that scrubs tokens from every record before it is emitted."""

    def filter(self, record: logging.LogRecord) -> bool:  # noqa: A003 - logging API
        try:
            message = record.getMessage()
        except Exception:  # pragma: no cover - malformed record
            return True
        cleaned = redact(message)
        if cleaned != message:
            record.msg = cleaned
            record.args = None
        return True


def install_log_redaction() -> None:
    redactor = RedactingFilter()
    for name in ("", "uvicorn", "uvicorn.error", "uvicorn.access", "slice_api"):
        logger = logging.getLogger(name)
        logger.addFilter(redactor)
        for handler in logger.handlers:
            handler.addFilter(redactor)


def _write_private(path: Path, content: str) -> None:
    """Atomically write ``content`` to ``path`` with mode 0600."""
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(f".{path.name}.{secrets.token_hex(4)}.tmp")
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as fh:
            fh.write(content)
            fh.flush()
            os.fsync(fh.fileno())
        os.chmod(tmp, 0o600)
        os.replace(tmp, path)
    except BaseException:
        try:
            tmp.unlink()
        except FileNotFoundError:
            pass
        raise


def _ensure_private_mode(path: Path) -> None:
    mode = stat.S_IMODE(path.stat().st_mode)
    if os.name == "posix" and mode & 0o077:
        log.warning("token file had permissive mode %o; fixing to 0600", mode)
        os.chmod(path, 0o600)


def new_token() -> str:
    return TOKEN_PREFIX + secrets.token_urlsafe(32)


class TokenStore:
    """Long-lived bearer token kept in a 0600 file; reloaded when the file changes."""

    def __init__(self, path: Path) -> None:
        self.path = path
        self._lock = threading.Lock()
        self._cached: str | None = None
        self._mtime: float | None = None

    def ensure(self) -> tuple[str, bool]:
        """Return ``(token, created)``; create the token file on first run."""
        with self._lock:
            if self.path.exists():
                return self._load_locked(), False
            token = new_token()
            _write_private(self.path, token + "\n")
            self._cached, self._mtime = token, self.path.stat().st_mtime
            return token, True

    def rotate(self) -> str:
        with self._lock:
            token = new_token()
            _write_private(self.path, token + "\n")
            self._cached, self._mtime = token, self.path.stat().st_mtime
            return token

    def _load_locked(self) -> str:
        _ensure_private_mode(self.path)
        mtime = self.path.stat().st_mtime
        if self._cached is not None and self._mtime == mtime:
            return self._cached
        token = self.path.read_text(encoding="utf-8").strip()
        if not token.startswith(TOKEN_PREFIX) or len(token) < 32:
            raise RuntimeError(f"invalid token file: {self.path}")
        self._cached, self._mtime = token, mtime
        return token

    def current(self) -> str:
        with self._lock:
            return self._load_locked()

    def verify(self, presented: str | None) -> bool:
        if not presented:
            return False
        try:
            expected = self.current()
        except (OSError, RuntimeError):
            log.error("token file unavailable; rejecting request")
            return False
        return hmac.compare_digest(presented.encode("utf-8"), expected.encode("utf-8"))


def _hash_code(code: str) -> str:
    return hashlib.sha256(code.encode("utf-8")).hexdigest()


def normalize_short_code(text: str | None) -> str | None:
    """``"abcd-efgh"`` / ``"ABCD EFGH"`` -> ``"ABCDEFGH"``; None se não tiver o formato."""
    if not text:
        return None
    cleaned = "".join(ch for ch in text.upper() if ch not in " -_\t")
    if len(cleaned) != SHORT_CODE_LENGTH or any(ch not in SHORT_CODE_ALPHABET for ch in cleaned):
        return None
    return cleaned


def format_short_code(code: str) -> str:
    half = SHORT_CODE_LENGTH // 2
    return f"{code[:half]}-{code[half:]}"


def _short_key(code: str) -> str:
    return "short:" + code


class PairingStore:
    """Single-use, short-lived pairing secrets (QR token and/or short code). Only SHA-256 on disk.

    File format: ``{sha256: {"exp": <epoch>, "group": "<id>"}}`` (older ``{sha256: exp}`` is read too).
    """

    def __init__(self, path: Path) -> None:
        self.path = path
        self._lock = threading.Lock()
        self._failures: list[float] = []

    def _read(self) -> dict[str, dict]:
        try:
            data = json.loads(self.path.read_text(encoding="utf-8"))
        except (FileNotFoundError, json.JSONDecodeError):
            return {}
        if not isinstance(data, dict):
            return {}
        entries: dict[str, dict] = {}
        for key, value in data.items():
            if isinstance(value, (int, float)):
                entries[str(key)] = {"exp": float(value), "group": str(key)}
            elif isinstance(value, dict) and isinstance(value.get("exp"), (int, float)):
                entries[str(key)] = {"exp": float(value["exp"]), "group": str(value.get("group") or key)}
        return entries

    def _write(self, entries: dict[str, dict]) -> None:
        _write_private(self.path, json.dumps(entries, sort_keys=True))

    def _add(self, secret_key: str, ttl_s: int, group: str) -> int:
        expires_at = int(time.time()) + ttl_s
        with self._lock:
            now = time.time()
            entries = {h: e for h, e in self._read().items() if e["exp"] > now}
            entries[_hash_code(secret_key)] = {"exp": float(expires_at), "group": group}
            self._write(entries)
        return expires_at

    def create(self, ttl_s: int, group: str | None = None) -> tuple[str, int]:
        """QR token ``qp_…`` (30..3600 s)."""
        ttl_s = max(30, min(int(ttl_s), MAX_PAIRING_TTL_S))
        code = PAIRING_PREFIX + secrets.token_urlsafe(24)
        return code, self._add(code, ttl_s, group or secrets.token_hex(8))

    def create_short(self, ttl_s: int, group: str | None = None) -> tuple[str, int]:
        """Código curto digitável (8 caracteres, exibido como ``ABCD-EFGH``)."""
        ttl_s = max(60, min(int(ttl_s), MAX_PAIRING_TTL_S))
        code = "".join(secrets.choice(SHORT_CODE_ALPHABET) for _ in range(SHORT_CODE_LENGTH))
        return code, self._add(_short_key(code), ttl_s, group or secrets.token_hex(8))

    def create_pair(self, qr_ttl_s: int, code_ttl_s: int) -> tuple[str, int, str, int]:
        """QR token + código curto do mesmo pareamento (usar um queima o outro)."""
        group = secrets.token_hex(8)
        token, token_exp = self.create(qr_ttl_s, group)
        code, code_exp = self.create_short(code_ttl_s, group)
        return token, token_exp, code, code_exp

    def consume(self, code: str | None) -> bool:
        """Validate and burn a pairing token or short code (and its group). Brute force is throttled."""
        now = time.time()
        with self._lock:
            self._failures = [t for t in self._failures if now - t < 60]
            if len(self._failures) >= MAX_FAILURES_PER_MINUTE:
                return False
            secret_key: str | None = None
            if code and code.startswith(PAIRING_PREFIX):
                secret_key = code
            elif (short := normalize_short_code(code)) is not None:
                secret_key = _short_key(short)
            if secret_key is None:
                self._failures.append(now)
                return False
            entries = {h: e for h, e in self._read().items() if e["exp"] > now}
            presented = _hash_code(secret_key)
            match = None
            for stored in entries:
                if hmac.compare_digest(stored, presented):
                    match = stored
            if match is None:
                self._failures.append(now)
                self._write(entries)
                return False
            group = entries[match]["group"]
            entries = {h: e for h, e in entries.items() if e["group"] != group}
            self._write(entries)
            return True


def pairing_payload(url: str, pairing_token: str, expires_at: int) -> dict[str, object]:
    """QIWI QR payload. NOT the QIDI QR; never contains the long-lived token."""
    return {"v": 1, "type": "qiwi-slicer", "url": url, "token": pairing_token, "exp": expires_at}
