#!/usr/bin/env bash
# QIWI slice-api no Linux, sem Docker, com o AppImage oficial do OrcaSlicer.
#
#   ./run-linux.sh --orca ~/Downloads/OrcaSlicer_Linux_AppImage_Ubuntu2404_V2.4.2.AppImage   # 1ª vez
#   ./run-linux.sh                 # só neste PC (127.0.0.1)
#   ./run-linux.sh --lan           # celular na mesma rede Wi-Fi
#   ./run-linux.sh --pair          # mostra código de pareamento e URL(s)
#   ./run-linux.sh --profiles      # mostra perfis/presets Q2 gerados
#
# O AppImage é EXTRAÍDO uma vez (--appimage-extract) em ~/.local/share/qiwi-slicer/orca-<sha>/,
# porque o servidor precisa ler resources/profiles/Qidi para gerar o perfil Q2.
# O servidor NUNCA envia nada à impressora. Nunca faça port-forward desta porta.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$here"

orca="${QIWI_SLICER_ORCA_BINARY:-}"
orca_sha=""
lan=0
port=8787
mode=serve
share="${XDG_DATA_HOME:-$HOME/.local/share}/qiwi-slicer"

usage() { sed -n '2,12p' "$0"; exit "${1:-0}"; }
while [ $# -gt 0 ]; do
  case "$1" in
    --orca) orca="$2"; shift 2 ;;
    --orca-sha256) orca_sha="$2"; shift 2 ;;
    --lan) lan=1; shift ;;
    --port) port="$2"; shift 2 ;;
    --pair) mode=pair; shift ;;
    --profiles) mode=profiles; shift ;;
    -h|--help) usage 0 ;;
    *) echo "opção desconhecida: $1" >&2; usage 2 ;;
  esac
done

step() { printf '==> %s\n' "$*"; }
die() { printf 'ERRO: %s\n' "$*" >&2; exit 1; }

# ------------------------------------------------------------------ Python 3.12+
if [ ! -x .venv/bin/python ]; then
  py=""
  for c in python3.13 python3.12 python3; do
    if command -v "$c" >/dev/null 2>&1 && "$c" -c 'import sys; sys.exit(0 if sys.version_info >= (3, 12) else 1)'; then
      py="$c"; break
    fi
  done
  [ -n "$py" ] || die "Python 3.12+ não encontrado (ex.: sudo apt install python3.12 python3.12-venv)"
  step "Criando ambiente Python (.venv) com $py"
  "$py" -m venv .venv || die "falhou 'python -m venv' (Ubuntu/Debian: sudo apt install python3-venv)"
fi
req_hash="$(sha256sum requirements.txt | cut -d' ' -f1)"
if [ "$(cat .venv/.requirements.sha256 2>/dev/null || true)" != "$req_hash" ]; then
  step "Instalando dependências"
  .venv/bin/pip install --disable-pip-version-check -q -r requirements.txt
  echo "$req_hash" > .venv/.requirements.sha256
fi

# ------------------------------------------------------------------ OrcaSlicer
if [ -z "$orca" ] && [ -f "$share/orca-current" ]; then
  orca="$(cat "$share/orca-current")"
fi
if [ -z "$orca" ]; then
  orca="$(command -v orca-slicer || true)"
fi
if [ -z "$orca" ]; then
  for f in "$HOME"/Applications/OrcaSlicer*.AppImage "$HOME"/Downloads/OrcaSlicer*.AppImage; do
    [ -f "$f" ] && orca="$f" && break
  done
fi
[ -n "$orca" ] || die "OrcaSlicer não encontrado. Baixe o AppImage 2.4.2 em https://github.com/OrcaSlicer/OrcaSlicer/releases e rode: ./run-linux.sh --orca <arquivo.AppImage>"
[ -e "$orca" ] || die "não existe: $orca"

case "$orca" in
  *.AppImage|*.appimage)
    sha="$(sha256sum "$orca" | cut -d' ' -f1)"
    if [ -n "$orca_sha" ] && [ "$orca_sha" != "$sha" ]; then
      die "sha256 do AppImage não confere (esperado $orca_sha, obtido $sha)"
    fi
    dest="$share/orca-${sha:0:12}"
    if [ ! -x "$dest/squashfs-root/AppRun" ]; then
      step "Extraindo o AppImage em $dest (uma vez)"
      mkdir -p "$dest"
      chmod +x "$orca" 2>/dev/null || true
      abs="$(cd "$(dirname "$orca")" && pwd)/$(basename "$orca")"
      (cd "$dest" && "$abs" --appimage-extract >/dev/null) || die "falha ao extrair o AppImage"
    fi
    echo "sha256 do AppImage: $sha (confira com a página do release)"
    orca="$dest/squashfs-root/AppRun"
    ;;
esac
mkdir -p "$share"
printf '%s\n' "$orca" > "$share/orca-current"

if command -v ldd >/dev/null 2>&1; then
  bin="$(dirname "$orca")/bin/orca-slicer"
  if [ -f "$bin" ] && ldd "$bin" 2>/dev/null | grep -q "not found"; then
    echo "AVISO: faltam bibliotecas do sistema para o Orca:" >&2
    ldd "$bin" | grep "not found" >&2 || true
    echo "  (Ubuntu 24.04: sudo apt install libwebkit2gtk-4.1-0 libgtk-3-0t64 libglu1-mesa libgstreamer-plugins-base1.0-0)" >&2
  fi
fi

export QIWI_SLICER_ENGINE=orca
export QIWI_SLICER_ORCA_BINARY="$orca"
export QIWI_SLICER_DATA_DIR="${QIWI_SLICER_DATA_DIR:-$HOME/.qiwi-slicer}"
export QIWI_SLICER_PROFILES_DIR="${QIWI_SLICER_PROFILES_DIR:-$here/profiles}"
echo "OrcaSlicer: $orca"
echo "Dados:      $QIWI_SLICER_DATA_DIR"

case "$mode" in
  pair) exec .venv/bin/python -m slice_api pair --port "$port" ;;
  profiles) exec .venv/bin/python -m slice_api profiles ;;
esac

host=127.0.0.1
extra=()
if [ "$lan" = 1 ]; then
  host=0.0.0.0
  extra=(--allow-lan)
  if command -v ufw >/dev/null 2>&1 && ufw status 2>/dev/null | grep -q "Status: active"; then
    echo "Firewall (ufw) ativo. Se o celular não conectar: sudo ufw allow from 192.168.0.0/16 to any port $port proto tcp" >&2
  fi
  echo "Nunca faça port-forward desta porta no roteador." >&2
fi
step "Iniciando servidor (Ctrl+C para parar). Em outro terminal: ./run-linux.sh --pair"
exec .venv/bin/python -m slice_api serve --host "$host" --port "$port" "${extra[@]}"
