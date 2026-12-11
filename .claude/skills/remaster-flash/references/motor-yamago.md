# Motor Yamago (Cartoon Network, 2010–2013)

Conhecimento tirado do Fight-O-Sphere (`fd1c061e-99ad-4c9e-a30b-28f57302f14f`, *CNAdventureTime4*). Outros jogos da CN feitos pela Yamago devem ter as mesmas classes e XMLs [HIPÓTESE até conferir em um segundo jogo]. Ao confirmar ou desmentir algo aqui num jogo novo, atualize este arquivo.

## Como reconhecer

- SWF principal só com código; pacotes `net.yamago.*` (motor) e `com.cn.<Jogo>.*` (jogo).
- XMLs ao lado, lidos em tempo de execução (o app pode trocar texto com `replace`, sem mexer no SWF):
  - `config.xml`: teclas (`control_*`, `pressNext`, `disableArrows`), `quality`, `gameFullScreen`, depuração;
  - `strings.xml` e `strings/strings.xml`: textos (tradução e rótulos de botões);
  - `GUI_structure.xml`: telas, botões e posições (fonte da tabela de navegação do `patch.js`);
  - `GUI_assets.xml`: grupos de arte por SWF (`PRELOAD` → `preload.swf`, `GUI` → `main.swf`...);
  - `sound.xml`, `assets.xml`.
- `preload.swf`: tela de carregamento cinza da CN (LOADING, barra, logo CN animado).

## Classes e ganchos úteis

| Para quê | Onde |
|---|---|
| Cena atual | `GameEngine`: `showTC` (título), `startGame`, `showStory`, `showChoiceMenu`, `showTCLevel`, `launchLevel`, `showHowtoPlayInGame`, `closeHowToPlayInGame`, `winLevel`/`showWinMenu`, `loseLevel`/`showLoseMenu`, `showFinalWinMenu`, `backToHome` |
| Pausa e dano | `GameMgr.switchPause`, `GameMgr.onPlayerHit` |
| Menu de pausa | `gui.MenuScreen`: `switchToQuitMenu`, `switchToHelpMenu`, `switchToMenu`, `close` (páginas sem `Screen`: sem `ready`) |
| Tela pronta | `net.yamago.gui.Screen.ready` (depois da transição de abertura); ciclo: `close` da velha → `hide` + `open` da nova → `ready` |
| Fase carregada | `ScreenTCLevelInterS.endLoading` |
| Posição do jogador | `Player.move` (coordenadas da fase) |
| Trapaças | `GameEngine`: `onCheatInvul`, `onCheatAddCoins`, `onCheatWin`, `onCheatLose` (o painel original depende de um SWF que não vem no arquivo) |
| Save | SharedObject `CN_<Jogo>_STANDALONE`; forçar `flush` em `ALocalUser.updateProp` |
| Posicionar GUI | `GUIContainer.added` (slot privado `assetId` = id da tela no `GUI_structure.xml`) |
| Escala do palco | o documento liga `StageScaleMode.NO_SCALE` só depois do carregamento; ligar antes em `PreloadCNGraphicLoaderStates.getLoaderScreen` |
| Hover dos botões | `net.yamago.gui.assets.YamzButton`: `ROLL_OVER` → `askOver`, `ROLL_OUT` → `askUp` (estados por rótulo). Um `MouseEvent` de rollOver que borbulha a partir de qualquer filho acende o botão: gancho `mwHover` |
| Palco | `net.yamago.system::Config.stage.stage` (estático) |
| Placar | `Hud.updateVolume` serve para reposicionar o HUD ao mudar o tamanho |

## Tela responsiva neste motor

- Com `gameFullScreen=false` o jogo usa `NO_SCALE` e desenha a fase além do quadro 600x400: basta dar ao Ruffle um palco com a proporção da tela (`patch.js`, `fit()`), entre 1:1 e 16:9.
- A interface fica no quadro 600x400 centralizado. As telas resolvem-se com `hang.py` (placas penduradas, cenário `fit`, fundos `cover`/`fill`) e uma tabela de botões no gancho de `GUIContainer.added`.
- Tela de carregamento: módulo compartilhado `cn-loading-screen` (`assets/patches/_modules/`), feito com `grow.py` nas formas de fundo do `preload.swf` (no Fight-O-Sphere: #2, #20 → -400..1000 × -300..700; preto final #53 → -1200..1800 × -1000..1400). O gancho do `noScale` (`PreloadCNGraphicLoaderStates.getLoaderScreen`) fica no pacote do jogo.

## Pendências de generalização

- O `preload.swf` muda entre jogos da CN (o do Sound Castle 2 tem outro sha256): cada versão vira uma variante do módulo `cn-loading-screen`. Mapear as versões na coleção.
- Quantos dos jogos do catálogo usam o motor? Procurar `net/yamago` nos SWFs principais.
