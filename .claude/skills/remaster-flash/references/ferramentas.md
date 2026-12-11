# Ferramentas e formatos

Tudo em `tools/flash/` do repositório miniWEB (Python 3 puro, sem dependências). Rode com `python3 -I` quando ler arquivos baixados.

## Inspeção

| Ferramenta | Uso | Para quê |
|---|---|---|
| `swf.py` | `swf.py f.swf summary\|strings\|classes\|dis <regex>` | tags, classes AS3, constantes, desmontagem do bytecode. O ponto de partida em qualquer SWF com código |
| `sprites.py` | `sprites.py f.swf <regex>` | árvore de sprites dos símbolos exportados: profundidade, personagem, limites e matriz de cada camada. Mostra quais camadas são cenário, botão, texto |
| `isolate.py` | `isolate.py in.swf out.swf <sprite> [escala] [drop\|keep:prof] [pad]` | SWF só com um símbolo, para renderizar no Ruffle e exportar PNG com alfa (logos, fundos) |
| `svg.py` | `svg.py in.swf out.svg <sprite> [drop\|keep:prof] [pad]` | o mesmo símbolo em SVG (vetores, degradês, bitmaps; filtros aproximados). Também traz `Bits`, `Doc.fillstyles` e `Doc.linestyles`, reaproveitados por outras ferramentas |

Arte com direito autoral exportada vai só para o vault privado (`WORK/miniLAB/miniweb/arte/`), nunca para o repositório público.

## Edição

| Ferramenta | Uso | Para quê |
|---|---|---|
| `patch.py` | `patch.py in.swf out.swf hooks.json` | injeta código no início de métodos AS3 (ver "hooks.json"). Imprime cada método atingido e o total |
| `hang.py` | `hang.py in.swf out.swf spec.json` | edita a lista de exibição para telas responsivas (ver "hang.json") |
| `grow.py` | `grow.py in.swf out.swf <shape>:x0,y0,x1,y1 ...` | aumenta a geometria de formas de fundo para uma caixa maior sem escalar os preenchimentos: os pontos do padrão continuam do mesmo tamanho e uma faixa diagonal continua com a mesma inclinação. Só arestas retas, DefineShape 1 a 3, com estilos novos no meio |
| `keysprite.py` | específico do Fight-O-Sphere | troca a tecla de espaço desenhada por uma tecla quadrada com a letra do botão. Modelo para trocar ícones de teclado por botões do controle |
| `textswap.py` | `textswap.py in.swf out.swf <id do texto>=<texto novo> ...` | troca a string de um texto estático (DefineText) mantendo a fonte embutida. Fixo: para o botão em uso, prefira o rótulo em tempo de execução (`glyphs.py` + `keyGlyph`). Mais limpo que `keysprite.py` quando a tecla desenhada é texto (Righteous Quest: "SPACE"→"A", "Z"→"X"). Só uma linha e um estilo; para se faltar um glifo na fonte |
| `glyphs.py` | `glyphs.py f.swf <id da fonte> <caracteres> [cap_char=X]` | contornos de uma fonte embutida como comandos planos (JSON), para desenhar em tempo de execução um rótulo na fonte da própria arte (Righteous Quest: o botão do controle nas teclas das instruções) |
| `swfdiff.py` | `swfdiff.py original.swf modificado.swf saida.swfpatch` | gera o patch por tags que o app aplica ao servir o jogo (o arquivo do jogo nunca muda). O patch guarda o SHA-1 do original: só aplica sobre exatamente aquele arquivo |

## Pacote do jogo no app: `assets/patches/<id do Flashpoint>/`

`patch.json` (lido por `GamePatch.java`):

```json
{
  "name": {"pt": "...", "en": "..."},
  "options": [{"id": "responsive", "category": "display", "label": {"pt": "...", "en": "..."}, "default": true}],
  "script": "patch.js",
  "files": [
    {"path": "Jogo.swf", "swfpatch": "Jogo.swfpatch"},
    {"path": "main.swf", "swfpatch": "main.swfpatch", "option": "instructions", "needs": "spaceKey"},
    {"path": "GUI_structure.xml", "option": "responsive", "replace": {"texto": "novo texto"}}
  ],
  "keyboard": {"A": "Space", "DPAD_UP": "ArrowUp"},
  "turbo": {"X": "Space"},
  "stickKeys": true,
  "l2Cursor": true,
  "cheats": [{"type": "toggle|action", "call": "mwInvul", "scene": "game", "label": {"pt": "...", "en": "..."}}]
}
```

- `category` de cada opção (0.19.0): `display`, `input`, `translation`, `save`, `cheats`, `fix`, `graphics`, `audio` ou `achievements`. As configurações do jogo agrupam por ela. Não misture duas categorias numa opção (ex.: navegação + progresso salvo = `input` + `save`).
- `files`: cada arquivo servido pode receber um `.swfpatch` ou trocas de texto (`replace`). `option` liga a entrada a uma opção das configurações do jogo. `needs`: `space` (o perfil tem um botão no Espaço) ou `spaceKey` (e o rótulo dele cabe numa tecla, até 2 letras).
- Vários `.swfpatch` para o mesmo arquivo são **encadeados**: cada um tem de ser gerado a partir do resultado do anterior (o SHA-1 confere). Ex.: `main-keys-hang.swfpatch` sai de mainK → mainKH, não do original. Se o SHA não bate, o app pula o patch em silêncio.
- `keyboard` é o perfil de controle do pacote; `turbo` repete a tecla enquanto o botão está pressionado; `stickKeys` faz o analógico esquerdo mandar setas; `l2Cursor`: L2 segurado + D-pad move o cursor sem navegar.
- Por tipo de entrada (app 0.15.20, commit `b2fc5de`):
  - `files[].inputs`, ex.: `["gamepad", "touch"]`: o arquivo só se aplica se o modo ao abrir o jogo estiver na lista (no teclado, o jogo recebe os textos e teclas originais). O modo fica fixo até a próxima abertura.
  - `gameTouch`, ex.: `{"gamepad": false, "touch": false, "keyboard": true}`: se o toque do dedo na área do jogo chega a ele (padrão true). Sempre passam o mouse, os toques que o próprio app injeta (clique da navegação) e o gamepad da tela.
  - Toque só em partes do jogo (ex.: botões do placar): faça no `patch.js`, não no app (o Victor prefere que tirar o pacote volte tudo ao normal). Ouça `pointer*` e `touch*` na `window`, em captura, e barre os de dedo (`pointerType === 'touch'`, `isTrusted`) fora das áreas. Deixe passar os toques que o próprio app injeta: os que o `patch.js` pediu (`bridge.tap`, guarde ponto e hora) e os que caem onde está o cursor do app (última posição de `__mwPointer`). Nesse caso, não use o `gameTouch` do jogo, que barra antes da página. Exemplo: Fight-O-Sphere 0.15.21, bandeiras de som e "?" (`FLAGS`, `touchOk`).
  - No modo `keyboard`, o `cursorAt()` devolve false e o app não desenha o cursor. O `patch.js` deve deixar a navegação de lado (`__mwNav` devolve false) e reagir a `window.__miniwebInput` quando o modo muda com o jogo aberto (exemplo: Fight-O-Sphere, função `nav()`).
- `touchPad` (app 0.15.19, commit `5e8a8ef`): o gamepad na tela daquele jogo; sem ele, vale o layout padrão (`assets/pad/default.json`, cujo `_doc` explica o formato).
  - `landscape` e `portrait` têm `area` (`screen`, ou `belowGame` em retrato, a área livre embaixo do quadrado 1:1) e `controls`.
  - Tipos: `dpad`, `abxy`, `button` (`shape` round com `r`, ou rect com `w`/`h`). Chaves: A B X Y L1 R1 L2 R2 START SELECT MENU (MENU abre a pausa do miniWEB).
  - Estados por tela (app 0.15.24): `touchPad.states = {nome: {show: [teclas | "DPAD"], send: {...}, icons: {tecla: ícone}}}` e `touchPad.state` = estado inicial. O `patch.js` troca com `MiniWebPad.padState(nome)` a cada tela.
    - O que fica fora de `show` some em 150 ms, depois que o dedo solta.
    - `send` do estado substitui o geral; `{}` desliga o remapeamento.
    - O D-pad não tem ícone. Um botão sem ícone mostra a letra.
    - Ícones: Tabler Icons (MIT), outline. Os do app ficam em `assets/pad/icons/` (21 de base: check, x, arrow-back-up, player-pause, menu-2, arrow-big-up/down, sword, swords, shield, run, jump-rope, bolt, flame, bomb, target-arrow, hand-grab, hand-stop, bow, axe, hammer). Os do pacote, em `<pacote>/icons/<nome>.svg`, vencem os do app. Mais ícones: `tools/pad-icons.sh nome...` (`TABLER_DIR` = cópia local).
    - Padrão usado: só A (✓) em telas de um botão; D-pad + A em escolhas; D-pad + A (✓) + B (voltar, `send: {}`) em menus; tudo com ícones de ação na fase. Exemplo: Fight-O-Sphere (`PAD` e `padFor` no `patch.js`).
  - Posição: `anchor` (tl t tr l c r bl b br) e `x`, `y` em unidades do menor lado da área, medidos para dentro.
  - `send` faz um botão agir como outro, ex.: `{"B": "DPAD_UP"}` (aceita as chaves e DPAD_UP/DOWN/LEFT/RIGHT).
  - Exemplo: Fight-O-Sphere, só D-pad, A e B (B = pular); sem MENU, a pausa fica no voltar do Android.
- Hover sem mouse: um gancho registra `mwHover(x, y, "rollOver"|"rollOut")`, que pega o objeto do topo em `stage.getObjectsUnderPoint` e dispara nele um `MouseEvent` que borbulha até o botão. O `patch.js` acende o botão selecionado (centro, em coordenadas do quadro = palco) e apaga o anterior. Não depende do cursor do app nem de eventos de mouse reais. Fight-O-Sphere 0.15.23 (`gameHover` no `patch.js`); o cursor do app fica só de reserva.
- `cursorHidden: true` (app 0.15.22, commit `ccad409`): o `cursorAt` continua mandando o mouse até o botão (hover real), mas o cursor do app nunca aparece, e o analógico direito e o R2 não movem nem clicam. Use quando a navegação do pacote já mostra a seleção pelo hover (Fight-O-Sphere, com `l2Cursor: false`).
- `cheats` aparecem no menu de pausa do miniWEB e chamam callbacks injetados no jogo (`scene`: só ativos naquela cena).
- `script` (`patch.js`) roda na página do Flash. Opções chegam em `window.__mwPatchOpts`; a ponte do app é `window.MiniWebPad` (`scene`, `cursorAt`, `cursorHand`, `safeTop`, toque real).
- Tipo de entrada (app 0.15.18, commit `9bc1a0a`):
  - `MiniWebPad.inputMode()` devolve `"gamepad"` (controle físico, embutido ou externo), `"keyboard"` (teclado alfabético externo ou mouse) ou `"touch"` (só a tela; o gamepad da tela aparece);
  - `MiniWebPad.inputName()` dá o nome do controle (no Retroid, "Retroid Pocket Controller") ou `""`;
  - `MiniWebPad.inputFamily()` dá `"xbox"`, `"playstation"` ou `"nintendo"` (pelo fabricante), ou `""`;
  - `window.__miniwebInput(mode, name, family)` é chamado pelo app quando o jogo começa e quando um dispositivo conecta ou desconecta.
  Os botões do gamepad da tela chegam com os mesmos keycodes do controle físico, então o modo `touch` já funciona com o mapeamento de controle. No modo `keyboard` o app não muda nada: teclado e mouse chegam direto ao jogo.

## Módulos compartilhados: `assets/patches/_modules/<id>/` (0.19.0)

- `module.json` = `{name, category, default, variants: [{file, sha256, swfpatch}]}`. O app aplica a variante em **qualquer** jogo (com ou sem pacote) cujo arquivo servido tenha esse nome e esse sha256. O patch do próprio pacote para o mesmo arquivo tem prioridade. Cada jogo ganha a opção `module:<id>` nas configurações.
- Use módulo quando o arquivo é **compartilhado entre jogos** (mesmo arquivo, mesmo sha256): telas de carregamento, intros de estúdio, bibliotecas. O que depende do código do jogo (ex.: o gancho `noScale`) fica no pacote.
- Outra versão do mesmo arquivo (sha256 diferente) = outra variante no mesmo módulo.
- Módulos existentes: `cn-loading-screen` (carregamento animado da CN, variante do Fight-O-Sphere; candidato: Sound Castle 2, `PreloadCNGraphicLoader`, sha256 31f52e46…). Registro de candidatos no miniWEB-db (`modules/<id>.json`).
- Detalhes: `docs/formats.md`, seção "Patch categories and shared modules".

## `hooks.json` (patch.py)

Lista de ganchos; `class` é regex sobre o nome completo da classe, `method` é regex que precisa casar o nome inteiro (`<init>` = construtor, `static nome`).

- Evento para a página: `{"class": "\\.GameEngine$", "method": "show\\w+|launchLevel", "event": "{m}", "args": ["$1", "campo"]}`. Chama `ExternalInterface.call("__mwEvent", evento, args...)`. `{m}` = método, `{c}` = classe; `$1` = 1º argumento do método, nome simples = propriedade de `this`.
- Callbacks (JS chama o jogo): `{"class": ..., "method": "showTC", "callbacks": {"mwWin": "onCheatWin"}}` registra `ExternalInterface.addCallback` para métodos da própria classe (privados também).
- Código: `{"class": ..., "method": ..., "code": [...], "locals": 10, "patch": "responsive", "note": "..."}`. Mini assembler AVM2:
  - sem operando: `getlocal0`, `getlocal1`, `dup`, `pop`, `swap`, `add`, `subtract`, `multiply`, `divide`, `negate`, `not`, `pushtrue`, `pushfalse`, `pushnull`, `convert_d`, `convert_s`, `istypelate`, `greaterthan`, `greaterequals`, `lessthan`, `lessequals`, `equals`, `strictequals`, `bitand`, `bitor`, `urshift`, `coerce_a`, `returnvalue`, `returnvoid`, `oplabel`, `getlocal2`, `getlocal3`, `pushundefined`;
  - nome: `["getproperty", "x"]`, `["setproperty", "x"]`, `["getlex", "flash.display::Stage"]`, `["findpropstrict", ...]`;
  - nome + nº de argumentos: `["callproperty", "f", 1]`, `["callpropvoid", "f", 0]`, `["constructprop", "flash.events::Event", 1]`;
  - valores: `["pushbyte", -2]`, `["pushshort", 400]`, `["pushstring", "noScale"]`, `["newarray", 0]`, `["newobject", n]` (n pares nome/valor da pilha), `["getlocal", 4]`, `["setlocal", 4]`;
  - desvios: `["iffalse", "L"]`, `iftrue`, `jump`, `iflt`, `ifgt`, `ifne`, `ifeq`, `ifge`, `ifle`, `ifstricteq`, `ifstrictne`, e o alvo `["label", "L"]`.
  - funções novas: `"functions": {"hover": {"params": 3, "locals": 4, "code": [...]}}` no gancho e `["newfunction", "hover"]` no `code` (cria a função, que guarda o escopo do método). Uso típico: `ExternalInterface.addCallback("mwHover", função)`, para o JS chamar código que o jogo não tem. Dentro dela: `getlocal1..3` = argumentos, `pushundefined`. Exemplo: Fight-O-Sphere, `mwHover` em `GameEngine.showTC`.
  - `"@nome"` = membro da própria classe pelo multiname do traço (obrigatório para slots privados/protegidos, ex.: `@assetId`, `@stage`). `"@pkg.Classe/membro"` = membro de **outra** classe pelo multiname do traço (protegidos também).
  - O código entra depois de `getlocal0; pushscope`. Termine sem deixar nada na pilha (ou com `returnvoid` se for substituir o método).
- O campo `patch` só documenta a qual opção o gancho pertence; o arquivo inteiro vira um `.swfpatch`.

## `hang.json` (hang.py)

Especificação por SWF de telas (o docstring de `hang.py` é a referência completa). Chaves usadas no Fight-O-Sphere:

| Chave | O que faz |
|---|---|
| `cover` | personagens (retângulo preto translúcido de menu, transições) ampliados onde forem colocados, para cobrir qualquer palco |
| `hang`, `hangSkip`, `titles`, `drop` | peças penduradas (correntes, placa, títulos) recebem o nome `mwHang_<y>_<drop>`; o gancho as põe em `y + (400 − H)/2 + drop·t` |
| `hangLayers` | camadas que acompanham a placa (banners, medalhões, fundo de caverna) |
| `shift` | placementos com deslocamento próprio (`dy`) |
| `fill` | forma na profundidade 1 com a cor de cada borda (reserva atrás da arte) |
| `fit` | camadas de cenário (escala 1) nomeadas `mwFit_<x>_<y>`; o gancho as escala por `max(W/600, H/400)` em volta do centro |
| `blur` | cópia desfocada e ampliada da arte atrás da tela (o Ruffle às vezes ignora o desfoque) |
| `patch` | retângulos lisos para tapar buracos da arte que um botão movido cobria |

O gancho de runtime (em `GUIContainer.added`, no hooks) lê esses nomes e uma tabela `<assetId>.<nome>=X,Y,dx,dy,hang` para botões que o jogo procura por nome (não podem ser renomeados).

## Bancada (scripts/ desta skill)

- `mkbench.sh jogo.zip pasta`: extrai o jogo, copia o Ruffle do app e o `index.html` da bancada.
- Servir: `python3 -I -m http.server 8765 --bind 127.0.0.1 --directory <pasta>/bench` (em segundo plano).
- Abrir no navegador do Claude: `http://127.0.0.1:8765/index.html?swf=<swf>&mw=600&r=<n>` (`r` muda a cada carga para fugir do cache; `h` = altura do palco, padrão 400; `mw` = largura mínima).
- A página expõe `__mw.events` (eventos dos ganchos com o tempo), `__key(code, down)`, `__tap(code)`, `__click(x, y)`, `__sleep(ms)`. Som forçado a 0.
- Para usar o `patch.js` do jogo: copie-o como `patchjs.js` e carregue um `flow.js` (exemplo em `bench/flow.fight-o-sphere.js`) com `await (0,eval)('(async()=>{'+await (await fetch('flow.js')).text()+'})()')`. Injetado depois do primeiro evento de tela, o `patch.js` fica na cena "boot": clique por coordenada.
- Cada chamada de JavaScript da ferramenta tem limite de ~45 s: divida esperas longas. Esconda o registro com `document.getElementById('log').style.display='none'` antes de capturas.
- O painel do navegador precisa estar visível (oculto, a página congela). Fim do teste: viewport `desktop` e fechar a aba.
- Sem o `patch.js`, a bancada mostra o palco inteiro em qualquer formato (sem o limite de 16:9 nem o quadrado 1:1 do app). Para conferir como o app faz, use o emulador (`aspect-test.sh`) ou o aparelho.

## Aparelho e emulador

- `source scripts/device.sh` (com `GAME=<id>`): `start`, `key BUTTON_A`, `raw nome`, `shot nome`, `grid saida.png a.png b.png ...`.
- Build de teste: `./build.sh build-debug` e `ad install -r build-debug/miniWEB.apk`. O jogo precisa estar baixado no aparelho pela aba Flashpoint do app.
- `aspect-test.sh <saída>` grava vídeo do emulador em 6 formatos (21:9 a retrato 20:9) e salva quadros e o brilho por quadro.
- Depurar a página no aparelho (DevTools/CDP) só com build temporária com `WebView.setWebContentsDebuggingEnabled(true)` marcada `// MWTMPDEBUG`. Nunca em release.
