# QIWI Maker para Android

APKs de teste do fatiamento local para a QIDI Q2.

- [QIWI Maker com Orca](QIWI-Maker-Orca-debug.apk), para Android 9 ou superior em ARM64.
- [QIWI Maker com Kiri](QIWI-Maker-Kiri-debug.apk).

Os cartões das versões exibem o tempo e o consumo do catálogo quando informados. No preparo, os cartões de Tempo e Filamento exibem traços até que os dados do arquivo fatiado estejam disponíveis.

A espessura padrão do topo no Kiri é preservada em camadas finas quando o projeto não define o fechamento. A leitura do G-code aplica o fluxo ao calcular a extrusão e mantém o tempo total quando declarado. O Orca apresenta a confirmação experimental no botão de preparo quando ela é a única pendência do arquivo.

O verificador prefere os totais de comprimento e peso do cabeçalho do QIDI Studio quando esses dados estão disponíveis. A estimativa de cada fatiador continua baseada nos dados do arquivo selecionado.

O Orca apresenta tempo e filamento assim que os metadados do fatiamento estão disponíveis. A verificação continua antes de permitir o envio. A importação de arquivos locais está na tela inicial. O Orca usa parâmetros portáveis de suporte do projeto quando informados.

Os G-codes fatiados no celular incluem a miniatura ColPic para o painel da QIDI Q2 e a miniatura PNG para o Moonraker. Incluem também o tempo e o consumo calculados no fatiamento.

## Perfis e preparo

O comando Imprimir para os motores locais inclui a autorização do arquivo preparado pelo app e aprovado no pré-voo. O Orca permanece experimental. O perfil de vaso explícito é repassado ao Orca. O Kiri usa o modo vaso com subida por camadas.

## Catálogo

Puxe para atualizar mesmo após uma consulta recente. Se a consulta durar mais de quatro segundos, o indicador se recolhe e a atualização continua em segundo plano. O aplicativo prioriza fotos visíveis e antecipa duas miniaturas após a rolagem.

## Compilação otimizada

Use `-PqiwiOptimizeTests=true` ao montar as variantes debug e orcaDebug. A edição Orca exige o pacote de motor indicado no código-fonte. As duas edições mantêm os respectivos identificadores e assinaturas de teste.

O aplicativo reaproveita fatiamentos locais após conferir a integridade do modelo e do G-code. Selecionar outro motor, perfil, material ou placa produz uma chave diferente.

## Código-fonte

- [Aplicativo e scripts de build](QIWI-Maker-Orca-fonte.zip)
- [Ponte nativa e receitas do OrcaMicro 2ee65f9](OrcaMicro-2ee65f9-source.tar.gz)
- [OrcaSlicer eef7710, fonte do motor](https://codeload.github.com/OrcaSlicer/OrcaSlicer/tar.gz/eef7710cb102fdb51a9bcdbd9efd61047f44774a)
- [SHA-256 dos arquivos](SHA256SUMS.txt)

## Estimativas

Os números da placa local aparecem durante a verificação. O Kiri estima movimentos pela trajetória e velocidades programadas, com acelerações aproximadas da Q2 e velocidade nominal de canto de 5 mm/s. Aquecimento e rotinas do firmware podem alterar a duração real. Em modos não cobertos, vale a estimativa do motor. Para executar os testes da ponte, use node scripts/local-slicer-check/estimate-check.mjs.
