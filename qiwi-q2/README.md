# QIWI Maker

<img src="docs/brand/qiwi-maker.webp" alt="Logo do QIWI Maker" width="144">

App Android independente para a impressora 3D **QIDI Q2**: biblioteca de modelos, importação por Compartilhar/arquivo, preparo, pré-voo de G-code e acompanhamento da impressora na rede local, sem conta do fabricante. Inspirado na ergonomia do Bambu Handy, com identidade própria.

O código original usa a licença [MIT](LICENSE). Os componentes de terceiros
mantêm suas [licenças e avisos](THIRD_PARTY_NOTICES.md). Consulte a
[política de privacidade](docs/release/privacy-policy.md) para entender os dados
usados pelo app.

QIWI Maker não é afiliado à QIDI Tech, Bambu Lab, MakerWorld ou Creality.

## Estrutura

```
qiwi-q2/
  core/model                    tipos de domínio (JVM puro)
  core/domain                   política de operação, aprovação, pré-voo de G-code,
                                Slice Router, parser de links, inspeção STL/3MF
  integration/printer-moonraker adaptador Moonraker/QIDI + simulador rotulado
  tools/q2-probe                CLI de sondagem SOMENTE LEITURA da Q2
  android/app                   app Compose (3 abas: Explorar / Impressora / Eu)
  server/slicer-api             servidor pessoal de fatiamento (FastAPI + OrcaSlicer CLI)
  scripts/fake_moonraker.py     Moonraker falso para desenvolvimento
  docs/                         marca e documentação do projeto
```

## Obter o APK

Os APKs assinados estão no canal oficial do projeto. [Releases do QIWI Maker](https://github.com/dxz00001/qiwi-maker/releases) A assinatura privada de distribuição é diferente da assinatura
pública de teste usada por debug/personal. Consulte o
[procedimento de distribuição e migração](docs/release/local-release.md).
O build local funciona independentemente da disponibilidade do GitHub Actions.

## Compilar

Requisitos: JDK 17 e Android SDK 36 com Build Tools 35.0.0 para o app.

```bash
./gradlew :core:model:test :core:domain:test :integration:printer-moonraker:test   # JVM, sem SDK
./gradlew :android:app:assembleDebug                                              # requer Android SDK
```

Sem Android SDK o módulo do app é omitido automaticamente (ADR-013).

Para preparar a assinatura privada e executar os checks de uma distribuição:

```bash
python3 scripts/release/prepare_signing.py
python3 scripts/release/build.py
```

A chave e suas senhas ficam em diretório privado fora do Git. Faça backup seguro;
nunca inclua esses arquivos em Issues, artefatos públicos ou pacotes de código.

## Testar a conexão com a Q2 (somente leitura)

```bash
./gradlew :tools:q2-probe:installDist
tools/q2-probe/build/install/q2-probe/bin/q2-probe 192.168.x.y --out q2-probe.json
```

Faz apenas GETs e uma consulta de status; nunca envia, inicia, aquece ou move. Porta padrão 7125. Se você criou uma chave de API no Fluidd, exporte `QIWI_MOONRAKER_API_KEY`. Revise o JSON antes de compartilhar (contém seu IP local).

Sem impressora: `python3 scripts/fake_moonraker.py --state printing` e aponte o app/sonda para `127.0.0.1` (no emulador Android, `10.0.2.2`).

## Documentação

- [Licenças e avisos de terceiros](THIRD_PARTY_NOTICES.md)
- [Política de privacidade](docs/release/privacy-policy.md)
- [Distribuição e atualizações](docs/release/local-release.md)
