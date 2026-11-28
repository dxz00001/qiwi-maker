# QIWI slice-api — servidor pessoal de fatiamento

Programa que roda no **seu PC** (Windows ou Linux), na mesma rede Wi-Fi da QIDI Q2. O app QIWI
no celular manda um modelo (`.stl` ou `.3mf`, inclusive os do **MakerWorld**). O PC fatia com o
**OrcaSlicer** (sem abrir janela), usando um perfil **QIDI Q2 gerado automaticamente**, e devolve
o G-code, a miniatura da placa e as estatísticas (tempo, filamento, camadas, altura).

> **O servidor nunca envia nada à impressora.** Não conhece o IP da Q2 e não tem código
> Moonraker. O G-code volta para o celular, que faz o pré-voo e pede a sua aprovação
> (Plano §17, §21, P0-01).

Contrato: `/v1` (Plano §38.1). OpenAPI gerado: [`docs/openapi.json`](docs/openapi.json).
Versão do servidor: **0.2.0**.

## Estado (painel do Plano §45)

| Item | Estado |
|---|---|
| API `/v1` (jobs, idempotência, cancelamento, TTL, sha256) | IMPLEMENTADO E TESTADO EM MOCK (89 testes pytest) |
| Perfil Q2 automático (perfis Qidi do OrcaSlicer 2.4.2) | Testado com o Orca 2.4.2 real (Linux), **sem impressora** |
| Presets de qualidade/filamento expostos (`qualityPresets`) | Testado com o Orca real |
| 3MF Bambu/MakerWorld (troca para Q2, placas, uma cor, suportes pintados) | Testado com o Orca real em **3MF sintético** (INV-019); nenhum 3MF real do MakerWorld |
| Miniatura e estatísticas do artefato | Testado (miniatura vem do 3MF; o Orca CLI não gera miniatura) |
| Pareamento por código curto + URL(s) da LAN | Testado |
| mDNS `_qiwi-slicer._tcp` | Anúncio e descoberta testados no container; **não** testado com o app/Android |
| Linux nativo (`run-linux.sh` + AppImage) | Testado (Ubuntu 24.04 no container) |
| Windows nativo (`run-windows.ps1`) | **NÃO executado** (sem Windows aqui) — INV-021 |
| Docker | Receita ajustada; imagem **não** reconstruída nesta rodada (INV-020) |
| Paridade com QIDI Studio GUI | **NÃO comprovada** (INV-018). `validatedProfiles` = `[]` |
| Multicor / QIDI Box | **Não suportado**: projetos multicor são fatiados em UMA cor |
| Impressão | Fora do escopo deste serviço |

## Como funciona

```
celular (QIWI) ──HTTP na LAN──> slice-api ──argv──> orca-slicer --slice ... (subprocesso, timeout)
     ^                              │
     └── G-code + PNG + sha256 ─────┘                 (nada vai para a Q2)
```

1. Na inicialização, o servidor lê os perfis **Qidi** que já vêm dentro do OrcaSlicer, resolve a
   herança e grava perfis Q2 prontos no diretório de dados (com sha256 e versões). Nada disso é
   versionado neste repositório (os perfis são AGPL-3.0).
2. Cada pedido vira um job em `<dados>/jobs/<uuid>/` (o nome do arquivo enviado nunca vira caminho).
3. Depois de fatiar, uma **checagem estática** do G-code: `printer_model` da Q2, comandos proibidos,
   temperaturas máximas, troca de filamento (`T1`+), `PRINT_START`. Ela **não** garante que a
   impressão é segura.

---

## 1. Instalar no seu PC (passo a passo)

Você precisa de: o PC ligado na **mesma rede** da Q2 e do celular, o **OrcaSlicer 2.4.2** e o
**Python 3.12** ou mais novo. Escolha o seu sistema.

### 1A. Windows (sem Docker) — recomendado para quem usa Windows

1. **Instale o Python 3.12+**: baixe em <https://www.python.org/downloads/windows/>. Na primeira
   tela do instalador, marque **"Add python.exe to PATH"**.
2. **Instale o OrcaSlicer 2.4.2**: baixe em <https://github.com/OrcaSlicer/OrcaSlicer/releases>
   (instalador `.exe` ou a versão *portable* `.zip`). Se usar o *portable*, descompacte numa pasta
   chamada `OrcaSlicer` dentro de `qiwi-maker\server\slicer-api\` (ou anote o caminho do
   `orca-slicer.exe`).
3. **Baixe este projeto** (ZIP do GitHub ou `git clone`) e abra a pasta
   `qiwi-maker\server\slicer-api` no Explorador de Arquivos.
4. Clique com o botão direito num espaço vazio da pasta → **"Abrir no Terminal"** (ou abra o
   PowerShell e use `cd` até a pasta).
5. Teste só neste PC:
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\run-windows.ps1
   ```
   Na primeira vez ele cria o ambiente Python e instala as dependências (precisa de internet).
   Se o Orca estiver em outro lugar: `.\run-windows.ps1 -OrcaPath "D:\Apps\OrcaSlicer\orca-slicer.exe"`.
6. Para o **celular** alcançar o PC, pare (Ctrl+C) e rode com `-Lan`:
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\run-windows.ps1 -Lan
   ```
   Na primeira vez, libere a porta no Firewall **só para rede privada** (PowerShell
   "Executar como administrador"):
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\run-windows.ps1 -Lan -OpenFirewall
   ```
   Confira em *Configurações → Rede e Internet* que a rede de casa está como **Privada**.
7. Deixe essa janela aberta e siga para **[2. Parear o celular](#2-parear-o-celular)**.

Dados (token, jobs, perfis gerados): `%LOCALAPPDATA%\QIWI\slicer`.

### 1B. Linux (sem Docker) — com o AppImage oficial

1. Instale o Python: `sudo apt install python3.12 python3.12-venv` (Ubuntu 24.04 já tem 3.12).
2. Baixe `OrcaSlicer_Linux_AppImage_Ubuntu2404_V2.4.2.AppImage` em
   <https://github.com/OrcaSlicer/OrcaSlicer/releases>.
3. Na pasta `qiwi-maker/server/slicer-api`:
   ```bash
   ./run-linux.sh --orca ~/Downloads/OrcaSlicer_Linux_AppImage_Ubuntu2404_V2.4.2.AppImage \
                  --orca-sha256 <sha256 mostrado na página do release>
   ```
   O AppImage é extraído **uma vez** em `~/.local/share/qiwi-slicer/` (o servidor precisa ler
   `resources/profiles/Qidi`). Das próximas vezes basta `./run-linux.sh`.
   (Em 2026-10-22 o AppImage 2.4.2 conferido aqui tinha sha256
   `d12fb8c8eac1aecd2dfb6377acd48f994f8fa439ed5292fa532dd82880f029fd`. Confira de novo.)
4. Para o celular: `./run-linux.sh --lan`. Com `ufw` ativo, libere a porta só para a sua rede
   (o script mostra o comando).

Dados: `~/.qiwi-slicer`. Faltando biblioteca do sistema, o script mostra quais.

### 1C. Docker (Linux, ou Windows com Docker Desktop + WSL2)

```bash
cd qiwi-maker/server/slicer-api
cp env.example .env
# Edite .env: ORCA_SHA256=<sha256 do AppImage, conferido por você>
#             QIWI_BIND_IP=192.168.0.10  (IP do PC na rede de casa, ou 0.0.0.0)
#             QIWI_PUBLIC_URL=http://192.168.0.10:8787
docker compose up -d --build
curl http://127.0.0.1:8787/healthz
docker compose exec slice-api python -m slice_api pair
```

- O build **falha de propósito** sem `ORCA_VERSION`/`ORCA_SHA256`.
- O perfil Q2 é gerado sozinho a partir do Orca da imagem e fica no volume `slicer-data`.
- `QIWI_BIND_IP` decide quem alcança a porta (padrão `127.0.0.1` = só o PC).
- mDNS fica desligado no Docker (o multicast não sai da rede *bridge*).
- Windows + Docker Desktop: clone dentro do WSL, use em `QIWI_BIND_IP` o IP do Windows na rede
  (`ipconfig`) e libere a porta 8787 só em rede privada no Firewall.

### 1D. Desenvolvimento (sem Orca)

```bash
python3.12 -m venv .venv && .venv/bin/pip install -r requirements-dev.txt
QIWI_SLICER_ENGINE=fake .venv/bin/python -m slice_api serve   # G-code rotulado "QIWI MOCK — NAO IMPRIMIR"
```

---

## 2. Parear o celular

Com o servidor rodando, em **outra** janela/terminal:

- Windows: `powershell -ExecutionPolicy Bypass -File .\run-windows.ps1 -Pair`
- Linux: `./run-linux.sh --pair`
- Docker: `docker compose exec slice-api python -m slice_api pair`

Saída (exemplo):

```
============================================================
  No app QIWI: Configurações > Servidor de fatiamento
  1) Endereço do servidor:
       http://192.168.0.10:8787
  2) Código de pareamento:  H7BV-PGCM
     (vale 10 min, uma única vez)
============================================================
Ou escaneie o QR QIWI abaixo (validade curta, uso único). Payload: {...}
```

- **Endereço**: os IPs privados detectados no PC (rede de casa primeiro; IPs internos do
  Docker/WSL `172.16–31.x` ficam de fora quando há outro). No Docker, defina `QIWI_PUBLIC_URL`.
- **Código**: 8 caracteres sem letras ambíguas (sem `0 O 1 I L U`), **10 min, uso único**. O app
  manda `POST /v1/pairing/exchange` com `{"code": "H7BV-PGCM"}` (hífen, espaço e minúsculas são
  aceitos) e recebe o token Bearer de longo prazo. No disco fica só o sha256.
- **QR QIWI** (não é o QR da QIDI): `{"v":1,"type":"qiwi-slicer","url":"…","token":"qp_…","exp":…}`,
  validade 5 min. Código e QR do mesmo `pair` são **um único pareamento**: usar um invalida o outro.
- 10 tentativas erradas por minuto bloqueiam o pareamento por 1 minuto.
- O token longo só aparece com `pair --show-token`. Revogar: `python -m slice_api rotate-token`.
- **Descoberta automática (opcional)**: com bind na LAN o servidor anuncia
  `_qiwi-slicer._tcp` via mDNS (TXT `api=v1`, `ver=0.2.0`, `path=/v1`), para o app listar o PC
  sem digitar IP. Desligue com `QIWI_SLICER_MDNS=0`. O anúncio não carrega segredo nenhum.

---

## 3. Perfis QIDI Q2

### 3.1 Automático (padrão, sem configuração)

Na inicialização o servidor procura `resources/profiles/Qidi.json` da instalação do Orca:

| Instalação | Onde ele procura |
|---|---|
| AppImage extraído / Docker (`.../AppRun`) | `.../resources/profiles` |
| Windows (`...\OrcaSlicer\orca-slicer.exe`) | `...\OrcaSlicer\resources\profiles` |
| `.../bin/orca-slicer` | `.../resources/profiles` ou `.../share/OrcaSlicer/resources/profiles` |
| Outro lugar | `QIWI_SLICER_ORCA_RESOURCES_DIR` |

Para cada bico da Q2 que o Orca tem, gera um perfil:

| `profileId` | Máquina | Processos | Filamentos |
|---|---|---|---|
| `qidi-q2` | `Qidi Q2 0.4 nozzle` | 7 do Orca + 1 derivado | 58 |
| `qidi-q2-0.2` | `Qidi Q2 0.2 nozzle` | 5 + 1 | 29 |
| `qidi-q2-0.6` | `Qidi Q2 0.6 nozzle` | 5 + 1 | 57 |
| `qidi-q2-0.8` | `Qidi Q2 0.8 nozzle` | 5 + 1 | 53 |

(Contagens do Orca 2.4.2, vendor Qidi `02.04.00.06`.) Entram os presets com
`instantiation: true` cujo `compatible_printers` inclui a máquina. A herança (`inherits`) é
resolvida, `from` vira `system`. Placa padrão: `Textured PEI Plate` (o modelo Q2 do Orca não
declara uma). Onde o Orca aponta defaults inexistentes (bicos 0.2/0.6/0.8), o servidor escolhe o
processo de altura mais próxima de bico/2 e o filamento `QIDI PLA Rapido @…`.

Cache: `<dados>/auto-profiles/<chave>/`, onde a chave é o sha256 de (versão do gerador + versão do
Orca + cada arquivo de origem). Atualizou o Orca → gera de novo e apaga o antigo. Proveniência em
`qiwi-auto.json` e `flatten-report.json` (sha256 de cada arquivo da cadeia) e em
`/v1/capabilities` → `autoProfiles`. Ver/forçar: `python -m slice_api profiles -v`. Desligar:
`QIWI_SLICER_AUTO_PROFILES=0`.

**Preset derivado "Strength"**: o vendor Qidi do Orca não tem preset resistente para a Q2. O
servidor cria `0.20mm Strength @Qidi Q2 (QIWI)` (e equivalentes por bico) a partir do processo
padrão com `wall_loops=4`, `sparse_infill_density=25%`, `top_shell_layers=5`,
`bottom_shell_layers=4`. Ele aparece com `derived: true` — **não** é preset da QIDI.

### 3.2 Perfil próprio (opcional; tem prioridade)

Uma pasta `profiles/<id>/` com o **mesmo id** de um perfil automático o substitui. Útil para
perfis exportados do QIDI Studio (exigem tradução, INV-017):

```bash
python tools/flatten_qidi_profile.py \
  --vendor-dir "C:/Program Files/QIDIStudio/resources/profiles/Q Series" \
  --machine "Q2 0.4 nozzle" --process "0.20mm Standard @Q2" \
  --filament "QIDI PLA Rapido @Qidi Q2 0.4 nozzle" --orca-compat --out profiles/qidi-q2
```

`qiwi-profile.json` (opcional) aceita `defaultBedType`, `defaultProcess`, `defaultFilament` e
`qualityPresets` (sobrepõe a regra abaixo). Layout em [`profiles/README.md`](profiles/README.md).

### 3.3 Presets de qualidade (`qualityPresets`)

Cada perfil em `/v1/capabilities` traz um mapa **estável** com as 4 chaves sempre presentes
(valor `null` quando não há preset adequado). Regra:

1. **balanced**: `defaultProcess` do `qiwi-profile.json`, senão `default_print_profile` da
   máquina; se nenhum existir, a altura de camada mais próxima de bico/2.
2. **detailed**: entre os processos **mais finos** que balanced, o de altura mais próxima de
   0,6 × balanced (sem nenhum mais fino → balanced).
3. **fast**: entre os **mais grossos** que balanced, o de altura mais próxima de 1,4 × balanced
   (sem nenhum → balanced).
4. **strong**: processo cujo nome contém *Strength/Strong/Resistente/Forte* com altura mais
   próxima da de balanced; sem nenhum → `null`.
5. `qualityPresets` em `qiwi-profile.json` sobrepõe qualquer chave (só nomes que existem).

Presets com problemas ou sem `layer_height` não entram. Empates: menor altura, depois nome.
Resultado com o Orca 2.4.2:

| Qualidade | Bico 0.4 (`qidi-q2`) | 0.2 | 0.6 | 0.8 |
|---|---|---|---|---|
| fast | `0.28mm Extra Draft @Qidi Q2` | `0.14mm Standard @Qidi Q2 0.2 nozzle` | `0.42mm Standard @Qidi Q2 0.6 nozzle` | `0.56mm Standard @Qidi Q2 0.8 nozzle` |
| balanced | `0.20mm Standard @Qidi Q2` | `0.10mm Standard @Qidi Q2 0.2 nozzle` | `0.30mm Standard @Qidi Q2 0.6 nozzle` | `0.40mm Standard @Qidi Q2 0.8 nozzle` |
| detailed | `0.12mm Fine @Qidi Q2` | `0.06mm Standard @Qidi Q2 0.2 nozzle` | `0.18mm Standard @Qidi Q2 0.6 nozzle` | `0.24mm Standard @Qidi Q2 0.8 nozzle` |
| strong | `0.20mm Strength @Qidi Q2 (QIWI)` | `0.10mm Strength @Qidi Q2 0.2 nozzle (QIWI)` | `0.30mm Strength @Qidi Q2 0.6 nozzle (QIWI)` | `0.40mm Strength @Qidi Q2 0.8 nozzle (QIWI)` |

No manifest, `"preset": {"quality": "strong"}` é um atalho para esse mapa (não combine com
`preset.process`).

---

## 4. Modelos do MakerWorld (3MF do Bambu Studio)

Testado com o Orca 2.4.2 real em 3MF **sintéticos** no formato do Bambu Studio (gerados pelo
próprio Orca com o perfil X1 Carbon e editados para imitar um projeto do MakerWorld; INV-019).
Nenhum 3MF real de terceiros foi usado nem é versionado.

| O que vem no 3MF | O que acontece na Q2 |
|---|---|
| Impressora (ex.: X1 Carbon), processo e filamentos Bambu | **Trocados** pelos presets Q2 escolhidos. G-code sai com `printer_model = Qidi Q2` e `PRINT_START` da Q2 |
| Placas (`--slice N`) | **Preservadas**. `plateIds: [2]` gera só a placa 2; placa inexistente → `422 PLATE_NOT_FOUND` |
| Posição dos objetos | **Preservada** (o Orca só recentraliza cada placa na mesa de 270 mm: +7 mm) |
| Ajustes **por objeto** (ex.: paredes/preenchimento de um objeto) | **Preservados** (cubo com `wall_loops=5`: 9,47 g × 6,07 g sem o ajuste) |
| Ajustes de **processo do projeto** (paredes, preenchimento, suporte ligado) | **Descartados**: vale o preset Q2 (prioridade do Orca: linha de comando > presets carregados > 3MF) |
| Tipo de placa do projeto | Substituído pelo `bedType`/`defaultBedType` da Q2 (sem isso o Orca usaria o do 3MF) |
| **Suportes pintados** | **Preservados**, mas só geram suporte com `supports: "painted"` (só os pintados) ou `"auto"`. Com o preset padrão (suporte desligado) são ignorados — o servidor avisa |
| **Cores / vários filamentos / pintura de cor** | **Uma cor**: o servidor faz uma cópia do 3MF com todos os objetos no filamento 1 e sem pintura de cor, e repete o filamento escolhido para cada slot do projeto. Sem isso o Orca gera `T1`/troca de filamento e reaproveita filamentos Bambu do 3MF |
| Miniaturas `Metadata/plate_N.png` | Viram a miniatura do artefato (`source: "input-3mf"`) |

Em `input` do job o app recebe `plates`, `sourceFilaments` (tipo/cor), `paintedSupports`,
`paintedColors`, `sourceSupportsEnabled`, `sourceApplication` e `singleColor`, e em `warnings`
avisos em pt-BR. Escolher mais de um filamento para um 3MF → `422 MULTI_FILAMENT_UNSUPPORTED`.

---

## 5. API `/v1`

Todas as rotas `/v1/*` exigem `Authorization: Bearer <token>`, exceto `pairing/exchange`.

| Método e rota | O que faz |
|---|---|
| `POST /v1/slices` | multipart: `file` (.stl/.3mf) + `manifest` (JSON). 202 = criado; 200 = repetição idempotente |
| `GET /v1/slices/{id}` | estado, progresso, erro, avisos, perfil, entrada (placas/cores do 3MF), artefatos |
| `DELETE /v1/slices/{id}` | cancela (mata o processo do Orca) e apaga os arquivos |
| `GET /v1/artifacts/{id}` | G-code; headers `X-Content-SHA256`, `X-QIWI-Mock`, `X-QIWI-Validation-Ok`, `X-QIWI-Expires-At` |
| `GET /v1/artifacts/{id}/thumbnail` | **novo**: PNG da placa; `X-Content-SHA256`, `X-QIWI-Thumbnail-Source`; 404 `THUMBNAIL_NOT_FOUND` se não houver |
| `GET /v1/capabilities` | motor, formatos, features, limites, perfis com presets e `qualityPresets`, `autoProfiles` |
| `POST /v1/pairing/exchange` | `{"code":"ABCD-EFGH"}` **ou** `Authorization: Bearer qp_…` → token Bearer |
| `GET /healthz` | `{"status":"ok","apiVersion":"v1"}`, sem autenticação |

Manifest:

```json
{
  "profileId": "qidi-q2",
  "targetPrinter": "qidi-q2",
  "requiredFeatures": ["bambu-3mf-input"],
  "plateIds": [1],
  "preset": {"quality": "balanced", "filaments": ["Generic PETG @Qidi Q2 0.4 nozzle"]},
  "supports": "painted",
  "bedType": "Textured PEI Plate",
  "idempotencyKey": "celular-7f3a-0001",
  "consent": true
}
```

- `preset.machine/process/filaments`: nomes exatos de `/v1/capabilities`. `preset.quality`
  (`fast|balanced|detailed|strong`) usa `qualityPresets`; sem preset → padrão do perfil.
- `supports` (novo): `profile` (padrão; os presets Qidi vêm sem suporte), `off`, `auto`,
  `painted`. Aplicado só na cópia do preset dentro do job.
- `consent` precisa ser `true`. `requiredFeatures` só aceita features `implemented`.
- `plateIds` vazio = todas as placas. Uma placa → `--slice N`; várias → `--slice 0` e filtro.
- Mesmo `idempotencyKey` + mesmo conteúdo = mesmo job; conteúdo diferente = `409`.
- Erros sempre `{"error": {"code": "...", "message": "...", "detail": ...}}`.

Cada artefato traz (novos campos, sem quebrar os antigos):

```json
"stats": {"estimatedTimeSeconds": 2068, "filamentUsedG": 11.66, "filamentUsedMm": 3817.53,
          "layerCount": 125, "maxZHeightMm": 25.0},
"thumbnail": {"url": "/v1/artifacts/<id>/thumbnail", "sha256": "…", "sizeBytes": 179,
              "width": 64, "height": 64, "mediaType": "image/png", "source": "input-3mf"}
```

`stats` são as estimativas que o Orca escreve nos comentários do G-code. `thumbnail` é `null`
para STL: o Orca 2.4.2 CLI não renderiza miniaturas (chama `export_gcode(..., nullptr)` e não
tem OpenGL sem tela), então o app deve desenhar a prévia do STL localmente.

Regenerar o OpenAPI depois de mudar a API: `python scripts/export_openapi.py` (um teste falha se
`docs/openapi.json` ficar desatualizado).

---

## 6. Configuração

Variáveis `QIWI_SLICER_*` (os scripts `run-*.sh/ps1` já preenchem as essenciais):

| Variável | Padrão | Uso |
|---|---|---|
| `ENGINE` | `orca` | `orca` ou `fake` |
| `ORCA_BINARY` | `orca-slicer` | `AppRun`, `orca-slicer` ou `orca-slicer.exe` |
| `ORCA_VERSION` | detectada por `--help` | versão declarada (Windows: lida do `.exe` pelo script) |
| `ORCA_RESOURCES_DIR` | descoberta pelo binário | pasta `resources/profiles` do Orca |
| `AUTO_PROFILES` | 1 | gera os perfis Q2 automáticos |
| `DATA_DIR` / `PROFILES_DIR` | `~/.qiwi-slicer` / `./profiles` | dados (0700) e perfis próprios |
| `ALLOW_LAN` | 0 | permite `serve --host` fora do loopback |
| `PUBLIC_URL` | — | URL mostrada no `pair` (Docker) |
| `MDNS` | ligado com bind na LAN | `0` desliga o anúncio `_qiwi-slicer._tcp` |
| `PAIRING_TTL_S` / `PAIRING_CODE_TTL_S` | 300 / 600 | validade do QR / do código curto |
| `MAX_UPLOAD_MB` | 200 | tamanho máximo do modelo |
| `MAX_3MF_UNCOMPRESSED_MB` / `MAX_3MF_ENTRIES` / `MAX_COMPRESSION_RATIO` | 1024 / 10000 / 200 | limites do ZIP |
| `MAX_STL_TRIANGLES` | 20000000 | triângulos no STL |
| `WORKERS` / `MAX_QUEUED_JOBS` | 1 / 16 | fatiamentos simultâneos / jobs ativos |
| `JOB_TIMEOUT_S` / `JOB_TTL_S` / `CLEANUP_INTERVAL_S` | 900 / 3600 / 60 | tempo do Orca / retenção / limpeza |
| `ORCA_ARRANGE_STL` | 1 | `--arrange` para STL (`none` desliga) |
| `EXPECTED_PRINTER_MODELS` | `Q2,Qidi Q2` | `printer_model` aceito no perfil e no G-code |

Docker: `QIWI_BIND_IP`, `QIWI_PORT`, `QIWI_PUBLIC_URL`, `QIWI_AUTO_PROFILES`, `QIWI_MDNS`,
`QIWI_CPUS`, `QIWI_MEM_LIMIT` no `.env`; contêiner `read_only`, `cap_drop: ALL`,
`no-new-privileges`, `/tmp` em tmpfs.

## 7. Segurança

- Sem `shell=True`: o Orca recebe uma lista de argumentos; presets e o 3MF em uma cor são copiados
  para o job com nomes fixos. Processo em sessão/grupo próprio, timeout, ambiente mínimo e
  `HOME`/`--datadir` exclusivos do job; timeout e cancelamento matam a árvore de processos
  (`killpg` no Linux, `taskkill /T` no Windows).
- Autenticação e limite de tamanho rodam **antes** de ler o corpo. Token comparado em tempo
  constante e mascarado nos logs (`qs_…`, `qp_…`, `Bearer …`).
- Upload: extensão + magic bytes; 3MF nunca é extraído no disco (zip bomb, path traversal,
  symlink, criptografia, duplicatas checados por streaming). A cópia "uma cor" só regrava
  entradas existentes (extrusor → 1, remove `paint_color`).
- Bind padrão `127.0.0.1`. LAN só com `--allow-lan`/`-Lan`/`--lan`. **Nunca faça port-forward**;
  fora de casa use VPN própria (WireGuard/Tailscale) — Plano §18.3.
- Código de pareamento: 8 caracteres de 30 símbolos (~2³⁹), 10 min, uso único, 10 erros/min.
- Artefato e miniatura são conferidos (sha256) a cada download.
- G-code com troca de filamento (`T1`+) é marcado `TOOL_CHANGE` (erro) na checagem.

## 8. O que está validado e o que não está

Validado (2026-11-05, OrcaSlicer 2.4.2 AppImage, container Ubuntu 24.04, **sem impressora**):

- 89 testes pytest (motor falso, executável substituto que recebe o argv do Orca e árvore de
  perfis **sintética**).
- Perfil automático gerado do Orca real (4 perfis, 0,4 s; reaproveitado em ~0,3 s).
- Fatiamentos reais via API: cubo STL com cada qualidade e filamentos PLA/PETG/ASA/PLA-CF/TPU;
  3MF Bambu sintético com 2 placas, placa única, suportes pintados, multicor → uma cor; servidor
  real (`serve --allow-lan`) com pareamento por código, `capabilities` e fatiamento via `curl`.
- `run-linux.sh` extraindo o AppImage e servindo em LAN; mDNS anunciado e descoberto no container.

**Não validado (INV):**

- Paridade com o QIDI Studio GUI (INV-018); `validatedProfiles` = `[]`.
- 3MF **real** do MakerWorld (INV-019): só sintéticos. Versões futuras do Bambu Studio podem
  mudar o formato.
- Windows nativo (INV-021) e imagem Docker desta versão (INV-020).
- mDNS com o app Android (NSD) numa rede real.
- Nenhum G-code deste serviço foi impresso. Nada aqui libera impressão (P0-01).

## 9. Testes

```bash
cd qiwi-maker/server/slicer-api
python3.12 -m venv .venv && .venv/bin/pip install -r requirements-dev.txt
.venv/bin/python -m pytest -q
```

CI: `.github/workflows/server-ci.yml` (Python 3.12, roda em mudanças de `qiwi-maker/server/**`).

## Licenças

O código do slice-api é do projeto QIWI. O OrcaSlicer e os perfis QIDI/Orca são AGPL-3.0: o
servidor **gera** os perfis Q2 na máquina do usuário a partir da instalação local do Orca; nada
deles é versionado aqui. A imagem Docker baixa o Orca oficial no build (versão e SHA-256
fixados). Antes de distribuir imagens prontas, registre a decisão de licença em ADR.

### Preservar o processo de um projeto 3MF

O app 0.2 consulta a capacidade `project-process-intent` antes de preparar um 3MF
com as configurações portáveis do projeto. Atualize o servidor junto com o app
para esse fluxo. O manifesto multipart aceita `preserveProjectProcess: true`;
clientes antigos que omitem o campo mantêm o comportamento anterior.

A opção aplica camada, primeira camada, paredes, sólidos, preenchimento e suporte
representáveis sobre os presets da QIDI Q2. Ela não pode ser combinada com um
preset explícito de processo/qualidade e não importa macros, temperaturas ou
limites de outra impressora. Suporte escolhido explicitamente pelo usuário tem
prioridade. Valores inválidos são rejeitados em vez de convertidos para classes
genéricas de qualidade. Veja [fidelidade e limites](../../docs/research/print-fidelity-audit.md).
