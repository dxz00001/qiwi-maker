# Build, assinatura e preparação de distribuição

O procedimento prepara arquivos locais. Não publica release, não modifica
visibilidade do repositório e não configura cobrança nem segredos no GitHub.

## Requisitos e verificações

JDK 17, Android SDK 36, Build Tools 35.0.0, Python 3, Node.js e acesso aos
repositórios de dependências. O wrapper fixa o Gradle. Não copie ajustes privados
de proxy, credenciais ou truststores do ambiente de build para o aplicativo.

```bash
python3 scripts/release/prepare_signing.py
# Revisar e commitar as alterações antes do build distribuível.
python3 scripts/release/build.py
```

O primeiro comando cria uma chave RSA 3072/SHA256 em PKCS12, fora do Git, se
nenhuma configuração existir. Execuções seguintes preservam a chave; não há
rotação automática. Uma configuração existente é validada, nunca sobrescrita.
É possível escolher outro diretório privado com `--directory`; o build aceita
`--signing-directory`. Os arquivos e diretório usam permissões 600/700.

O segundo comando exige árvore commitada e passa as senhas apenas no ambiente
do processo filho. Executa verificação completa de idiomas, galeria, testes JVM,
lint das três variantes, APK de testes, APK Release e Android App Bundle. Warnings
de Kotlin/lint/Gradle interrompem as respectivas verificações. Isso não substitui
testes instrumentados nem validação do artefato otimizado.

Saídas: `android/app/build/outputs/apk/release/app-release.apk` e
`android/app/build/outputs/bundle/release/app-release.aab`. Antes da entrega,
verificar assinatura com `apksigner`, versão/revisão, integridade ZIP/alinhamento,
licenças incluídas, instalação e abertura do APK otimizado. Guardar o relatório,
SHA-256 e fontes correspondentes. O AAB destina-se a uma eventual submissão à
loja; gerar o arquivo não significa aprovação ou publicação na Play Store.

## Backup privado e primeira instalação

Guardar `qiwi-release.p12` e `signing.json` juntos em backup seguro e privado.
O JSON contém senhas. Perder a chave pode impedir atualizações futuras. Não
copiar esses arquivos para Git, chat, Issues, logs, ZIP público ou artefato de CI.
`release-certificate.pem` contém somente o certificado público.

O app Release e o app personal antigo usam o mesmo ID `app.qiwi.q2`, mas
certificados diferentes. Android recusa instalar um sobre o outro. Não remova a
instalação antiga antes de exportar a biblioteca e registrar as configurações
que deseja manter. Depois de conferir o backup, a substituição exige remoção
da instalação de teste e instalação do Release; a remoção apaga dados locais.
O debug usa ID separado `app.qiwi.q2.debug`. Atualizações posteriores de Release
devem usar a mesma chave privada e um `versionCode` maior.

## Atualizações pelo QIWI Maker

O canal oficial de atualização direta do QIWI Maker é
`dxz00001/qiwi-maker`, o repositório público do código e das Releases. Gere o primeiro APK preservando a chave de release usada até aqui.

```bash
QIWI_UPDATE_REPOSITORY=dxz00001/qiwi-maker python3 scripts/release/build.py
```

Instale esse APK uma vez como atualização da edição release anterior. Em
versões seguintes, aumente o `versionCode`, use a mesma chave e repita o
build com o mesmo canal. Para a versão 0.3.2 com código 14, por exemplo, a
release pública deve ter a tag `v0.3.2` e um único APK chamado
`QIWI-0.3.2-14.apk`. O GitHub precisa informar o tamanho e o digest SHA-256
do arquivo na API de Releases. Marque a release estável como a mais recente.
Push de código e releases em rascunho ficam fora desse fluxo.

No Android, o usuário recebe aviso dentro do QIWI Maker quando abre o app com
internet. Pode consultar e baixar em **Configurações → Ajuda, licenças e versão → Verificar atualizações**, e depois confirma a
instalação na tela do Android. Na primeira vez o Android pode pedir a
permissão **Permitir desta fonte**. O QIWI Maker confere tamanho, SHA-256,
pacote, versão e certificado do APK antes de abrir o instalador.

O canal é opcional e exclusivo do APK release distribuído diretamente.
Para gerar uma edição para loja, rode o build sem `QIWI_UPDATE_REPOSITORY`
para produzir o AAB sem permissão de instalar pacotes. Debug e personal não
oferecem o atualizador. A primeira release precisa estar publicada em
`dxz00001/qiwi-maker` para a consulta funcionar.
