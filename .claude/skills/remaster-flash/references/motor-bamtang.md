# Motor Bamtang (Cartoon Network, ~2010)

Primeiro jogo: **Adventure Time: Righteous Quest** (Flashpoint `b5044740-972d-4124-a4fc-575f7cb21e59`). Histórico no vault: `WORK/miniLAB/miniweb/analise-righteous-quest.md`. Fatos abaixo confirmados nesse jogo; confirme num segundo jogo antes de tratar como regra do motor.

## Como reconhecer
- `game.swf` só com código, pacotes `com.bamtang.swit.*` (núcleo, telas, plataforma) e `com.bamtang.game.*` (o jogo).
- `config_app.xml` na raiz aponta `root/Loader.swf` (carregamento) e `root/global/urls.xml`.
- Arte em `root/AssetLibrary.swf` (telas `mcGui*`, popups `mcGuiPopup*`, tiles); sons em `root/SoundLibrary.swf`.
- XMLs em tempo de execução: `root/global/demoGame/general*.xml` (trapaças: `cheatPanelActivated`, `debugCheats`, códigos), `lvl0N.xml` (mundo, `cameraWidth/Height`), `root/global/gui/gui*.xml` (itens extras por tela, dá para acrescentar textos com `replace`), `texts.xml`.

## Classes e ganchos úteis
- Troca de tela: um só método, `GuiManager.gotoScreen(nome, params)`. Popups: `Screen.addPopup(classe, clipe)` / `dropPopup`.
- Callbacks do Righteous Quest registrados em `Main.onGoGame`; `noScale` em `Main.init`.
- Botões das telas são `SimpleButton` com nome de instância: navegação pelo nome (ver `armadilhas.md`, hover em SimpleButton).
- Câmera da fase: `Camera.<init>` recebe 600×400 do XML; trocar pelos do palco faz a fase encher a tela.
- `Storage` (SharedObject) existe, mas o Righteous Quest nunca grava: o save foi feito pelo pacote (`localStorage`).
- O jogo não define `scaleMode` (fica `SHOW_ALL`, com faixas no Ruffle): ligue `noScale` por gancho.
