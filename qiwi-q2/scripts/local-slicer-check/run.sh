#!/usr/bin/env bash
# Validação real do fatiador do celular, de ponta a ponta, sem Android SDK:
#  1) testes JVM da lógica pura do app + checagem de tipos das classes Android (android-all);
#  2) exporta o perfil Q2LocalProfile (JSON) e um 3MF→STL convertido pelo MeshInput do app;
#  3) roda a MESMA ponte (assets/slicer-local) num Chromium headless (Playwright) e grava o G-code;
#  4) passa todos os G-codes pelo pré-voo real (RealGcodeCorpusTest do :core:domain).
# Requer Node 20+ com `playwright` resolvível e JDK 17+.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
repo="$(cd "$here/../.." && pwd)"
out="${1:-$here/build/gcode}"
cd "$repo"
./gradlew -q :core:model:jar :core:domain:jar
./gradlew -q -p "$here/jvm" test compileAndroidCheckKotlin dumpProfiles
rm -rf "$out"
node "$here/run-check.mjs" --profiles "$here/jvm/build/profiles" --out "$out"
QIWI_REAL_GCODE_DIR="$out" ./gradlew :core:domain:test --tests '*RealGcodeCorpus*' --rerun-tasks -i \
  | grep -E 'passed=|FAILED|BUILD'

# 5) Opcional: corpus por site/produtor (CORPUS=<dir>; arquivos reais em <dir>/real NÃO versionados).
if [ -n "${CORPUS:-}" ]; then
  LC_ALL=C.UTF-8 ./gradlew -q -p "$here/jvm" dumpCorpus -Pcorpus="$CORPUS" -Pout="$CORPUS/out"
  rm -rf "${CORPUS:?}/gcode"
  node "$here/run-check.mjs" --profiles "$here/jvm/build/profiles" --manifest "$CORPUS/out/manifest.json" \
    --out "$CORPUS/gcode" --timeout 400000 | grep -v 'ponte pronta' || true
  QIWI_REAL_GCODE_DIR="$CORPUS/gcode" ./gradlew :core:domain:test --tests '*RealGcodeCorpus*' --rerun-tasks -i \
    > "$CORPUS/preflight.log" 2>&1 || true
  node "$here/corpus-table.mjs" "$CORPUS/out/manifest.json" "$CORPUS/gcode" "$CORPUS/preflight.log" > "$CORPUS/tabela.md"
  echo "tabela em $CORPUS/tabela.md"
fi
