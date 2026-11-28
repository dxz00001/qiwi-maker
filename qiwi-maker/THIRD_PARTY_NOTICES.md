# Avisos de terceiros

QIWI Maker é um projeto **independente**, sem afiliação com QIDI Tech, Bambu Lab, MakerWorld, Creality ou Printables. Os nomes são citados apenas para indicar compatibilidade.

O código original do QIWI Maker é disponibilizado sob MIT, Copyright (c) 2026 Rahdixz.
A licença do projeto não substitui as licenças dos componentes de terceiros.

## Bibliotecas Android/JVM distribuídas no app

AndroidX (incluindo WebKit, ExifInterface, WorkManager e ProfileInstaller),
Jetpack Compose/Material 3, Kotlin stdlib, kotlinx.coroutines/serialization,
OkHttp/Okio, Java annotations, JSpecify e ListenableFuture usam Apache-2.0.
As **76 coordenadas resolvidas**, versões e fontes verificadas constam em
[`docs/release/third-party/android-dependencies.json`](docs/release/third-party/android-dependencies.json).
O APK fornece `assets/third-party/NOTICE.txt` e o texto integral
`LICENSE-APACHE-2.0.txt`.

A Public Suffix List embutida pelo OkHttp 4.12.0 usa **MPL-2.0** separadamente.
Seu aviso original, licença integral e fonte textual das regras efetivamente
distribuídas estão em `assets/third-party/NOTICE.txt`, `LICENSE-MPL-2.0.txt` e
`public-suffix-list.dat`. A fonte foi decodificada do JAR sem alterar as regras;
não depende da lista mutável disponível na internet.

## Fatiador JavaScript distribuído no app

Kiri:Moto/GridSpace e dependências têm licenças MIT, ISC, BSD, Boost,
Apache-2.0 e Zlib. Versões, origens e textos constam em
`android/app/src/main/assets/slicer-local/LICENSE-NOTICE.txt` e
`assets/third-party/SLICER-SUPPLEMENT.txt`. O suplemento preserva textos
integrais de Clipper/JSPoly/JSBN, pngjs e seus componentes prebundled,
e a licença do motor C QuickJS, além da licença de seu wrapper.
Os textos são embarcados no APK e acessíveis em Ajuda e sobre → Ver licenças
completas. O inventário e as fontes estão detalhados em
[`docs/release/license-distribution.md`](docs/release/license-distribution.md).

## Dependências de teste (não distribuídas)
JUnit 4 (EPL-1.0), JUnit 5 (EPL-2.0), OkHttp MockWebServer (Apache-2.0).

## Dependências do servidor `slice-api` (Python, roda no PC do usuário)
FastAPI, Starlette, Pydantic, python-multipart e Uvicorn (MIT/BSD); qrcode (BSD); ifaddr (MIT); python-zeroconf (LGPL-2.1-or-later, usado como biblioteca sem modificação, só para o anúncio mDNS opcional).

## Referências técnicas consultadas (não incorporadas)
- Moonraker (GPL-3.0) e fork QIDI_Q2: documentação e código lidos para descrever a API; nenhum código copiado.
- QIDIStudio e OrcaSlicer (AGPL-3.0): valores de referência dos perfis Q2 citados em docs, sem código de fatiador copiado. A arte Q2 incorporada do QIDIStudio está descrita separadamente abaixo. O servidor `slice-api` invoca o OrcaSlicer como processo separado e, na máquina do usuário, gera perfis Q2 a partir dos perfis Qidi da instalação local do Orca (nada disso é versionado). O APK não distribui esses executáveis. Uma distribuição que os inclua precisa fornecer suas licenças, fontes correspondentes, alterações e scripts de compilação conforme as condições AGPL aplicáveis.

## Imagem de identificação da QIDI Q2 (AGPL-3.0)

`android/app/src/main/res/drawable-nodpi/qidi_q2_product.png` é o PNG original,
sem alterações, de `QIDITECH/QIDIStudio`, revisão
`21d47457919212b8af3f97705716c261b97be559`, caminho
`resources/web/homepage3/img/printer_q2.png`, blob Git
`67493e4e9f2d6d6fc3eb6e10723f435dac654c6b` (64.392 bytes).
O README e LICENSE upstream declaram AGPL-3.0. Não é o arquivo fechado da loja
QIDI e não está sob a licença MIT do código próprio. Fonte PNG, atribuição e
licença integral são distribuídas com o projeto; os avisos/licença também ficam
no APK em `assets/qidi-artwork` e em Ajuda e sobre → Ver licenças completas.
A fonte original está disponível em
https://github.com/QIDITECH/QIDIStudio/blob/21d47457919212b8af3f97705716c261b97be559/resources/web/homepage3/img/printer_q2.png.
A inclusão identifica compatibilidade, sem afiliação ou direito adicional de marca.
A fonte PNG e a licença têm identidades verificáveis; a licença da imagem não
concede direitos de marca. O inventário técnico não é uma garantia jurídica
universal nem uma autorização para redistribuir outros arquivos do QIDIStudio.

## Marca
O logotipo oficial do QIWI Maker está em `docs/brand/qiwi-maker.webp`. Os
recursos do ícone adaptativo do Android são gerados a partir dessa arte.
