# Auditoria de ícones

Regra: **Material Rounded** para o comum (voltar, fechar, mais, buscar, favorito, configurações, avisos…) e **vetores próprios** (`ui/components/DomainIcons.kt`: traço 2 dp, pontas e junções arredondadas, grade 24, cor do tema) para o que é do domínio de impressão 3D. Marcas das fontes: `SourceMark` (cor + inicial, sem copiar logotipos). Nenhum emoji.

Imagem de contato (todas as peças próprias, escuro/selecionado/claro e tamanhos reais, marcas e ícone de notificação): `/tmp/claude-0/-home-user-ilhand/bbf6bd98-c65b-58c7-87fd-34be854f2266/scratchpad/icons/contact.png` (gerada de `DomainIcons.PATHS` por `contact.py`/`shot.mjs` na mesma pasta; o contato não inclui os ícones Material, que não dá para rasterizar fora do Android).

## Conjunto próprio (DomainIcons)

Nozzle (bico) · Bed (mesa) · Chamber (câmara) · Spool (bobina) · Box (QIDI Box) · Print3D (impressora 3D, também aba Impressora: contorno quando inativa, com preenchimento suave quando ativa) · Layers (camadas / G-code) · Slice (preparar) · Cube (modelo 3D) · Cloud (nuvem) · Computer (meu PC) · Phone (este celular) · Camera · Fan (ventoinha) · Heat (calor).

## Inventário: arquivo × ícone antigo × novo

| Arquivo | Ícone antigo | Novo |
|---|---|---|
| ui/components/QiwiIcons.kt | Nozzle/Bed/Chamber (vetores soltos) | `DomainIcons.Nozzle/Bed/Chamber` |
| ui/components/QiwiIcons.kt | Spool = `Rounded.Album` (disco de música) | `DomainIcons.Spool` |
| ui/components/QiwiIcons.kt (aba Impressora) | `Rounded.Print`/`Outlined.Print` (impressora de papel) | `DomainIcons.print3d(selected)` |
| ui/prepare/PrepareWhere.kt | `Cloud`, `Computer`, `PhoneAndroid` | `DomainIcons.Cloud/Computer/Phone` |
| ui/prepare/PrepareWhere.kt | `AutoAwesome` (brilhos) | `Rounded.Tune` (automático) |
| ui/me/WherePrepare.kt | `PhoneAndroid` | `DomainIcons.Phone` |
| ui/me/MeScreens.kt "Onde preparar" | `Rounded.Build` (chave inglesa) | `DomainIcons.Slice` |
| ui/me/MeScreens.kt "Histórico" | `Rounded.DateRange` (calendário) | `Rounded.History` |
| ui/me/MeScreens.kt "Fila (enviados)" | `AutoMirrored.Send` (avião de papel) | `Rounded.Upload` |
| ui/me/MeScreens.kt "Coleções" | `AutoMirrored.List` | `Rounded.Folder` |
| ui/me/MeScreens.kt "Recentes" | `Rounded.Refresh` | `Rounded.Schedule` |
| ui/me/MeScreens.kt capas vazias | `AutoMirrored.List` | `DomainIcons.Cube` / `Folder` / `Layers` (G-code) |
| ui/me/MeScreens.kt "Filamentos" | `QiwiIcons.Spool` (Album) | `DomainIcons.Spool` |
| ui/models/ModelThumb.kt | modelo = `Build`, link = `Share`, G-code = `List` | `DomainIcons.Cube`, `Rounded.Link`, `DomainIcons.Layers` |
| ui/models/ModelComponents.kt (importar) | `Add`, `Create` (lápis), `Search`, `Share` | `UploadFile`, `Link`, `OpenInBrowser` ×2 |
| ui/devices/PrinterDetailScreen.kt | ventoinha `Air`, `DateRange`, `AutoMirrored.List` | `DomainIcons.Fan`, `History`, `Folder` |
| ui/models/CatalogFeedUi.kt, ExploreUi.kt | placeholder de cartão sem foto = seta de download | `DomainIcons.Cube` |
| ui/me/CatalogSettings.kt (fontes) | só texto | `SourceMark` (cor + inicial) |
| ui/components/Design.kt (estados vazios) | desenhos soltos | `EmptyIllustration` único estilo (impressora com "+", caixa aberta, busca, histórico, bobina, sem internet, site com erro, filamento) |

## Mantidos (Material Rounded, consistentes)

Voltar/avançar/fechar/mais/atualizar/buscar/adicionar/editar/excluir/informação/aviso/bloqueio/compartilhar/curtir (`Favorite`/`FavoriteBorder`)/configurações/casa dos eixos/setas dos eixos/play/pausa/parar/download (contador de baixados)/lâmpada (luz)/explorar (bússola)/perfil (`AccountCircle`)/check. Ícone de notificação (`drawable-*/ic_stat_qiwi.png`): logotipo QIWI monocromático, conferido (nítido, sem texto).
