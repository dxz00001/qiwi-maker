#!/usr/bin/env python3
"""Moonraker FALSO para desenvolvimento do QIWI Maker (sem impressora real).

Respostas no formato documentado em docs/integration/moonraker-api-reference.md.
NÃO é evidência de hardware. Comandos de impressão são apenas registrados no console.

Uso: python3 scripts/fake_moonraker.py [--port 7125] [--state standby|printing|paused|complete|error]
           [--max-upload-mb 1024] [--disk-free-mb 4096]
No emulador Android, a máquina host é 10.0.2.2.

Envio (/server/files/upload) imita o Moonraker da QIDI (Tornado, fork V1.1.x):
- confere o checksum SHA-256 (422 se não bater) e registra print/checksum/nome em /fake/uploads;
- recusa nome inválido (vazio, com "/", "..", caractere de controle ou extensão fora de .gcode/.3mf...) com 400;
- 413 se o corpo passar de --max-upload-mb; 500 "Unable to save file" se não couber em --disk-free-mb;
- 403 "File is loaded, upload not permitted" se o nome for o do arquivo em impressão (estado printing/paused);
- erros no formato da QIDI: message = frase padrão do HTTP, motivo real no traceback.

Início (POST /printer/print/start?filename=&plateindex=&with_check=), como o fork Q2-MR:
- 404 se o arquivo não foi enviado (nem é fake_cubo.gcode); 400 "SD busy" se já imprime ou tem início pendente;
- aceitando, registra em /fake/last_start ({filename, plateindex, with_check, ts, count}) e, depois de
  `start_delay` s, passa a "printing" com print_stats.filename = arquivo e progresso que sobe;
- /fake/config?start_fail=disk (500 "Insufficient disk space"), start_fail=m4050 (imprime 1 s e falha com
  "M4050 execution failed"), start_delay=2, start_response_delay=5 (demora a RESPONDER: teste de timeout),
  hide_uploaded=1 (o arquivo enviado NÃO aparece em /server/files/list);
- POST /fake/reset_start limpa último início/contador e volta a "standby".

Miniaturas (como o metadata.py do Moonraker): se o G-code enviado tem blocos `; thumbnail begin <L>x<A> <n>` +
base64 + `; thumbnail end` nos primeiros 1 MiB (o tamanho declarado tem de bater com o base64), o fake guarda os PNG,
/server/files/metadata?filename= devolve `thumbnails: [{width, height, size, relative_path: ".thumbs/<nome>-<L>x<A>.png"}]`
e /server/files/gcodes/.thumbs/<arquivo>.png serve o PNG. (O fake NÃO gera o 32x32 que o Moonraker real cria a partir
do maior; arquivos sem bloco ficam sem `thumbnails`.) Arquivos que o fake não conhece mantêm a miniatura fictícia 1x1.
Configuração em tempo de execução: /fake/config?max_upload_mb=&disk_free_mb=&corrupt=1&reject_names=1 e
/fake/state?state=printing&filename=x.gcode. NADA é impresso: print=true é recusado com 400.
"""
import argparse
import base64
import hashlib
import json
import os
import re
import time
from urllib.parse import unquote
from email.parser import BytesParser
from email.policy import HTTP
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

STATE = {"print": "standby", "klippy": "ready", "t0": time.time(), "filename": "fake_cubo.gcode",
         "targets": {"extruder": 0.0, "heater_bed": 0.0, "chamber": 0.0}, "gcode": [], "light": 0.0,
         "uploads": [], "max_upload": 1024 * 1024 * 1024, "disk_free": 4096 * 1024 * 1024, "corrupt": False,
         "reject_names": False, "files": {}, "hide_uploaded": False, "start_fail": None, "start_delay": 0.0,
         "start_response_delay": 0.0, "last_start": None, "start_count": 0, "start_at": None, "start_file": None,
         "print_started": None, "err_at": None, "thumb_png": {},
         "message": ""}
VALID_EXTS = (".gcode", ".g", ".gco", ".ufp", ".nc", ".3mf")
REASONS = {400: "Bad Request", 403: "Forbidden", 404: "Not Found", 409: "Conflict", 503: "Service Unavailable", 413: "Request Entity Too Large", 422: "Unprocessable Entity",
           500: "Internal Server Error"}


def qidi_error(code, detail):
    """Corpo de erro como o Moonraker da QIDI devolve (Tornado HTTPError)."""
    reason = REASONS.get(code, "Error")
    tb = ("Traceback (most recent call last):\n  File \"moonraker/components/application.py\", line 1, in post\n"
          f"tornado.web.HTTPError: HTTP {code}: {reason} ({detail})\n")
    return {"error": {"code": code, "message": reason, "traceback": tb}}


def valid_upload_name(name):
    if not name or name != name.strip() or len(name) > 255:
        return False
    if "/" in name or "\\" in name or ".." in name or name.startswith("."):
        return False
    if any(ord(c) < 32 for c in name):
        return False
    return name.lower().endswith(VALID_EXTS)


def parse_multipart(content_type, body):
    msg = BytesParser(policy=HTTP).parsebytes(b"Content-Type: " + content_type.encode() + b"\r\n\r\n" + body)
    fields, file_name, file_bytes = {}, None, None
    for part in msg.iter_parts():
        name = part.get_param("name", header="content-disposition")
        data = part.get_payload(decode=True) or b""
        if name == "file":
            file_name = part.get_param("filename", header="content-disposition")
            file_bytes = data
        elif name:
            fields[name] = data.decode("utf-8", "replace")
    return fields, file_name, file_bytes

# PNG 1x1 (miniatura falsa do metadata)
THUMB_PNG = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")


def tick():
    """Aplica início pendente (atraso configurável) e falha simulada do M4050."""
    now = time.time()
    if STATE["start_at"] is not None and now >= STATE["start_at"]:
        STATE["print"] = "printing"
        STATE["filename"] = STATE["start_file"]
        STATE["print_started"] = STATE["start_at"]
        STATE["start_at"] = None
        STATE["message"] = ""
        if STATE["start_fail"] == "m4050":
            STATE["err_at"] = now + 1.0
    if STATE["err_at"] is not None and now >= STATE["err_at"]:
        STATE["print"] = "error"
        STATE["message"] = "M4050 execution failed: Filament not detected (FAKE)"
        STATE["err_at"] = None
        STATE["print_started"] = None


THUMB_BLOCK = re.compile(r"; thumbnail begin[;/\+=\w\s]+?; thumbnail end")


def parse_thumbnails(name, data):
    """Mesma regra do BaseSlicer.parse_thumbnails do Moonraker (QIDI Q2-MR): só blocos íntegros viram miniatura."""
    head = data[:1024 * 1024].decode("latin-1")
    stem = os.path.splitext(os.path.basename(name))[0]
    out = []
    for match in THUMB_BLOCK.findall(head):
        lines = re.split(r"\r?\n", match.replace("; ", ""))
        info = [int(x) for x in re.findall(r"\d+", lines[0])]
        payload = "".join(lines[1:-1])
        if len(info) != 3 or len(payload) != info[2]:
            continue
        try:
            png = base64.b64decode(payload.encode(), validate=True)
        except Exception:  # noqa: BLE001 — base64 inválido = bloco ignorado, como no Moonraker
            continue
        rel = f".thumbs/{stem}-{info[0]}x{info[1]}.png"
        STATE["thumb_png"][rel] = png
        out.append({"width": info[0], "height": info[1], "size": len(png), "relative_path": rel})
    return out


def file_list():
    base = [{"path": "fake_cubo.gcode", "modified": STATE["t0"], "size": 123456, "permissions": "rw"}]
    if STATE["hide_uploaded"]:
        return base
    return base + [{"path": n, "modified": f["modified"], "size": f["size"], "permissions": "rw"}
                   for n, f in STATE["files"].items()]


def apply_gcode(script):
    """Registra o comando e simula só o alvo das temperaturas/luz. Nada é executado de verdade."""
    STATE["gcode"].append({"message": script, "time": time.time() - STATE["t0"], "type": "command"})
    for line in script.splitlines():
        p = line.strip().split()
        if not p:
            continue
        args = {a[0].upper(): a[1:] for a in p[1:] if a}
        kv = dict(a.split("=", 1) for a in p[1:] if "=" in a)
        if p[0] == "M104" and "S" in args:
            STATE["targets"]["extruder"] = float(args["S"])
        elif p[0] == "M140" and "S" in args:
            STATE["targets"]["heater_bed"] = float(args["S"])
        elif p[0] == "SET_HEATER_TEMPERATURE" and kv.get("HEATER") == "chamber":
            STATE["targets"]["chamber"] = float(kv.get("TARGET", "0"))
        elif p[0] == "SET_PIN" and kv.get("PIN") == "caselight":
            STATE["light"] = float(kv.get("VALUE", "0"))
    STATE["gcode"].append({"message": "ok", "time": time.time() - STATE["t0"], "type": "response"})


def status():
    tick()
    printing = STATE["print"] in ("printing", "paused")
    el = time.time() - STATE["t0"]
    if printing and STATE["print_started"] is not None:
        prog = min(1.0, (time.time() - STATE["print_started"]) / 600)
    else:
        prog = min(1.0, (el % 600) / 600) if printing else 0.0
    return {
        "eventtime": el,
        "status": {
            "webhooks": {"state": STATE["klippy"], "state_message": "Printer is ready (FAKE)"},
            "print_stats": {"state": STATE["print"], "filename": STATE["filename"] if printing else "",
                            "print_duration": (time.time() - STATE["print_started"]) if printing and STATE["print_started"] else (el if printing else 0.0),
                            "total_duration": el if printing else 0.0,
                            "message": STATE["message"], "info": {"total_layer": 100 if printing else None,
                                                    "current_layer": int(prog * 100) if printing else None}},
            "virtual_sdcard": {"progress": prog, "is_active": printing},
            "display_status": {"progress": prog, "message": None},
            "extruder": {"temperature": 219.6 if printing else 25.4, "target": 220.0 if printing else STATE["targets"]["extruder"]},
            "heater_bed": {"temperature": 59.8 if printing else 24.9, "target": 60.0 if printing else STATE["targets"]["heater_bed"]},
            "heater_generic chamber": {"temperature": 34.0, "target": STATE["targets"]["chamber"]},
            "fan": {"speed": 0.0},
            "fan_generic chamber_fan": {"speed": 0.0},
            "output_pin caselight": {"value": STATE["light"]},
        },
    }


ROUTES = {
    "/server/info": lambda: {"klippy_connected": True, "klippy_state": STATE["klippy"],
                             "components": ["file_manager", "history", "webcam"], "failed_components": [],
                             "moonraker_version": "v0.0.0-FAKE", "api_version": [1, 4, 0], "api_version_string": "1.4.0"},
    "/printer/info": lambda: {"state": STATE["klippy"], "state_message": "ready", "hostname": "fake-q2",
                              "software_version": "v0.0.0-FAKE"},
    "/printer/objects/list": lambda: {"objects": ["webhooks", "print_stats", "virtual_sdcard", "display_status",
                                                  "extruder", "heater_bed", "heater_generic chamber", "fan",
                                                  "fan_generic chamber_fan", "output_pin caselight",
                                                  "gcode_macro LOAD_FILAMENT", "gcode_macro UNLOAD_FILAMENT"]},
    "/printer/objects/query": status,
    "/server/files/list": file_list,
    "/server/history/list": lambda: {"count": 1, "jobs": [{"job_id": "000001", "exists": True, "filename": "fake_cubo.gcode",
                                                           "status": "completed", "start_time": STATE["t0"] - 4000,
                                                           "end_time": STATE["t0"] - 400, "print_duration": 3500.0,
                                                           "total_duration": 3600.0, "filament_used": 1234.0, "metadata": {}}]},
    "/server/webcams/list": lambda: {"webcams": []},
    "/access/info": lambda: {"login_required": False, "trusted": True},
    "/server/gcode_store": lambda: {"gcode_store": STATE["gcode"][-100:]},
    # Só para os testes: o que chegou em /printer/gcode/script.
    "/fake/commands": lambda: {"commands": [g["message"] for g in STATE["gcode"] if g["type"] == "command"]},
}


class H(BaseHTTPRequestHandler):
    def _send(self, code, obj):
        body = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _route(self):
        path = urlparse(self.path).path
        q = parse_qs(urlparse(self.path).query)
        if path in ROUTES:
            return self._send(200, {"result": ROUTES[path]()})
        if path == "/printer/gcode/script":
            script = (q.get("script") or [""])[0]
            print(f"[FAKE] gcode/script recebido: {script!r} — só registrado")
            apply_gcode(script)
            return self._send(200, {"result": "ok"})
        if path == "/printer/emergency_stop":
            print("[FAKE] emergency_stop recebido — klippy em shutdown (simulado)")
            STATE["klippy"] = "shutdown"
            return self._send(200, {"result": "ok"})
        if path == "/server/files/thumbnails":
            name = (q.get("filename") or [""])[0]
            f = STATE["files"].get(name)
            if f is None:
                return self._send(404, qidi_error(404, f"File {name} does not exist"))
            return self._send(200, {"result": [dict(t, thumbnail_path=t["relative_path"]) for t in f.get("thumbs", [])]})
        if path == "/server/files/metadata":
            name = (q.get("filename") or ["fake_cubo.gcode"])[0]
            if name in STATE["files"]:
                f = STATE["files"][name]
                result = {"filename": name, "size": f["size"], "modified": f["modified"], "slicer": f.get("slicer", "Unknown")}
                if f.get("thumbs"):
                    result["thumbnails"] = f["thumbs"]
                return self._send(200, {"result": result})
            stem = name.rsplit("/", 1)[-1].split(".")[0]
            return self._send(200, {"result": {"filename": name, "thumbnails": [
                {"width": 32, "height": 32, "size": len(THUMB_PNG), "relative_path": f".thumbs/{stem}-32x32.png"}]}})
        if path.startswith("/server/files/gcodes/.thumbs/"):
            rel = unquote(path[len("/server/files/gcodes/"):])
            png = STATE["thumb_png"].get(rel)
            if png is None and STATE["files"] and any(rel.startswith(f".thumbs/{os.path.splitext(n)[0]}-") for n in STATE["files"]):
                return self._send(404, qidi_error(404, f"File {rel} does not exist"))
            png = png or THUMB_PNG
            self.send_response(200)
            self.send_header("Content-Type", "image/png")
            self.send_header("Content-Length", str(len(png)))
            self.end_headers()
            self.wfile.write(png)
            return None
        if path == "/fake/state":
            STATE["print"] = (q.get("state") or ["standby"])[0]
            STATE["filename"] = (q.get("filename") or [STATE["filename"]])[0]
            STATE["message"] = (q.get("message") or [""])[0]
            STATE["klippy"] = (q.get("klippy") or ["ready"])[0]
            STATE["start_at"] = STATE["err_at"] = None
            STATE["print_started"] = time.time() if STATE["print"] in ("printing", "paused") else None
            return self._send(200, {"result": {"print": STATE["print"], "filename": STATE["filename"]}})
        if path == "/fake/config":
            if "max_upload_mb" in q:
                STATE["max_upload"] = int(float(q["max_upload_mb"][0]) * 1024 * 1024)
            if "max_upload_bytes" in q:
                STATE["max_upload"] = int(q["max_upload_bytes"][0])
            if "disk_free_mb" in q:
                STATE["disk_free"] = int(float(q["disk_free_mb"][0]) * 1024 * 1024)
            if "disk_free_bytes" in q:
                STATE["disk_free"] = int(q["disk_free_bytes"][0])
            if "corrupt" in q:
                STATE["corrupt"] = q["corrupt"][0] == "1"
            for key, cast in (("start_delay", float), ("start_response_delay", float)):
                if key in q:
                    STATE[key] = cast(q[key][0])
            if "start_fail" in q:
                STATE["start_fail"] = q["start_fail"][0] if q["start_fail"][0] not in ("", "none") else None
            if "hide_uploaded" in q:
                STATE["hide_uploaded"] = q["hide_uploaded"][0] == "1"
            if "reject_names" in q:  # simula um firmware que recusa qualquer nome (teste do mapeamento)
                STATE["reject_names"] = q["reject_names"][0] == "1"
            return self._send(200, {"result": {k: STATE[k] for k in (
                "max_upload", "disk_free", "corrupt", "reject_names", "hide_uploaded", "start_fail", "start_delay", "start_response_delay")}})
        if path == "/fake/last_start":
            return self._send(200, {"result": {**(STATE["last_start"] or {}), "count": STATE["start_count"],
                                               "seen": STATE["last_start"] is not None}})
        if path == "/fake/reset_start":
            STATE.update(last_start=None, start_count=0, start_at=None, start_file=None, err_at=None,
                         print="standby", print_started=None, message="")
            return self._send(200, {"result": "ok"})
        if path == "/printer/print/start":
            return self._start(q)
        if path == "/fake/last_upload":
            return self._send(200, {"result": STATE.get("last_upload") or {}})
        if path == "/fake/reset_uploads":
            STATE["uploads"] = []
            STATE.pop("last_upload", None)
            return self._send(200, {"result": "ok"})
        if path == "/fake/uploads":
            return self._send(200, {"result": {"uploads": STATE["uploads"]}})
        if path == "/server/files/directory":
            total = 8 * 1024 * 1024 * 1024
            return self._send(200, {"result": {"dirs": [], "files": [], "root_info": {"name": "gcodes", "permissions": "rw"},
                                               "disk_usage": {"total": total, "used": total - STATE["disk_free"],
                                                              "free": STATE["disk_free"]}}})
        if path == "/server/files/upload":
            return self._upload()
        if path.startswith("/printer/print/") and path != "/printer/print/start":
            print(f"[FAKE] comando {path} recebido — nada executado")
            return self._send(200, {"result": "ok"})
        return self._send(404, {"error": {"code": 404, "message": "Not Found"}})

    def _start(self, q):
        n = int(self.headers.get("Content-Length", 0))
        if n:
            self.rfile.read(n)
        name = (q.get("filename") or [""])[0]
        if STATE["start_response_delay"]:
            time.sleep(STATE["start_response_delay"])
        tick()
        if STATE["klippy"] != "ready":
            return self._send(503, qidi_error(503, "Klippy Host not ready"))
        if STATE["print"] in ("printing", "paused") or STATE["start_at"] is not None:
            return self._send(400, qidi_error(400, "SD busy"))
        if name != "fake_cubo.gcode" and name not in STATE["files"]:
            return self._send(404, qidi_error(404, f"File {name} does not exist"))
        if STATE["start_fail"] == "disk":
            return self._send(500, qidi_error(500, "Insufficient disk space to prepare the print file"))
        STATE["last_start"] = {"filename": name, "plateindex": (q.get("plateindex") or ["1"])[0],
                               "with_check": (q.get("with_check") or ["1"])[0], "ts": time.time()}
        STATE["start_count"] += 1
        STATE["start_file"] = name
        STATE["start_at"] = time.time() + STATE["start_delay"]
        print(f"[FAKE] START aceito para {name!r} (print em {STATE['start_delay']}s) — nada impresso de verdade")
        tick()
        return self._send(200, {"result": "ok"})

    def _upload(self):
        n = int(self.headers.get("Content-Length", 0))
        if n > STATE["max_upload"]:
            # O Tornado real fecha a conexão; atrás de nginx vem 413. O fake descarta o corpo e responde 413.
            print(f"[FAKE] upload de {n} bytes recusado (413)")
            self.rfile.read(n)
            return self._send(413, qidi_error(413, f"Content-Length too long: {n} > {STATE['max_upload']}"))
        body = self.rfile.read(n)
        try:
            fields, name, data = parse_multipart(self.headers.get("Content-Type", ""), body)
        except Exception as e:  # noqa: BLE001 — fake
            return self._send(500, qidi_error(500, f"File Upload Parsing Failed: {e}"))
        if data is None:
            return self._send(400, qidi_error(400, "No file name specifed in upload form"))
        if STATE["corrupt"]:
            data = data[:-1] + bytes([(data[-1] + 1) % 256]) if data else b"x"
        calc = hashlib.sha256(data).hexdigest()
        record = {"filename": name, "print": fields.get("print"), "root": fields.get("root"),
                  "checksum": fields.get("checksum"), "sha256": calc, "size": len(data)}
        STATE["uploads"].append(record)
        # Começo e fim do arquivo (texto) para os testes conferirem o cabeçalho (printer_model da Q2).
        STATE["last_upload"] = {"filename": name, "head": data[:65536].decode("utf-8", "replace"),
                                "tail": data[-65536:].decode("utf-8", "replace")}
        chk = fields.get("checksum")
        if chk and chk.lower() != calc:
            return self._send(422, qidi_error(422, f"File checksum mismatch: expected {chk.lower()}, calculated {calc}"))
        if STATE["reject_names"] or not valid_upload_name(name or ""):
            return self._send(400, qidi_error(400, f"Invalid filename: {name!r}"))
        if fields.get("print", "false") == "true":
            # O QIWI nunca pede print=true; o fake recusa para o teste pegar qualquer regressão.
            return self._send(400, qidi_error(400, "FAKE: print=true recusado (QIWI envia sempre print=false)"))
        if STATE["print"] in ("printing", "paused") and name == STATE["filename"]:
            return self._send(403, qidi_error(403, "File is loaded, upload not permitted"))
        if len(data) > STATE["disk_free"]:
            return self._send(500, qidi_error(500, "Unable to save file"))
        STATE["disk_free"] -= len(data)
        thumbs = parse_thumbnails(name, data)
        head = data[:1024 * 1024].decode("latin-1")
        slicer = "PrusaSlicer" if re.search(r"(QIDIStudio|PrusaSlicer|OrcaSlicer)\s", head) else "Unknown"
        STATE["files"][name] = {"size": len(data), "modified": time.time(), "thumbs": thumbs, "slicer": slicer}
        print(f"[FAKE] upload {name!r} ({len(data)} bytes, print={fields.get('print')}) — nada impresso")
        return self._send(201, {"item": {"path": name, "root": fields.get("root", "gcodes"), "size": len(data),
                                         "modified": time.time(), "permissions": "rw"},
                                "print_started": False, "print_queued": False, "action": "create_file"})

    do_GET = _route
    do_POST = _route

    def log_message(self, fmt, *args):
        print("[FAKE]", self.address_string(), fmt % args)


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=7125)
    ap.add_argument("--bind", default="127.0.0.1")
    ap.add_argument("--state", default="standby")
    ap.add_argument("--max-upload-mb", type=float, default=1024)
    ap.add_argument("--disk-free-mb", type=float, default=4096)
    a = ap.parse_args()
    STATE["print"] = a.state
    STATE["max_upload"] = int(a.max_upload_mb * 1024 * 1024)
    STATE["disk_free"] = int(a.disk_free_mb * 1024 * 1024)
    print(f"Moonraker FALSO em http://{a.bind}:{a.port} (estado {a.state}). Ctrl+C para sair.")
    ThreadingHTTPServer((a.bind, a.port), H).serve_forever()
