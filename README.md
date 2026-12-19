# MotoristaConta Leitor (Uber/99)

App Android que lê as notificações da Uber Driver e da 99 Motorista e registra os ganhos das corridas para o MotoristaConta. Modo observação ligado por padrão (só registra, não envia).

## Auto-atualização
Ao abrir (e pelo botão **Verificar atualização**), o app busca
`https://raw.githubusercontent.com/wtozetto/motoristaconta-leitor/main/version.json`.
Se `versionCode` for maior que o instalado, mostra as notas e, ao tocar em
**Atualizar**, baixa o APK de `apkUrl` e abre o instalador do Android
(pode pedir a permissão "instalar apps desconhecidos" na primeira vez).

## Como publicar uma nova versão
1. Suba `versionCode` e `versionName` em `app/build.sh` (e o texto "Versão x.y" em `MainActivity.kt`).
2. Gere o APK: `bash app/build.sh` → sai em `~/workspace/your_files/motoristaconta-leitor.apk`, assinado com a mesma chave debug (obrigatório ser a mesma chave, senão o Android recusa atualizar por cima).
3. Crie uma release no GitHub (repo `wtozetto/motoristaconta-leitor`) com tag `vX.Y` e anexe o arquivo com o nome exato `motoristaconta-leitor.apk`.
4. Atualize `version.json` na raiz do repo (branch `main`) com o novo `versionCode`, `versionName`, `apkUrl` (pode manter o link `releases/latest/download/...`) e `notas` curtas.
5. Faça commit/push do `version.json`. A partir daí, os apps instalados detectam a atualização ao abrir.

## Estrutura
- `app/` — código Kotlin (sem AndroidX) e `build.sh` (kotlinc + d8 + aapt2 + apksigner)
- `version.json` — manifesto de atualização lido pelo app
- `especificacao-leitor-notificacoes.md` — especificação original
