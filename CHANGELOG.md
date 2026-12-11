# Changelog

Cada versão vira uma release no GitHub com o APK. Enquanto não houver a 1.0, todas são **pré-releases** (canal *Nightly* do atualizador do app). Versões finais entram no canal *Estável*.

O texto de cada seção abaixo é o que aparece na release e na janela "atualização disponível" do app.

## 0.20.0

- Capas novas para os jogos do Flashpoint que têm arte no miniWEB-art: o logo do jogo sobre a imagem de fundo, como na tela de título. O app baixa as imagens uma vez e guarda no cache. Uma capa escolhida por você continua tendo prioridade. Primeiro jogo: Fight-O-Sphere.
- A lista de jogos com arte vem do miniWEB-db (campo `art`), então o app só procura imagens para esses jogos.

## 0.19.0

- Patches por categoria: as opções dos remasters agora mostram a categoria nas configurações do jogo (Tela, Controle, Trapaças e, no futuro, Tradução, Progresso, Correção, Gráficos, Áudio e Conquistas).
- Patches compartilhados (módulos): correções que o miniWEB aplica sozinho em todo jogo que tem o mesmo arquivo, com ou sem remaster. Cada jogo pode desligar um módulo nas configurações, na seção "Patches compartilhados".
- Primeiro módulo: a tela de abertura da Cartoon Network em tela cheia, que antes fazia parte do remaster do Fight-O-Sphere. Hoje ele cobre o Fight-O-Sphere. Outros jogos com outra versão dessa tela (como o Sound Castle 2) vão ganhar a sua variante.

## 0.18.1

- Reconhecimento de controles: o app agora traz a base de controles da libretro (autoconfig do RetroArch) e a SDL_GameControllerDB, com mais de mil controles. Para controles de outras marcas (8BitDo, PowerA e afins), a família (Xbox, PlayStation ou Nintendo) vem dessa base, e as instruções dos remasters mostram as letras ou os símbolos certos.
- Cada build sai com as duas bases atualizadas.
- O Retroid continua como antes.

## 0.18.0

- Base de dados própria: o app agora traz o [miniWEB-db](https://github.com/victoriemini/miniWEB-db), que guarda o que o miniWEB sabe de cada jogo do Flashpoint, além do que o Flashpoint informa.
- A página do jogo mostra o que a base sabe: o selo "Remaster miniWEB" na compatibilidade e, nos detalhes, desde qual versão o remaster existe, o estado dos controles (documentados, remapeados, testados) e o motor do jogo. Por enquanto: Righteous Quest e Fight-O-Sphere.
- Franquias corrigidas pela base substituem as do Flashpoint quando existirem.
- A lista de jogos cujo zip sumiu do servidor do Flashpoint passou a viver na base.

## 0.17.4

- Righteous Quest: as teclas das instruções do jogo agora mostram o botão em uso, desenhado na fonte e com as cores da própria arte. No controle aparece a letra do botão ou o símbolo do PlayStation, e no toque o ícone do botão do controle na tela. No teclado, fica a arte original.
- Righteous Quest: a linha "LEVEL n" do título ganhou setas e aceita toque. Tocar na seta da esquerda escolhe o nível de baixo, e no resto da linha o de cima. O PLAY das instruções também respeita o nível escolhido.
- Savestates: carregar um estado pelo menu de pausa espera o jogo voltar a rodar antes de devolver o estado do remaster.
- Limitação conhecida: ao carregar um estado salvo com um popup aberto, o destaque do botão do popup pode não aparecer até a próxima tela (o botão funciona normalmente).

## 0.17.3

- Para os criadores de remaster: as instruções do jogo podem mostrar o botão certo para cada jeito de jogar. No toque, aparece o mesmo ícone ou letra do botão do controle na tela. No controle físico, aparece o botão do controle, com os símbolos do PlayStation e as letras do Nintendo na posição certa. No teclado, fica a arte original. O desenho no jogo vem nas próximas versões dos remasters.
- Ícones novos do controle na tela: os símbolos do PlayStation (xis, círculo, quadrado e triângulo).

## 0.17.2

- Novo jeito de jogar por toque nos remasters: com a tela deitada, os menus do jogo ficam sem o controle na tela, e é só tocar nos botões do próprio jogo, sem destaque. Na fase, o controle na tela aparece como antes.
- Com a tela em pé (estilo Game Boy), continua o controle na tela, com o destaque no botão escolhido, e tocar direto no jogo também funciona.
- No controle físico, o destaque volta no primeiro botão apertado e some de novo no próximo toque. A troca acontece na hora, ao girar a tela ou conectar um controle.
- Righteous Quest: tocar em PLAY começa no nível escolhido.
- Os savestates guardam também o estado do remaster (tela atual e botão escolhido): carregar um estado salvo no meio de um menu ou de uma fase volta certinho, com o controle na tela no estado certo.
- Para os criadores de remaster: textos com `{Key:Space}`, `{Key:KeyZ}` etc. mostram o botão do controle que manda aquela tecla, e o `patch.js` pode perguntar o botão de uma tecla e saber quando o mapeamento muda (`docs/formats.md`).

## 0.17.1

- Remaster de **Adventure Time: Righteous Quest** (aba Flashpoint): tela que se ajusta a qualquer formato, câmera da fase do tamanho da tela, HUD nos cantos e menus com fundo desfocado.
- Os menus do jogo funcionam no controle, com o destaque do próprio jogo. Start mostra a ajuda da pausa e Select liga e desliga o som.
- O jogo guarda o nível alcançado, e a tela de título volta para o maior nível salvo, com escolha de nível.
- Cheats no menu de pausa: invencível, encher o poder do Jake, vida extra, vencer a fase e perder a fase.
- Os popups de dica, as instruções da pausa e os placares crescem para caber na tela, e o cartão de abertura da fase ocupa a tela toda.
- Savestates testados com o remaster: salvar e carregar no meio da fase funciona, e o save do nível continua intacto.
- Correção: se o aparelho não conseguir ler a imagem do jogo ao salvar o estado (por falta de memória de vídeo), o app avisa que não salvou, em vez de gravar um estado com a tela em branco.

## 0.17.0

- Os savestates dos jogos Flash agora são arquivos: continuam lá depois de fechar o jogo, de reiniciar o aparelho ou de reinstalar o app. Ficam ao lado do save, como `<nome>.state1`, `.state2` e `.state3`, cada um com a miniatura `.png` (o mesmo padrão do RetroArch), e vão pelo Syncthing.
- A lista de slots mostra a miniatura, a data e a hora de cada estado.
- Salvar mostra "Salvando o estado…" enquanto grava o arquivo. Na mesma sessão, carregar continua instantâneo.
- O save do jogo agora se chama `<nome>.sav` (o conteúdo continua sendo JSON). Os `.sav.json` antigos são renomeados sozinhos na próxima vez que o jogo abrir.
- Correção: jogos com caracteres como `:` no nome (por exemplo "Adventure Time: Righteous Quest 2") não gravavam o save na pasta escolhida.
- Documentação dos formatos de arquivo do miniWEB (`docs/formats.md`), base para as versões em outras plataformas.

## 0.16.0

- Savestates nos jogos Flash: no menu de pausa, **Salvar estado** e **Carregar estado**, com 3 slots, cada um com miniatura e hora. Funciona em qualquer tela, inclusive no meio da fase, e salvar ou carregar leva uma fração de segundo.
- Os estados valem até fechar o jogo (ainda não vão para arquivo). Se o jogo estiver baixando dados, o app pede para tentar de novo em seguida.
- O menu de pausa agora aparece traduzido ("PAUSED" em inglês, "PAUSA" em português).

## 0.15.25

- Jogos Shockwave (Director, `.dcr`) agora rodam, no DirPlayer embutido (emulador do Shockwave Player em WebAssembly, licença GPL-3.0).
- Aba Flashpoint: 195 jogos Shockwave do Cartoon Network entraram no catálogo, que passou de 679 para 874 jogos. A página do jogo mostra "Shockwave (DirPlayer)".
- A tela do jogo Shockwave se ajusta sozinha, e toque, cursor, setas e pausa funcionam.
- Um `.web` com um `.dcr` dentro (e sem `index.html`) também abre.
- Jogos do Flashpoint com pacote novo (cujo id interno difere do id do jogo) agora acham a entrada certa do catálogo e abrem pelo arquivo certo.
- Testado com Trick or Treat Beat!. Na seleção de fases desse jogo, toque no lado esquerdo do botão da fase (limitação conhecida do DirPlayer).

## 0.15.24

- O gamepad na tela agora pode mudar conforme a tela do jogo: só os botões que servem naquela tela aparecem, com ícones no lugar das letras. Os outros somem com uma transição suave, e um botão que está sendo apertado só some depois que você solta.
- Fight-O-Sphere:
  - título, história e abertura da fase: só o A, com ✓;
  - seleção de fases, vitória e derrota: D-pad e A (✓);
  - fase: D-pad, espada no A (ataca) e seta no B (pula);
  - menu de pausa do jogo: D-pad, A (✓) e B (voltar).
- Ícones do Tabler Icons (licença MIT). Os patches dos jogos também podem trazer ícones próprios.

## 0.15.23

- Fight-O-Sphere com controle ou gamepad na tela: o próprio jogo acende o botão selecionado, sem precisar do mouse do app por baixo. Funciona no título, na seleção de fases e no menu do jogo.

## 0.15.22

- Fight-O-Sphere com controle ou gamepad na tela: o cursor do app não aparece mais. O botão selecionado continua aceso e acompanha o D-pad. O R2 e o analógico direito não movem nem clicam, e o L2 não vira cursor.
- Para os patches dos jogos: nova opção para esconder o cursor do app, com o botão selecionado ainda aceso.

## 0.15.21

- Fight-O-Sphere com controle ou gamepad na tela: o dedo volta a funcionar nas duas bandeiras do placar (som e "?"). No resto do jogo o toque continua ignorado, e o cursor volta ao botão selecionado.

## 0.15.20

- Os patches dos jogos agora podem mudar conforme o modo de entrada (controle, teclado e mouse, ou toque): partes do patch que só valem em alguns modos, e se o toque do dedo no jogo chega até ele em cada modo.
- Fight-O-Sphere com controle ou gamepad na tela: o toque do dedo no jogo é ignorado (só os botões contam) e as instruções mostram os botões do controle.
- Fight-O-Sphere com teclado e mouse: o jogo fica como o original (textos com SPACEBAR, mouse de verdade, sem o cursor nem a navegação do app).

## 0.15.19

- Fight-O-Sphere: o gamepad na tela tem só o D-pad, o A e o B. O D-pad e o A fazem o mesmo que no controle físico; o B pula (igual a "para cima").
- O patch de cada jogo agora pode ter o seu próprio gamepad na tela (quais botões aparecem, onde ficam e o que cada um faz), como os overlays por jogo do RetroArch.
- Controles: nova opção "Esconder o gamepad na tela com controle" (ligada por padrão), como no AetherSX2. Desligada, o gamepad na tela aparece mesmo com controle, teclado ou mouse conectado.
- Menu de pausa: "Gamepad na tela" agora é só Ligado/Desligado.

## 0.15.18

- O app reconhece o controle conectado, como o RetroArch: ao abrir o jogo aparece "Controle: Retroid Pocket Controller" (o nome que o Android informa, com fabricante e produto). Ao conectar ou desconectar um controle durante o jogo, aparece um aviso.
- O gamepad na tela agora é automático: some quando há um controle físico (embutido ou externo) ou teclado/mouse externo, e aparece quando só há a tela de toque.
- Menu de pausa: nova opção "Gamepad na tela: Automático / Sempre / Nunca".
- Para os patches dos jogos: o modo de entrada (`gamepad`, `keyboard` ou `touch`), o nome do controle e a família (xbox, playstation, nintendo), com aviso quando mudam. Assim cada jogo pode ter um mapeamento para controle, outro para teclado e mouse e outro para o gamepad na tela.

## 0.15.17

- Gamepad na tela durante o jogo, como nos emuladores: D-pad, A/B/X/Y, L1/R1, L2/R2, Select, Start e um botão ≡ que abre o menu de pausa. Cada toque vale como o botão do controle físico, então os mapeamentos de cada jogo, os patches e os menus funcionam igual.
- Paisagem: os controles ficam translúcidos sobre as laterais do jogo. Retrato: o jogo fica no quadrado de cima e o gamepad embaixo (se sobrar pouco espaço, os controles ficam por cima do jogo).
- Vários dedos ao mesmo tempo; diagonais no D-pad; o dedo pode deslizar entre os botões; vibração leve ao apertar. Um toque fora dos controles continua indo para o jogo.
- O layout fica num arquivo (`assets/pad/default.json`), no modelo dos overlays do RetroArch.
- Por enquanto o gamepad aparece sempre, mesmo com controle físico conectado.
- As capturas (capa automática, "Usar esta tela como capa" e o fundo do menu de pausa) saem sem o gamepad.

## 0.15.16

- Busca: encontra os jogos do Flashpoint também pelo nome da franquia, mesmo quando ela não está no título (o Flashpoint tirou a franquia de muitos nomes em 2025: "Adventure Time: Fight-O-Sphere" virou "Fight-O-Sphere"). Vale para jogos com várias franquias e para os outros nomes delas ("Billy & Mandy", "Pokemon", "PPG").
- Página do jogo: nova linha "Franquias".
- Os nomes exibidos continuam os do Flashpoint.

## 0.15.15

- Fight-O-Sphere: a tela de carregamento da Cartoon Network (cinza, com LOADING, a barra e o logo CN) agora preenche a tela inteira, de 16:9 até 1:1 e em retrato, sem faixas pretas. O fundo pontilhado e a faixa diagonal crescem; LOADING, a barra e o logo continuam do tamanho original, no centro.

## 0.15.14

- Retrato: o jogo desce um pouco a partir do topo, abaixo do recorte da câmera de selfie quando o aparelho tem um, para nada ficar escondido atrás dele.
- Fight-O-Sphere, seleção de fases: a parede da caverna cresce até cobrir a tela, no lugar das faixas de cor lisa nas laterais (telas largas) e em cima e embaixo (telas quase quadradas).

## 0.15.13

- Fight-O-Sphere em celulares e tablets: ao girar a tela, placas, botões e cenários se reajustam na hora (antes só na tela seguinte).
- Retrato: o jogo fica num quadrado 1:1 no alto da tela; a parte de baixo fica livre (para um gamepad na tela, mais adiante).
- Telas mais largas que 16:9: o jogo para em 16:9, centralizado, com faixas pretas nas laterais, sem mostrar o que fica fora disso.
- Fundo vermelho da caverna (carregamento da fase, vitória, derrota e final): o degradê original cresce até cobrir a tela, então não há mais emenda de cor lisa nas laterais e embaixo.
- Removido o quadro amarelo antigo de seleção, que aparecia quando o cursor do miniWEB estava desligado.

## 0.15.12

- Fight-O-Sphere, transições entre telas: o cursor mostra o clique no botão, some durante a transição e só volta, já sobre o botão da tela nova, quando ela termina de aparecer.
- O hover confere se pegou: se o botão sob o cursor não acender (por exemplo, logo depois de um clique), o miniWEB aponta de novo para ele. Corrige o menu de pausa (RESUME, HOW TO PLAY, QUIT), onde o hover não funcionava.
- Corrigido: ao mover o cursor (R2 + D-pad ou analógico), o som de hover repetia sem parar, mesmo sem trocar de botão.
- Cursor mais bem posicionado na seleção de fases (dentro da entrada da caverna) e no menu de pausa (na parte vermelha do botão, longe do contorno e das palavras).
- Tela de carregamento da fase: as tochas e o fundo da caverna acompanham a placa e o medalhão, então a luz das tochas continua batendo na moldura. O mesmo fundo também acompanha a placa nas telas de vitória, derrota e final.

## 0.15.11

- Cursor do controle como um mouse de verdade: vira mãozinha sobre o que é clicável e os botões do jogo acendem (com o som de hover) quando o cursor passa por cima, inclusive na seleção de fases e ao navegar pelo D-pad.
- Corrigido: o hover do cursor não chegava aos jogos quando algum serviço de acessibilidade do aparelho estava ativo (por exemplo, a barra lateral do Game Assistant do Retroid).
- Fight-O-Sphere, tela de carregamento da fase: o cursor só aparece quando o carregamento termina e o botão mostra PLAY. O medalhão com a figura e as informações acompanha a placa com correntes, como os quadros das outras telas.
- How to play: a letra A fica centralizada na tecla.

## 0.15.10

- Fight-O-Sphere em telas mais altas que o jogo: os botões ganham espaço. PLAY do título, SKIP da história, PLAY da introdução da fase, CLOSE do How to play e os botões da vitória, da derrota e do final descem aos poucos até 1:1. O PLAY do título também vai para a direita até 16:9.
- Nas telas de vitória, derrota, final e How to play, o quadro com os textos acompanha a placa com correntes; textos, placar e setas acompanham o quadro.
- História: some a faixa vermelha embaixo do botão SKIP.
- How to play: a tecla do botão remapeado (por exemplo A) é igual às teclas de seta, com a letra amarela em negrito.
- Navegação dos menus pelo controle: o cursor do miniWEB aponta para o botão selecionado e o jogo mostra o destaque do próprio botão, no lugar do quadro amarelo. O analógico (ou R2) move o cursor a partir dali e A clica onde ele estiver; uma direção do D-pad volta o cursor para o primeiro botão da tela.

## 0.15.9

- Fight-O-Sphere: no título e na história, o cenário original (sem personagens, logo e botões) cresce até preencher a tela, de 16:9 a 1:1, no lugar do desfoque e da cor lisa.
- As transições entre telas (o escurecimento) cobrem a tela inteira, não só a área original do jogo.

## 0.15.8

- Fight-O-Sphere: as placas com correntes ficam na posição original do jogo em telas 3:2 ou mais largas e descem aos poucos até 1:1, onde as correntes começam na borda de cima (antes ficavam altas demais em telas quase quadradas).
- O texto do quadro de sair acompanha o quadro.
- Tela de título: as faixas mostram uma continuação desfocada do cenário, em vez de uma cor lisa.

## 0.15.7

- Fight-O-Sphere em telas mais altas ou mais largas que o jogo: as faixas pretas em volta do título, da história, da seleção de fase, da introdução das fases, da vitória, da derrota e do final passam a ser preenchidas com a cor da borda de cada fundo.
- O quadro da tela de sair sobe até as correntes laterais tocarem a borda de cima.

## 0.15.6

- Fight-O-Sphere em tela cheia: o fundo escuro dos menus (pausa, How to play, sair) cobre a tela inteira, e as placas com correntes (Menu, How to play, seleção de fase, Level, vitória, Try again, final) ficam penduradas na borda de cima, como o HUD.

## 0.15.5

- No Android 12 ou mais novo, depois da primeira atualização feita pelo app, as próximas instalam sem pedir confirmação de novo.

## 0.15.4

- Janela de novidades da atualização mais limpa: sem marcas de formatação nem a linha técnica do SHA-256.
- Testado: a 0.15.3 se atualizou pelo próprio app no Retroid Pocket Classic.

## 0.15.3

- **Atualização pelo próprio app.** Em Configurações avançadas → Atualizações: procurar sozinho ao abrir a biblioteca (no máximo a cada 6 horas), escolher o canal (*Nightly* = todas as builds de teste; *Estável* = só versões finais) e procurar agora. Mostra as novidades de todas as versões que você ainda não tem, baixa o APK do GitHub, confere o tamanho e o SHA-256 e instala (o Android pede confirmação na primeira vez).
- Cada build passa a ser publicada como pré-release no GitHub, com este changelog.

## 0.15.2

- **Jogos Flash pesados não quebram mais em aparelhos com WebView de 32 bits** (Retroid Pocket Classic, AYN Thor e outros portáteis). Antes, o Ruffle mostrava "Something went wrong" ou o jogo parava antes da fase (ex.: Fight-O-Sphere ao entrar em qualquer fase). Agora o build declara um máximo de 2 GB de memória no Ruffle, e o navegador reserva o espaço logo ao abrir.

## 0.15.1

- Sair de um jogo com patch pelo menu de pausa do miniWEB, com confirmação. Nova opção em Configurações avançadas → Geral: "Confirmar antes de sair".
- Fight-O-Sphere: HUD volta ao lugar ao girar a tela no meio da fase; trapaças com nome no idioma do app; fases trancadas puladas no seletor.

## 0.15.0

- **Patches de jogo** que se ligam e desligam por jogo, sem mexer no arquivo original.
- Fight-O-Sphere modernizado: tela responsiva (16:9 até 1:1), navegação completa pelo controle, instruções que mostram os botões do controle, turbo, trapaças no menu de pausa e save persistente.

## Versões anteriores

- 0.14.0: teclas presas em jogos Flash corrigidas; log de depuração.
- 0.13.x: barra superior estilo GameNative; jogos do Flashpoint como `.web`; catálogo do Flashpoint atualizado.
- 0.12.0: aba Flashpoint (coleção Cartoon Network).
- 0.11.0: interface em inglês e português; logo.
- 0.6.0 a 0.10.0: player offline de jogos web, biblioteca para controle, menu de pausa, jogos Flash no Ruffle com cursor virtual.
