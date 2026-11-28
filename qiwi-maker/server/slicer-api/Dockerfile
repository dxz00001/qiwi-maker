# syntax=docker/dockerfile:1
#
# QIWI slice-api + OrcaSlicer CLI (headless) em versão FIXADA e verificada por SHA-256.
#
# Build (os dois ARGs são obrigatórios; o build FALHA sem eles):
#   docker build \
#     --build-arg ORCA_VERSION=2.4.2 \
#     --build-arg ORCA_SHA256=<sha256 do AppImage, conferido por você> \
#     -t qiwi/slice-api .
#
# Base Debian 13 (trixie): o AppImage oficial "Ubuntu2404" do Orca 2.4.2 exige
# GLIBC_2.38 / GLIBCXX_3.4.32, que o Debian 12 (bookworm) não tem.
# Os perfis (AGPL) NÃO entram na imagem. Na inicialização o servidor GERA o perfil QIDI Q2
# a partir dos perfis Qidi que já vêm dentro do Orca (/opt/orca-slicer/resources/profiles) e
# guarda em /data/auto-profiles. Perfis próprios montados em /profiles (somente leitura) têm
# prioridade quando usam o mesmo id.

ARG PYTHON_IMAGE=python:3.12-slim-trixie

# --------------------------------------------------------------------------- orca
FROM ${PYTHON_IMAGE} AS orca

ARG ORCA_VERSION=
ARG ORCA_SHA256=__PREENCHA_O_SHA256_DO_APPIMAGE__
ARG ORCA_APPIMAGE_URL=

RUN set -eu; \
    if ! printf '%s' "${ORCA_VERSION}" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$'; then \
      echo "ERRO: --build-arg ORCA_VERSION=<x.y.z> é obrigatório" >&2; exit 1; fi; \
    if ! printf '%s' "${ORCA_SHA256}" | grep -Eq '^[0-9a-f]{64}$'; then \
      echo "ERRO: --build-arg ORCA_SHA256=<64 hex> é obrigatório (placeholder não preenchido)" >&2; exit 1; fi

RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates curl \
 && rm -rf /var/lib/apt/lists/*

RUN set -eu; \
    url="${ORCA_APPIMAGE_URL:-https://github.com/OrcaSlicer/OrcaSlicer/releases/download/v${ORCA_VERSION}/OrcaSlicer_Linux_AppImage_Ubuntu2404_V${ORCA_VERSION}.AppImage}"; \
    curl -fsSL --retry 3 -o /tmp/orca.AppImage "$url"; \
    echo "${ORCA_SHA256}  /tmp/orca.AppImage" | sha256sum -c -; \
    chmod +x /tmp/orca.AppImage; \
    cd /opt && /tmp/orca.AppImage --appimage-extract >/dev/null; \
    mv /opt/squashfs-root /opt/orca-slicer; \
    rm -f /tmp/orca.AppImage; \
    chmod -R a+rX,go-w /opt/orca-slicer

# --------------------------------------------------------------------------- runtime
FROM ${PYTHON_IMAGE}

ARG ORCA_VERSION=

# Bibliotecas de sistema exigidas (NEEDED) pelo binário orca-slicer 2.4.2. Nenhuma
# delas abre janela: o modo CLI roda sem display.
RUN apt-get update \
 && apt-get install -y --no-install-recommends \
      libgtk-3-0t64 libwebkit2gtk-4.1-0 libjavascriptcoregtk-4.1-0 libsoup-3.0-0 \
      libglu1-mesa libegl1 libgl1 libopengl0 libglx0 \
      libgstreamer1.0-0 libgstreamer-plugins-base1.0-0 \
      libmspack0 libsecret-1-0 libwayland-server0 libwayland-egl1 libwayland-client0 \
      libsm6 libice6 libdbus-1-3 libxkbcommon0 libfontconfig1 \
 && rm -rf /var/lib/apt/lists/*

COPY --from=orca /opt/orca-slicer /opt/orca-slicer

# Falha o build se faltar biblioteca ou se a versão não for a declarada.
RUN set -eu; \
    missing="$(ldd /opt/orca-slicer/bin/orca-slicer | grep 'not found' || true)"; \
    if [ -n "$missing" ]; then echo "$missing" >&2; exit 1; fi; \
    /opt/orca-slicer/AppRun --help 2>&1 | head -n 1 | grep -q "OrcaSlicer-${ORCA_VERSION}"

RUN groupadd --system --gid 10001 qiwi \
 && useradd --system --uid 10001 --gid 10001 --home-dir /data --shell /usr/sbin/nologin qiwi \
 && mkdir -p /data /profiles \
 && chown qiwi:qiwi /data && chmod 0700 /data

WORKDIR /app
COPY requirements.txt /app/requirements.txt
RUN pip install --no-cache-dir -r /app/requirements.txt
COPY slice_api /app/slice_api

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    QIWI_SLICER_DATA_DIR=/data \
    QIWI_SLICER_PROFILES_DIR=/profiles \
    QIWI_SLICER_ENGINE=orca \
    QIWI_SLICER_ORCA_BINARY=/opt/orca-slicer/AppRun \
    QIWI_SLICER_ORCA_RESOURCES_DIR=/opt/orca-slicer/resources/profiles \
    QIWI_SLICER_ORCA_VERSION=${ORCA_VERSION} \
    QIWI_SLICER_AUTO_PROFILES=1 \
    QIWI_SLICER_MDNS=0 \
    QIWI_SLICER_ALLOW_LAN=1

LABEL org.opencontainers.image.title="qiwi-slice-api" \
      org.opencontainers.image.description="QIWI Maker servidor pessoal de fatiamento (nunca envia à impressora)" \
      app.qiwi.orca.version="${ORCA_VERSION}"

USER 10001:10001
VOLUME ["/data"]
EXPOSE 8787
HEALTHCHECK --interval=30s --timeout=5s --retries=3 \
  CMD ["python", "-c", "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8787/healthz', timeout=3)"]

# 0.0.0.0 apenas DENTRO do container; a exposição real é decidida pelo
# mapeamento de porta do docker-compose (padrão 127.0.0.1).
CMD ["python", "-m", "slice_api", "serve", "--host", "0.0.0.0", "--port", "8787"]
