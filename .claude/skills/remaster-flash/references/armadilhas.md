# Armadilhas conhecidas (e como contornar)

Cada linha custou pelo menos uma build. Leia antes de começar e acrescente as novas ao fim (com o jogo onde apareceu).

## AVM2 e ganchos

- **Desvio para trás precisa da instrução `label`** (0x09, `oplabel` no assembler) no alvo. Sem ela: VerifyError #1021 e o jogo fica preto. (Fight-O-Sphere, 0.15.13)
- **Slots privados/protegidos** (ex.: `GUIContainer.assetId`) só pelo multiname do traço: `["getproperty", "@assetId"]`. O nome público dá ReferenceError, e um gancho com `try` desiste em silêncio. Os erros aparecem no console da bancada. (0.15.10)
- **Não embrulhe objetos que o jogo procura pelo nome** (`getChildByName("txtTitle")`): dê o nome direto ou trate pelo nome no gancho. (0.15.6)
- **Gancho cedo demais**: antes de inventar um gancho, trace a ordem real com ganchos de evento temporários (`"event": "pre.{c}.{m}"`) num SWF só da bancada e leia `__mw.events`. (0.15.15)
- **Reposicionar é idempotente só se partir dos valores originais**: guarde-os no nome (`mwHang_<y>_<drop>`, `mwFit_<x>_<y>`) ou numa tabela, nunca leia a posição atual. Assim o relayout ao girar pode repetir sem acumular. (0.15.13)

- **Membro protegido de outra classe**: o nome público falha em silêncio (o callback devolve `null`). Use `"@pkg.Classe/membro"` no `patch.py`. (Righteous Quest)

## Formas e lista de exibição

- **Arestas de forma SWF têm até 17 bits** de deslocamento: retângulos de milhares de px estouram e o Ruffle descarta a forma sem erro. Divida arestas longas. (0.15.7)
- **Fundos de 600x400 que crescem**: use `grow.py` (padrões e degradês continuam) ou `fit` (escala a camada inteira, bom para ilustração). Cor lisa (`fill`) é só reserva.
- **Formas reaproveitadas em vários sprites**: ao crescer uma forma, confira todo lugar onde ela aparece (ex.: o preto final #53 também está, reduzido, dentro do losango #54 da animação da CN; foi preciso aumentá-lo mais). (0.15.15)
- **Patches encadeados do mesmo SWF**: gere cada `.swfpatch` a partir do SWF já com os patches anteriores; senão o SHA-1 não confere e o app pula aquele patch sem avisar. (0.15.11)

## Ruffle, WebView e aparelho

- **Letterbox do Ruffle**: enquanto o jogo está em `StageScaleMode.SHOW_ALL`, o Ruffle põe faixas pretas, e não adianta crescer o fundo. Jogos que só ligam `NO_SCALE` depois do carregamento precisam de um gancho que ligue `noScale` antes da tela de carregamento (no Fight-O-Sphere: `PreloadCNGraphicLoaderStates.getLoaderScreen`). Teste rápido: cópia da bancada com `letterbox:'off'`. (0.15.15)
- **WebView de 32 bits** (Retroid, AYN Thor: WebView 109–113, `armeabi-v7a`): picos de memória ao abrir fases quebram o Ruffle (`RuntimeError: unreachable`). Resolvido para todos no build (máximo de 2 GB no `.wasm`, `tools/ruffle-memory-max.py`). Se reaparecer, meça o pico na bancada. (0.15.2)
- **Clique sintético em JS falha na WebView do Android**: o app clica com toque real (ponte). Movimento sintético sozinho não acende o hover no Chrome 113; o `pointermove` sintético sai com `offsetX` errado. Use os movimentos reais do app; depois de um toque, mande um `pointerenter` antes do próximo movimento. O Chromium descarta movimento para o mesmo ponto: dê um passo de 1 px. (0.15.11–0.15.12)
- **Serviço de acessibilidade** (Game Assistant do Retroid) engole o hover: o WebView do player não expõe árvore de acessibilidade. Já resolvido no app; lembre se o hover sumir num aparelho novo. (0.15.11)
- **O jogo não grava o save**: muitos só gravam o SharedObject no `flush`, e o Ruffle só grava no `localStorage` no flush. Gancho no método que atualiza o save forçando `flush`. (0.15.0)
- **Retroid só registra logs de erro** no logcat: lá a prova é a captura de tela.
- **Emulador é lento** (carregamento ~5x mais demorado): grave vídeo (`aspect-test.sh`), não capturas soltas.
- **Os cliques do app também são toques de dedo**: a navegação clica com toque real (`TOOL_TYPE_FINGER`), então um filtro de toque no `patch.js` precisa reconhecê-los (ponto pedido ou posição do cursor), senão a navegação para. O app também esconde o cursor quando um dedo encosta; depois de um toque barrado, ponha o cursor de volta (`place()`). (Fight-O-Sphere, 0.15.21)

- **Caixas dos botões no `patch.js` do Fight-O-Sphere**: `B(x, y, w, h)` usa o **centro** do botão, não o canto. Um ponto calculado como canto + metade cai fora do botão. (0.15.23)
- **Coordenadas do palco**: com `NO_SCALE` e o palco maior que o quadro, as coordenadas globais do Flash continuam as do quadro 600x400 (o quadro fica centrado). Não some `(W − 600)/2`. (0.15.23)

- **Hover em `SimpleButton`**: não há `ROLL_OVER` útil; troque `upState`↔`overState` e marque o botão (ex.: `tabIndex = 7777`) para não trocar duas vezes. A animação de entrada da tela pode desfazer o destaque: reaplique quando ela terminar. (Righteous Quest)
- **Destaque aplicado antes do primeiro quadro do botão se perde** (o Ruffle refaz os estados): avise "ready" no primeiro tick da tela (gancho no `update` do gerenciador de telas) e só então acenda. Timers não são confiáveis. (Righteous Quest)
- **Trapaça de vencer deve chamar a vitória do próprio jogo** (ex.: `playerWin`), senão pula o placar; tenha também "Perder a fase" para testar o placar de derrota. (Righteous Quest)
- **Popup com fase transparente e fase opaca** (cartão de fase): só ponha o fundo desfocado quando ele estiver opaco (leia o alfa de um ponto da borda) e redesenhe enquanto ele anima. (Righteous Quest)
- **Savestate e o estado do `patch.js`**: o load restaura o Ruffle, mas não as variáveis do `patch.js`. Guarde-as em `__mwStateHooks.save()` (só JSON simples: passa por `JSON.parse(JSON.stringify())`) e reaplique no `miniweb:stateloaded`. Invalide os `setTimeout` pendentes (contador de geração, ex.: `lightTry++`). Os relógios (`Date.now`, `performance.now`, rAF) saltam no load, até para trás: use deltas tolerantes (ex.: `Math.abs`). (0.17.2)
- **Toque direto e o clique do jogo**: com o dedo liberado, o botão do jogo faz o que o jogo original faz (ex.: PLAY do Righteous Quest ia para a fase 1, ignorando a fase salva). Redirecione no evento de tela seguinte e evite laço com uma flag. (0.17.2)
- **Rótulo em tempo de execução sobre arte fixa** (melhor que trocar o texto no SWF): esconda o texto estático e ponha no lugar um Sprite com a mesma matriz, `colorTransform` e filtros. Desenhe com os contornos da própria fonte (`glyphs.py`) para letras e com traço para ícones (`keyGlyph`). Preencha em branco: a cor da arte vem do `colorTransform`. Redesenhe em `miniweb:keymap`, na troca de tela/popup, no `ready` e depois de `stateloaded`. (Righteous Quest)
- **Pad na tela por cima de um alvo de toque**: com o pad ligado, o toque na área do D-pad vira D-pad, não chega ao jogo. Não ponha alvos tocáveis embaixo do pad nos modos em que ele aparece. (Righteous Quest)
- **Savestate que falha no aparelho** ("Could not save or load the state (file …)"): abrir pelo adb com `am start -n br.minilab.miniweb/.PlayerActivity -e path '<zip>'` ou `--es ROM '<zip>'` (o dos frontends ES-DE/Daijisho) dá no mesmo. Tire screencaps a cada 0,4 s para ler a mensagem inteira do toast e mande à sessão do app. Uma falha assim no Righteous Quest não se repetiu e segue sem causa [VERIFICAR]. (0.17.4)
- **Bitmap ampliado sai em blocos no Ruffle** mesmo com `smoothing`: para fundo de reserva, use `BlurFilter`. (Righteous Quest)
- **Fonte embutida só tem os glifos usados**: antes de escrever texto novo com ela, confira os glifos (no Righteous Quest, só maiúsculas e números; nada de setas). (Righteous Quest)
- **Retroid com a tela apagada dá capturas pretas**: `input keyevent KEYCODE_WAKEUP` antes; não mude a configuração de tela. `install -r` fecha o app: não instale no meio de um fluxo. (Righteous Quest)

## Bancada

- **Zip com várias cópias do jogo**: o `mkbench.sh` pode escolher a raiz errada. Monte a bancada da pasta para onde a `url` do catálogo aponta (é a que o app abre). (Righteous Quest)
- Painel do navegador oculto = página congelada. Mostre o painel antes de testar.
- Cache: mude `r=` na URL a cada carga; confira em `read_network_requests` se o SWF novo foi servido.
- Chamadas de JavaScript param em ~45 s.
- Sem o `patch.js`, a bancada não aplica os limites de formato do app.
