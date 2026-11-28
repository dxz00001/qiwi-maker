# profiles/ — perfis QIDI Q2 PRÓPRIOS (opcional)

Esta pasta fica **vazia no repositório** e normalmente continua vazia: o servidor gera sozinho
os perfis `qidi-q2`, `qidi-q2-0.2`, `qidi-q2-0.6` e `qidi-q2-0.8` a partir dos perfis Qidi que
vêm dentro do OrcaSlicer (ver README do serviço, seção 3). Eles ficam no diretório de dados
(`<dados>/auto-profiles/`), não aqui.

Use esta pasta só se quiser um perfil seu (por exemplo, exportado do QIDI Studio com
`tools/flatten_qidi_profile.py --orca-compat`). Um perfil aqui com o **mesmo id** de um
automático tem prioridade sobre ele.

Os perfis do QIDI Studio e do OrcaSlicer são **AGPL-3.0**; o QIWI não versiona cópias deles.

Layout esperado (um diretório por `profileId`):

```
profiles/
  qidi-q2/
    machine/<nome>.json      # preset de máquina ACHATADO (sem "inherits")
    process/<nome>.json      # um ou mais presets de processo achatados
    filament/<nome>.json     # um ou mais presets de filamento achatados
    qiwi-profile.json        # opcional, ver abaixo
    flatten-report.json      # gerado pela ferramenta (origem + sha256 de cada arquivo)
```

`qiwi-profile.json` (todos os campos opcionais):

```json
{
  "defaultBedType": "Textured PEI Plate",
  "defaultProcess": "0.20mm Standard @Q2",
  "defaultFilament": "QIDI PLA Rapido @Qidi Q2 0.4 nozzle",
  "qualityPresets": {"strong": "0.20mm Meu Resistente"}
}
```

Regras verificadas pelo servidor:

- `type` = `machine` / `process` / `filament` e `from` = `system`, `User` ou `user`
  (exigência do OrcaSlicer 2.4.2 CLI).
- Sem `inherits` (o CLI não resolve a cadeia de herança a partir de arquivos soltos).
- `printer_model` da máquina = `Q2` (QIDI Studio) ou `Qidi Q2` (perfil Qidi empacotado no Orca).
- Incompatibilidades conhecidas QIDI Studio → Orca 2.4.2 são apontadas em `/v1/capabilities`.

No Docker a pasta é montada **somente leitura** em `/profiles`.
