<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/logo-dark.svg">
    <img src="docs/logo.svg" width="420" alt="miniWEB">
  </picture>
</p>

# miniWEB

**Player offline de jogos web (HTML5 e Flash) para Android.** Cada jogo é um arquivo `.web`, um `.zip` com o `index.html`, ou um `.swf` (Flash, que roda no [Ruffle](https://ruffle.rs/) embutido). Ele abre direto do launcher (Cocoon, ES-DE) ou da biblioteca do próprio app, sem servidor, sem internet e sem importar o jogo para dentro do app.

*English: offline HTML5 and Flash game player for Android. A game is a `.web` file (a renamed `.zip`) or a `.swf` (played with the bundled Ruffle emulator). It opens from emulation frontends (Cocoon, ES-DE) or from the built-in library. It includes gamepad support (Gamepad API), saves exported to files, cover art and per-game settings.*

## Recursos
- **Abre pelo launcher**: intent `VIEW` com `content://` ou o caminho do arquivo (`-e path`).
- **Controle**: os botões e analógicos do aparelho viram um controle na API Gamepad do navegador (mapeamento padrão Xbox). Perfis de teclado servem para jogos que só usam teclado (o direcional também vale quando chega como eixo). As teclas enviadas ao jogo levam o código físico da tecla (o `code` do navegador): sem ele, o Ruffle ignorava a soltura de uma tecla depois de duas teclas apertadas juntas (por exemplo, numa diagonal do direcional), e o personagem seguia andando sozinho.
- **Registro de depuração** (Configurações → Avançado): grava as entradas brutas do controle (por aparelho, incluindo os eixos), as teclas enviadas ao jogo, as teclas que chegam à página, erros da página, a queda da WebView e travamentos do app, e mostra no jogo um painel ao vivo com o que está apertado. "Exportar" salva um `.txt` na pasta Download com o aparelho, os controles e o registro, para anexar a um relato de problema.
- **Jogos Flash (`.swf`)**: rodam no Ruffle, embutido no APK. Arquivos ao lado do `.swf` (outros `.swf`, `.xml`, sons) são servidos também, para jogos de vários arquivos. Teclas padrão: direcional = setas, B = espaço, X = Z, Y = X, Start = Enter, L1 = Shift, R1 = Ctrl. Um `.web` sem `index.html` e com um `.swf` dentro também abre no Ruffle.
- **Jogos Shockwave (Director: `.dcr`, `.dir`, `.dxr`)**: rodam no [DirPlayer](https://github.com/igorlira/dirplayer-rs), emulador do Shockwave Player em WebAssembly, embutido no APK. O DirPlayer não escala o palco, então a página ajusta a largura do viewport para o palco caber na tela (as coordenadas do toque e do cursor continuam certas). Um `.web` sem `index.html` e com um `.dcr` dentro também abre no DirPlayer. Membros Flash dentro de filmes Director ainda não rodam (o fork do Ruffle que o DirPlayer usa para eles fica de fora, ~13 MB).
- **Memória do Flash em aparelhos de 32 bits**: em muitos portáteis Android (Retroid Pocket Classic, AYN Thor) o WebView do sistema roda a página do jogo em 32 bits, mesmo com o app em 64. Sem limite declarado, cada aumento da memória do Ruffle precisava achar um bloco contínuo novo e falhava em jogos pesados ("Something went wrong", `RuntimeError: unreachable`, ou o jogo parado antes da fase). O build declara um máximo de 2 GB no `.wasm` do Ruffle (`tools/ruffle-memory-max.py`), e o navegador reserva o espaço logo ao abrir.
- **Cursor no analógico**: em jogos de mouse (quase todo jogo Flash), o analógico move um cursor; A (se o perfil não usar o A) ou R2 clica. Ligado sozinho nos jogos Flash; dá para ligar em qualquer jogo nas configurações do jogo. O teclado virtual do Ruffle fica desligado (o clique do cursor o abria e ele tomava o direcional).
- **Identidade do jogo**: save, configurações, capa e "jogado em" ficam guardados por uma chave do conteúdo do jogo (ou pelo `id` do `miniweb.json`), não pelo nome: renomear ou mover o arquivo não perde nada. Dados das versões até a 0.8 (guardados pelo nome) são migrados sozinhos.
- **Savestates (Flash)**: no menu de pausa, **Salvar estado** e **Carregar estado**, com 3 slots (miniatura, data e hora). Um estado volta o jogo inteiro àquele instante, em qualquer jogo Flash e em qualquer tela, inclusive no meio da fase. Cada estado vira um arquivo ao lado do save, `<nome>.state1` a `.state3`, com a miniatura `<nome>.state1.png` (o padrão do RetroArch). Assim ele sobrevive ao fechar o jogo e vai pelo Syncthing, e o mesmo arquivo abre em qualquer aparelho com a mesma versão do Ruffle. Funciona com o Ruffle original: `assets/miniweb/savestate.js` guarda a memória do Ruffle (WebAssembly) e descreve cada objeto JS que ele usa. Numa página nova, os objetos criados na inicialização caem nas mesmas posições e são reaproveitados, e os objetos WebGL (buffers, texturas, shaders) e os buffers de áudio são recriados com o conteúdo. Dentro da mesma sessão o estado também fica na memória, e carregar é instantâneo. Formato em [docs/formats.md](docs/formats.md).
- **Saves em arquivo**: `localStorage` e IndexedDB do jogo (e os SharedObjects do Flash) são exportados para um `.sav` (JSON; os `.sav.json` antigos são renomeados sozinhos) ao sair, ao pausar e a cada minuto. Eles são restaurados ao abrir, então dá para sincronizar (Syncthing) e reinstalar sem perder o progresso.
- **Biblioteca**: barra de lojas no topo (**Descobrir**, **Biblioteca**, **Flashpoint**; rola se não couber), com o botão de ordenar e filtrar à esquerda e busca e menu à direita. O menu lateral esquerdo ordena (nome, jogados, adicionados), filtra (todos, favoritos, instalados; Flash ou HTML5) e muda a exibição (grade grande, pequena ou lista). O menu lateral direito tem adicionar jogos, configurações, pastas, controles, saves, baixar por URL, ajuda e sobre. Descobrir mostra continuar jogando, favoritos, mais jogados e adicionados recentemente. Pastas de jogos com subpastas.
- **Página do jogo**: capa em destaque, Jogar, favorito, configurações, capa e lixeira; compatibilidade (Flash/HTML5 e motor detectado, cursor, teclado, controle); "Sobre" (campo `description` do `miniweb.json`) e informações: tempo de jogo, último acesso, tamanho, save, arquivo.
- **Capas**: imagem com o mesmo nome do jogo, imagens de dentro do jogo (é possível escolher qual), arte do [miniWEB-art](https://github.com/victoriemini/miniWEB-art) (logo sobre o fundo, para os jogos que o miniWEB-db lista), logo do Flashpoint, ícones padrão dos motores e foto automática da tela.
- **Flashpoint (Cartoon Network)**: aba **Flashpoint** com 874 jogos do Cartoon Network (679 Flash e 195 Shockwave) preservados pelo [Flashpoint Archive](https://flashpointarchive.org/). Na página do jogo, **Instalar** baixa o zip do jogo dos servidores do Flashpoint (um download por vez, com checksum SHA-256 conferido) e depois **Jogar** abre no Ruffle (Flash) ou no DirPlayer (Shockwave). O jogo roda no endereço original (por exemplo `http://www.cartoonnetwork.com/...`), servido de dentro do zip: passa pelos "sitelocks" e acha os arquivos extras que carrega do próprio site, que é o que fazia `.swf` soltos pararem na 1ª tela. O jogo instalado vira `<Título>.web` na primeira pasta de jogos (um arquivo só, que frontends também reconhecem) e aparece na Biblioteca. A lista mostra o logo de cada jogo (do servidor de imagens do Flashpoint) antes de instalar, e a página traz as notas do Flashpoint. Alguns zips vêm incompletos (o Flashpoint completa com o acervo online "Legacy"): o miniWEB faz o mesmo na 1ª vez que o jogo pede um arquivo que falta e depois o incorpora ao `.web`, que passa a rodar offline.
- **Adicionar por URL**: a partir da página do jogo (ex.: itch.io), o app acha o jogo, grava os arquivos enquanto você joga um pouco, completa o que faltar e gera o `.web`. Dá também para compartilhar o link do navegador para o miniWEB.
- **Feito para controle**: D-pad e botão A navegam por tudo; títulos compridos correm como letreiro. Na biblioteca: **A** abre a página do jogo (lá, A de novo joga), **Y** opções rápidas, **X** buscar, **L/R** troca de aba, **Select** ordenar e exibir, **Start** configurações (com barra de dicas quando há controle).
- **Menu de pausa** (Voltar durante o jogo): continuar, salvar agora, usar a tela atual como capa, recarregar, sair. Enquanto o menu está aberto, o jogo pausa de verdade: o áudio (WebAudio e `<audio>`) é suspenso e o `requestAnimationFrame` é segurado.
- **Configurações em páginas**: Pastas de jogos, Controles, Saves, Configurações avançadas (idioma, caminhos personalizados, cache de capas, backup) e Sobre.
- **Idioma**: a interface segue o idioma do aparelho (português ou inglês; outros idiomas caem no inglês). Dá para fixar um idioma em Configurações avançadas → Idioma.
- **Backup**: exporta e importa configurações, perfis, ajustes por jogo, capas escolhidas e saves da pasta de dados (`/sdcard/miniWEB-backup`). O assistente oferece restaurar ao reinstalar.
- **Por jogo** (página do jogo, ou segurar/Y na biblioteca): favorito, perfil de controle, controle virtual, cursor, orientação, capa, apagar save. O tempo de jogo é contado só com o jogo aberto e fora do menu de pausa.
- **Sair**: pelo menu de pausa (com confirmação, que dá para desligar em Configurações avançadas → Confirmar antes de sair) ou Select+Start por 1 s, sempre salvando. Em jogos com patch que dá função própria a Start e Select (como o Fight-O-Sphere), só pelo menu de pausa. Aberto pelo Cocoon/ES-DE, o player sai também dos recentes, para o launcher não achá-lo "já aberto" na próxima vez.
- `.gz` e `.br` servidos descomprimidos (Unity WebGL comprimido).
- **Patches de jogo** (`assets/patches/<id do Flashpoint>/`): melhorias que o app aplica ao servir o jogo, sem mudar o arquivo do jogo. Cada pacote liga e desliga inteiro ou por opção nas configurações do jogo (seção "Patches"). O primeiro é o **Fight-O-Sphere** (Adventure Time):
  - **Tela responsiva**: ocupa qualquer proporção de 16:9 a 1:1 (testado em 16:9, 4:3, 1240x1080 e 1:1), com o placar preso ao topo, mesmo se a tela mudar de tamanho durante a fase.
  - **Navegação só com o controle**: destaque amarelo em todos os menus (título, história, seleção de fase, ajuda, pausa do jogo, vitória, derrota); fases bloqueadas são puladas. Start abre e fecha o menu "?" do jogo e Select liga/desliga o som (os dois agem ao soltar e não fecham o jogo juntos).
  - **Instruções dinâmicas**: o texto e a tecla de espaço da ajuda mostram o botão do perfil ativo (ex.: "A").
  - **Perfil de controle**: A/B pulam (espaço), X/Y são turbo, analógico esquerdo e D-pad andam. Analógico direito move o cursor e R2 clica; L2 segurado + D-pad também move o cursor.
  - **Trapaças no menu de pausa**: invencível, +100 moedas, vencer a fase, perder a fase.
  - **Save garantido**: o jogo não gravava o progresso em disco (sem `flush` no SharedObject); o patch força a gravação a cada mudança. O app também restaura o `.sav` quando a WebView perde o armazenamento (app fechado à força).

## Formato `.web`
Um `.zip` renomeado. O player usa o `index.html` mais raso. Opcionalmente, um `miniweb.json` ao lado dele:

```json
{"id": "itch:123456", "description": "Texto da página do jogo", "author": "Estúdio", "gamepad": true, "cursor": false, "orientation": "landscape", "cover": "cover.png", "keyboard": {"A": "Space", "DPAD_UP": "ArrowUp"}}
```

`id` (opcional, formato `fonte:id`) fixa a identidade do jogo, mesmo que o conteúdo mude numa atualização. As chaves em português das versões anteriores (`descricao`, `autor`, `orientacao` com `paisagem`/`retrato`/`livre`, `capa`, `teclado`) continuam valendo.

## Segurança
- O jogo roda numa WebView **sem acesso à rede** (`setBlockNetworkLoads`) e sem acesso a arquivos do aparelho. Ele só enxerga o conteúdo do `.web`, servido pelo app numa origem própria por jogo (`https://g<hash>.miniweb.local/`).
- A permissão de internet existe só para "Adicionar por URL".
- "Acesso a todos os arquivos" serve para ler as pastas de jogos e gravar os saves onde você escolher.

## Compatibilidade
- Android 7.0 (API 24) ou mais novo. Usa a WebView do sistema.
- Funciona com jogos HTML5 estáticos (GDevelop testado; Construct, Phaser, PICO-8, RPG Maker MV/MZ, Godot 3 etc. devem funcionar).
- **Godot 4 com threads não funciona**: a WebView do Android não libera `SharedArrayBuffer`. Use o export single-threaded.
- Jogos que dependem de servidor ou internet não funcionam offline.
- Flash: o Ruffle roda bem ActionScript 1/2 e boa parte do AS3; alguns jogos AS3 ainda falham. Jogos que buscam arquivos no site original (ex.: `cartoonnetwork.com/...`) ainda não funcionam soltos [planejado: pacotes do Flashpoint].

## Cocoon
O arquivo `web.yaml` define a plataforma **Web** (pasta `web`), com o miniWEB como player.

## Atualizações

Cada versão é publicada como [release no GitHub](https://github.com/victoriemini/miniWEB/releases) com o APK e as novidades (`CHANGELOG.md`). Antes da 1.0 todas são **pré-releases**.

No app, em Configurações avançadas → Atualizações:
- **Procurar automaticamente** ao abrir a biblioteca (no máximo a cada 6 horas).
- **Canal**: *Nightly* recebe todas as builds (pré-releases); *Estável* só versões finais.
- **Procurar agora**.

O app baixa o APK, confere tamanho e SHA-256 e instala pelo instalador do Android. Só atualiza um APK assinado com a mesma chave.

Para publicar: `tools/release.sh` (pré-release) ou `tools/release.sh --stable`. O commit precisa estar no miniGIT; o script cria a tag, espera o espelho levar ao GitHub e cria a release com `gh`.

## Compilar
Sem Gradle: `aapt2`, `javac`, `d8`, `zipalign`, `apksigner`. Requisitos (Homebrew no macOS): `openjdk@17` e `android-commandlinetools` com `build-tools;35.0.0` e `platforms;android-35`.

```bash
./build.sh build
```

O APK sai em `build/miniWEB.apk`. Na 1ª vez, o build baixa o Ruffle (versão fixa, conferida por SHA-256) para `assets/ruffle/` com `tools/fetch-ruffle.sh`, e o DirPlayer para `assets/dirplayer/` com `tools/fetch-dirplayer.sh`.

**Assinatura**: os APKs oficiais (Releases) são assinados com a chave do projeto, que não está no repositório. Quem compila o código assina com a chave de debug do Android (automático). Um APK de debug não instala por cima do oficial, nem o contrário: desinstale antes e use o backup (Configurações avançadas → Exportar/Importar) para não perder nada.

Certificado oficial (SHA-256): `8e:cf:f9:b7:6e:06:da:74:ac:dc:b5:f4:b6:09:ea:41:94:84:dc:9d:15:41:9a:89:51:cd:4c:6c:a3:51:b7:a3`

## Ferramentas
- `tools/download_web.py <url> <pasta> --web Jogo.web`: baixa um jogo publicado (endereço do iframe) e gera o `.web`.
- `tools/build_flashpoint_catalog.py <flashpoint.sqlite> [--updates <pasta>] [--skip assets/db/miniweb-db.sqlite]`: gera `assets/flashpoint/catalog.json` (catálogo embutido) a partir do banco do Flashpoint (`https://download.flashpointarchive.org/flashpoint.sqlite`, ~400 MB, baixado uma vez e fora do repositório). O banco é de 2024; `--updates` aplica as mudanças posteriores e `--skip` tira os jogos cujo zip sumiu do servidor (tabela `unavailable` do miniWEB-db).
- `tools/fetch-db.sh`: atualiza `assets/db/miniweb-db.sqlite` a partir do repositório [miniWEB-db](https://github.com/victoriemini/miniWEB-db), clonado ao lado (`../miniWEB-db`): `git pull` e `tools/build.py` de lá. O app lê esse arquivo para mostrar o que a base sabe de cada jogo do Flashpoint (remaster, controles, motor, franquias corrigidas).
- `tools/fetch_fpfss_updates.py <data> <pasta>`: baixa da API do Flashpoint (FPFSS, a mesma que o launcher sincroniza) as mudanças feitas depois da data (~45 páginas, ~200 MB para 2024 → hoje; retomável).
- `tools/virtual_gamepad.py <roll|fast|mash>`: gamepad virtual para o emulador (comando `uinput` do Android, D-pad como eixo HAT ou teclas), com sequências de tempo exato para reproduzir problemas de controle.
- `tools/flash/`: ferramentas dos patches de jogos Flash. `swf.py` (leitura de SWF e ABC), `patch.py` (injeta ganchos em métodos AS3 a partir de um `.hooks.json`), `sprites.py` e `keysprite.py` (troca de sprites), `hang.py` (fundos que cobrem a tela, faixas preenchidas e placas presas ao topo), `isolate.py` (SWF com um símbolo sozinho, para exportar arte), `swfdiff.py` (gera o `.swfpatch` a partir do original e do patcheado).
- `tools/test-game/`: jogo de teste que verifica `.gz`/`.br`, saves (localStorage + IndexedDB), bloqueio de rede, pausa (quadros/s e estado do áudio) e teclas (`adb logcat | grep TEST`).

## Licença
MIT (veja `LICENSE`). Inclui o decodificador Brotli do Google (MIT, `LICENSE-brotli.txt`), ícones Material Icons do Google (Apache 2.0) e o [Ruffle](https://github.com/ruffle-rs/ruffle) (MIT ou Apache 2.0; licenças em `assets/ruffle/` no APK) e o [DirPlayer](https://github.com/igorlira/dirplayer-rs) (GPL-3.0, programa à parte que roda na página do jogo; licença em `assets/dirplayer/` no APK, código-fonte no link). Catálogo e downloads dos jogos do Flashpoint: Flashpoint Archive, projeto de preservação mantido por doações; o app se identifica no User-Agent e baixa um jogo por vez. O ícone do app (`docs/icone.svg`) e o logo (`docs/logo.svg`) fazem parte do projeto, sob a mesma licença MIT. Os jogos pertencem aos seus autores: use cópias offline só para uso pessoal.

Projeto pessoal do miniLAB, feito com a ajuda do Claude Code.
