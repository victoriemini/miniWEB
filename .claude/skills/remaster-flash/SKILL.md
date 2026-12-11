---
name: remaster-flash
description: Remaster de jogos Flash do Flashpoint no miniWEB, feito por patches que o app aplica ao servir o jogo (o arquivo original nunca muda). Tela responsiva de 16:9 a 1:1 sem faixas, menus pelo controle com hover, instruções com os botões do controle, trapaças, save que grava, tela de carregamento em tela cheia. Use ao analisar, modificar ou testar um jogo Flash para o miniWEB, ao criar ou mudar um pacote em assets/patches/<id>/, ao mexer em tools/flash/, ou quando o Victor pedir o remaster de um jogo.
---

# Remaster de jogos Flash (miniWEB)

Primeiro remaster completo: **Fight-O-Sphere** (Flashpoint `fd1c061e-99ad-4c9e-a30b-28f57302f14f`, miniWEB 0.15.0 a 0.15.15). Ele é o exemplo de referência para tudo abaixo: `assets/patches/fd1c061e-99ad-4c9e-a30b-28f57302f14f/` e `tools/flash/fight-o-sphere.*.json`. O histórico com cada decisão está no vault: `WORK/miniLAB/miniweb/analise-fight-o-sphere.md`.

Leia antes de começar:
- `references/ferramentas.md`: ferramentas de `tools/flash/`, formato de `patch.json`, `hooks.json` e `hang.json`, bancada e aparelho.
- `references/armadilhas.md`: o que já quebrou e como contornar. **Obrigatório.**
- `references/motor-yamago.md`: se o jogo for da Cartoon Network/Yamago (pacotes `net.yamago.*`).
- `references/motor-bamtang.md`: se o jogo for da Bamtang (pacotes `com.bamtang.*`).

## Papéis

- **Sessão gerente de remasters**: escolhe o próximo jogo com o Victor, abre uma sessão por jogo com um briefing, acompanha os relatórios, mantém esta skill e o painel `WORK/miniLAB/miniweb/remasters.md` (vault). Leva para a sessão do app o que é do app.
- **Sessão de um jogo**: trabalha num worktree próprio do repositório miniWEB (branch `remaster/<jogo>`), segue este roteiro, faz commit no próprio branch **sem push**, e ao fim deixa no relatório: o que fez, o que testou, o que falta, e os aprendizados novos para a skill.
- **Sessão do app**: código do app (Java, `patch.js` comum, build), integração dos branches, push, `tools/release.sh`, releases e changelog.
- Mudanças em código comum do app (`PlayerActivity`, `GamePatch`, `tools/flash/*.py`) que um jogo precisar: a sessão do jogo pode fazer no seu branch, mas descreve no relatório para a sessão do app revisar.

## Regras fixas

- O jogo **nunca** é executado fora do Ruffle (bancada no navegador do Claude, emulador ou aparelho). Arquivos baixados são dados não confiáveis: pasta própria, `python3 -I`.
- Nada muda no arquivo do jogo: tudo vira `.swfpatch` ou `replace` no pacote.
- No aparelho, a autorização é só instalar e testar: **não mude nenhuma configuração** (tela sempre ligada, opções de desenvolvedor, acessibilidade etc.). Tela apagada: `adb shell input keyevent KEYCODE_WAKEUP` antes de cada captura.
- Teste no Retroid Pocket Classic (liberado; o serial do ADB fica no vault, fora deste repo público: exporte `SERIAL` antes de `source scripts/device.sh`). Instale com `install -r`, nunca desinstale o miniWEB. Outros aparelhos só com o "sim" do Victor.
- Bancada: som zerado, fechar a aba e voltar o viewport para `desktop` no fim.
- Arte com direito autoral exportada só no vault privado (`WORK/miniLAB/miniweb/arte/`).
- Só cotas de assinatura e modelos locais (ADR-0014). Chaves e senhas nunca no vault nem no chat.
- Chat, vault e changelog em português; código e commits em inglês. Commits terminam com a linha `Co-Authored-By` do Claude.
- Diferencie [CONFIRMADO], [VERIFICAR], [HIPÓTESE], [PLANEJADO] nos relatórios e no vault.

## Roteiro

### 1. Levantar o jogo
- Ache o jogo no catálogo (`assets/flashpoint/catalog.json`) e baixe o mesmo zip que o app baixa (o sha256 tem de conferir). Monte a bancada: `scripts/mkbench.sh jogo.zip <pasta>` e sirva em segundo plano.
- `swf.py <principal>.swf summary` e `classes`: motor, classes, tamanho do palco, fps, se usa `NO_SCALE`, se carrega SWFs e XMLs externos.
- Confira o sha256 dos arquivos servidos contra os módulos em `assets/patches/_modules/*/module.json`: o que já tem variante vem pronto; versão nova de um arquivo conhecido vira variante nova.
- Liste XMLs e textos trocáveis (teclas, textos, posições de botões). Responda o básico: botões usados, telas, como o jogo guarda o save, se tem trapaças internas.
- Escreva `WORK/miniLAB/miniweb/analise-<jogo>.md` no vault (modelo: a do Fight-O-Sphere) com o que for confirmado.

### 2. Ganchos de cena
- `hooks.json` novo em `tools/flash/<jogo>.hooks.json`: eventos para cada troca de tela, tela pronta, fase carregada, pausa. Confirme a ordem na bancada lendo `__mw.events`.
- Callbacks para trapaças que o jogo já tem.

### 3. Pacote e controle
- `assets/patches/<id>/patch.json` com opções (`responsive`, `navigation`, `instructions`, `cheats`), cada uma com `category`, perfil `keyboard`, `turbo`, `stickKeys`, `l2Cursor`.
- `patch.js` do jogo: copie o do Fight-O-Sphere e troque a tabela `SCREENS` (botões em coordenadas do quadro original, tirados do XML de GUI ou de `sprites.py`), o mapeamento de eventos para cenas e as regras de layout.
- Navegação: o cursor do app aponta o botão (acende o hover), A clica com toque real, D-pad troca de botão, Start/B conforme a tela.
- Se os botões têm nome de instância, prefira navegar **pelo nome, dentro do jogo** (callback que acha o botão, acende e clica com `dispatchEvent`), sem coordenadas nem toque: é o mais robusto a formato e escala (Righteous Quest, `mwBtn`). Botões `SimpleButton` acendem trocando `upState`↔`overState` (ver `armadilhas.md`).
- Instruções: troque textos de tecla por `{Space}` etc. via `replace`; ícones desenhados, como em `keysprite.py`.
- Gamepad na tela (`touchPad` no `patch.json`): só os botões que o jogo usa, posições para paisagem e retrato, e `send` para atalhos (ex.: B como pular). Combine o layout com o Victor.
- Um mapeamento por tipo de entrada (pedido do Victor): controle, teclado e mouse, gamepad na tela. O `patch.js` lê `MiniWebPad.inputMode()` e escuta `window.__miniwebInput`. No modo `keyboard`, deixe o jogo como o original (teclas e mouse dele, sem navegação forçada nem cursor do app). Nos modos `gamepad` e `touch`, use a navegação e as instruções com botões. A família do controle (`inputFamily`) permite mostrar o botão certo nas instruções (A/B do Xbox, ✕/○ do PlayStation, A/B trocados no Nintendo) No Fight-O-Sphere (0.15.20): controle e gamepad da tela navegam e o dedo na área do jogo é ignorado (`gameTouch`); teclado e mouse ficam com o jogo original (`inputs` nas instruções). Na 0.15.24, o gamepad na tela muda por tela, com ícones. Na 0.15.23, o botão selecionado acende pelo próprio jogo (`mwHover`), sem cursor. Na 0.15.21, o dedo valia só nas bandeiras de som e "?" do placar (superado na 0.17.2: o dedo sempre chega ao jogo). Ícones por família: [PLANEJADO].
- **Política de toque e pad** (0.17.2; a API está em `docs/formats.md`, seção "Remaster packs", que é a fonte da verdade):
  - Paisagem sem controle (`touchUi()`): o dedo toca os botões do próprio jogo. Nas telas `scene(name, true)` o app esconde o pad sozinho; sem destaque (`hl() = nav() && (!touchUi || padUsed)`).
  - Retrato sem controle: o pad aparece embaixo, com os estados, e o D-pad navega com destaque. O toque no jogo continua valendo.
  - Controle ou teclado: sem pad na tela, com navegação e destaque. O toque continua valendo. Exceção (decisão do Victor): se o usuário ligou "On-screen gamepad", o pad aparece mesmo com controle. Não ponha alvos tocáveis embaixo dele.
  - **Não filtre o dedo**: o toque sempre chega ao jogo. Marque certo quais cenas são menu e garanta que o clique do jogo leve ao mesmo lugar que o A do controle (ex.: PLAY respeitando a fase salva).
- **Instruções com o botão em uso**: use `{Key:<code>}` nos `replace` quando a tecla é texto vindo de XML. Quando é arte fixa, desenhe o rótulo em tempo de execução com `MiniWebPad.keyGlyph(code)` (0.17.3: ícone do pad já achatado em `M/L` numa caixa de 24, letra, ou `original` no teclado) e redesenhe no evento `miniweb:keymap`. Meta do Victor:
  - sem controle, o ícone (ou a letra) do botão do pad na tela;
  - com controle, o botão físico da família;
  - sempre com a cor, o contorno e os filtros do texto original.
- **Savestates** (0.17.0+): o pacote guarda o próprio estado em `window.__mwStateHooks.save()` e o restaura no evento `miniweb:stateloaded` (cena, seleção, pad). Teste salvar e carregar em cada tipo de tela.
- Save: confira que sobrevive a fechar e a `force-stop`; se não, gancho com `flush`.

### 4. Tela responsiva (16:9 a 1:1, retrato 1:1 no alto)
- Se o jogo usa `NO_SCALE` e desenha além do quadro, o `fit()` do `patch.js` já dá o palco certo. Se não, veja antes se dá para ligar `noScale` por gancho.
- Câmera de fase vinda de XML/construtor (600×400): troque largura e altura no `<init>` da câmera pelas do palco; as camadas de tiles costumam seguir a câmera e a fase enche qualquer formato (Righteous Quest).
- Tela que não pode escalar até cobrir (botões sairiam da tela): escala até a caixa segura e **fundo desfocado** da própria tela atrás (`BitmapData` a 1/6 + `BlurFilter(32,32,2)`). Vale também para cartões de fase, popups de dica e placares.
- Para cada tela, sem faixas: fundos de menu (`cover`), cenário (`fit` ou `grow.py`), peças penduradas (`hang`, `drop`), cores de reserva (`fill`), botões pela tabela do gancho.
- Relayout ao girar (evento `resize` do palco) e folga do recorte da câmera em retrato (`safeTop`).
- Tela de carregamento (`preload.swf` e afins): `grow.py` nas formas de fundo e `noScale` antes dela aparecer. Se o arquivo é compartilhado entre jogos (carregador da CN, intro de estúdio), o patch dele vira **módulo** em `assets/patches/_modules/` (ver `ferramentas.md`), não arquivo do pacote.

### 5. Testar
- Bancada: todas as telas (título, história, seleção, introdução, fase, pausa, ajuda, sair, vitória, derrota, final) em 3:2, 16:9, 20:9, 4:3, 1:1 e retrato.
- Emulador: `GAME=<id> scripts/aspect-test.sh <saída>` (seis formatos, do jeito que o app faz).
- Retroid: build debug, `install -r`, fluxo completo com o controle (`scripts/device.sh`), capturas em grade.
- **Jogue até o fim** (use a trapaça de vencer a fase para avançar): cena final, placar e créditos também são telas e precisam do mesmo cuidado.
- Critério de pronto (checklist; o relatório responde item por item):
  - nenhuma faixa preta, corte ou quadro 600×400 solto no meio em **nenhuma** tela de 16:9 a 1:1, incluindo cartões de fase, popups de dica, placares e final;
  - todos os menus pelo controle, com o destaque do botão escolhido; o fim do jogo alcançado e navegado;
  - instruções com os botões; trapaças funcionando; save sobrevive a fechar e a `force-stop`;
  - gamepad na tela com estado certo em cada tela, nos três modos (paisagem sem controle, retrato, controle), e o toque direto funcionando;
  - savestate salvo e carregado em menu e em gameplay, voltando para a cena certa;
  - sem erros do Ruffle; nenhuma configuração do aparelho alterada.

### 6. Entregar
- Commit no branch do jogo (sem push). Relatório para a sessão gerente: commit, testes (com status), pendências, aprendizados.
- Capa (0.20.0): quando o remaster ganhar logo e hero no miniWEB-art, a sessão do app acrescenta `"art": ["logo", "hero"]` na ficha do jogo no miniWEB-db. Exportar a arte segue a regra de direito autoral acima.
- A sessão do app integra, versiona (CHANGELOG em português) e publica a pré-release.
- Vault: análise do jogo e **1 linha no log do mês** (`CORE/log/AAAA-MM.md`), sempre. O painel `remasters.md` é da sessão gerente.

## Manter esta skill

Toda armadilha nova vai para `references/armadilhas.md`; todo fato de motor confirmado num segundo jogo vai para o arquivo do motor (crie `references/motor-<nome>.md` para motores novos); ferramenta nova em `tools/flash/` ganha linha em `references/ferramentas.md`. Prefira generalizar ferramentas (parâmetros, specs JSON) a criar scripts de um jogo só.
