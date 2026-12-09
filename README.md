# miniWEB

**Player offline de jogos web (HTML5) para Android.** Cada jogo é um arquivo `.web`, um `.zip` com o `index.html`. Ele abre direto do launcher (Cocoon, ES-DE) ou da biblioteca do próprio app, sem servidor, sem internet e sem importar o jogo para dentro do app.

*English: offline HTML5 game player for Android. A game is a `.web` file (a renamed `.zip`). It opens from emulation frontends (Cocoon, ES-DE) or from the built-in library. It includes gamepad support (Gamepad API), saves exported to files, cover art and per-game settings.*

## Recursos
- **Abre pelo launcher**: intent `VIEW` com `content://` ou o caminho do arquivo (`-e path`).
- **Controle**: os botões e analógicos do aparelho viram um controle na API Gamepad do navegador (mapeamento padrão Xbox). Perfis de teclado servem para jogos que só usam teclado.
- **Saves em arquivo**: `localStorage` e IndexedDB do jogo são exportados para `<jogo>.sav.json` ao sair, ao pausar e a cada minuto. Eles são restaurados ao abrir, então dá para sincronizar (Syncthing) e reinstalar sem perder o progresso.
- **Biblioteca**: pastas de jogos (com subpastas), busca, grade ou lista, ordenação.
- **Capas**: imagem com o mesmo nome do jogo, imagens de dentro do jogo (é possível escolher qual), ícones padrão dos motores e foto automática da tela.
- **Adicionar por URL**: a partir da página do jogo (ex.: itch.io), o app acha o jogo, grava os arquivos enquanto você joga um pouco, completa o que faltar e gera o `.web`. Dá também para compartilhar o link do navegador para o miniWEB.
- **Por jogo** (segurar o jogo na biblioteca): perfil de controle, controle virtual, orientação, capa, apagar save.
- **Sair**: Voltar duas vezes ou Select+Start por 1 s, sempre salvando.
- `.gz` e `.br` servidos descomprimidos (Unity WebGL comprimido).

## Formato `.web`
Um `.zip` renomeado. O player usa o `index.html` mais raso. Opcionalmente, um `miniweb.json` ao lado dele:

```json
{"gamepad": true, "orientacao": "paisagem", "capa": "capa.png", "teclado": {"A": "Space", "DPAD_UP": "ArrowUp"}}
```

## Segurança
- O jogo roda numa WebView **sem acesso à rede** (`setBlockNetworkLoads`) e sem acesso a arquivos do aparelho. Ele só enxerga o conteúdo do `.web`, servido pelo app numa origem própria por jogo (`https://g<hash>.miniweb.local/`).
- A permissão de internet existe só para "Adicionar por URL".
- "Acesso a todos os arquivos" serve para ler as pastas de jogos e gravar os saves onde você escolher.

## Compatibilidade
- Android 7.0 (API 24) ou mais novo. Usa a WebView do sistema.
- Funciona com jogos HTML5 estáticos (GDevelop testado; Construct, Phaser, PICO-8, RPG Maker MV/MZ, Godot 3 etc. devem funcionar).
- **Godot 4 com threads não funciona**: a WebView do Android não libera `SharedArrayBuffer`. Use o export single-threaded.
- Jogos que dependem de servidor ou internet não funcionam offline.

## Cocoon
O arquivo `web.yaml` define a plataforma **Web** (pasta `web`), com o miniWEB como player.

## Compilar
Sem Gradle: `aapt2`, `javac`, `d8`, `zipalign`, `apksigner`. Requisitos (Homebrew no macOS): `openjdk@17` e `android-commandlinetools` com `build-tools;35.0.0` e `platforms;android-35`.

```bash
./build.sh build
```

O APK sai em `build/miniWEB.apk`. Sem configuração, o script assina com a chave de debug do Android.

## Ferramentas
- `tools/baixar_web.py <url> <pasta> --web Jogo.web`: baixa um jogo publicado (endereço do iframe) e gera o `.web`.
- `tools/teste/`: jogo de teste que verifica `.gz`/`.br`, saves (localStorage + IndexedDB), bloqueio de rede e teclas (`adb logcat | grep TESTE`).

## Licença
MIT (veja `LICENSE`). Inclui o decodificador Brotli do Google (MIT, `LICENSE-brotli.txt`). Os jogos pertencem aos seus autores: use cópias offline só para uso pessoal.

Projeto pessoal do miniLAB, feito com a ajuda do Claude Code.
