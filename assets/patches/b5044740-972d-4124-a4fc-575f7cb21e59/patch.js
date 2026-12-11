/*
 * miniWEB patch for "Adventure Time: Righteous Quest" (Flashpoint b5044740, Bamtang 2010). Loaded into the Flash page
 * when the game's patches are on. Needs the SWF hooks of game.swfpatch (tools/flash/righteous-quest.hooks.json):
 * window.__mwEvent calls and the ExternalInterface callbacks mwBtn, mwLayout, mwHud, mwGoto, mwText, mwKeys, mwArrows
 * and the cheats.
 *
 * - responsive: the hooks put the stage in NO_SCALE and give the level's camera the stage's size, so the page gives the
 *   stage the screen's shape (1:1 to 16:9, at least 600x400) and scales it to fill the screen. The menus (600x400 art)
 *   are scaled up as far as their buttons stay on screen ("cover", capped by a safe box per screen); where they do not
 *   reach, a blurred copy of the screen fills the stage (mwLayout). The HUD's pieces go to the stage's corners (mwHud).
 * - navigation: every menu button is found by its instance name inside the game (mwBtn): the selected one shows the
 *   game's own hover art (its over state) and A clicks it with the game's own click listeners. No mouse, no cursor, no
 *   touch: nothing depends on coordinates. D-pad picks on the title; one-button screens just light their button.
 * - save: the game saves nothing. The level reached is kept here (localStorage); with more than level 1 reached, the
 *   title shows "LEVEL n" above PLAY (the highest reached; up/down picks another, or a tap/click on the line and its
 *   arrows, mwArrows) and PLAY starts there (the game's own screen change, mwGoto).
 * - instructions: the keys drawn on the art ("SPACE", "Z") show the button that sends them (mwKeys): the gamepad's
 *   letter in the art's font or its PlayStation symbol, the on-screen gamepad's icon in touch, the original with the
 *   keyboard. From MiniWebPad.keyGlyph (app 0.17.3+) or keyLabel; redrawn on "miniweb:keymap".
 * - input mode (MiniWebPad.inputMode(), updated by window.__miniwebInput): "gamepad" and "touch" (on-screen gamepad)
 *   get the navigation; "keyboard" (keyboard and mouse) gets the original game: no navigation, every touch passes.
 * - touch: a finger always reaches the game (its own buttons take taps). Touch in landscape (MiniWebPad.touchUi(),
 *   4th argument of window.__miniwebInput) has no on-screen gamepad on menus and no highlight; the highlight comes
 *   back on the first gamepad action and goes again on the next touch. Portrait touch keeps the pad and highlight.
 * - savestates (app 0.17.2+): window.__mwStateHooks.save() keeps this script's state with the game's; on
 *   "miniweb:stateloaded" it comes back (scene, selection, HUD offset) and the app is told the scene again.
 * Options (window.__mwPatchOpts): {responsive, navigation, instructions, cheats} from the game settings.
 * Cheats: window.__mwCheat(name, arg) -> mwInvul (toggle), mwJake (the game's own "JAKE" code), mwLife, mwWin (the game's own win: scorecard), mwLose.
 */
(function () {
    'use strict';
    var opts = window.__mwPatchOpts || {responsive: true, navigation: true};
    var P = window.__mwPatch = {scene: 'boot', sel: 0, W: 600, H: 400, s: 1, ox: 0, oy: 0, lit: null, level: 1};
    var bridge = window.MiniWebPad || null;
    var input = 'gamepad';
    if (bridge && bridge.inputMode) { try { input = String(bridge.inputMode() || 'gamepad'); } catch (e) { } }
    var touchUi = false, padUsed = false;   // touch in landscape; a gamepad action since the last touch
    if (bridge && bridge.touchUi) { try { touchUi = !!bridge.touchUi(); } catch (e) { } }
    function nav() { return opts.navigation !== false && input !== 'keyboard'; }
    function hl() { return nav() && (!touchUi || padUsed); }   // the selected button shows the game's hover
    function relight(was) { if (hl() === was) return; if (hl()) light(); else unlight(); }
    var prevInput = window.__miniwebInput;
    window.__miniwebInput = function (mode, name, family, tui) {
        if (prevInput) { try { prevInput.apply(this, arguments); } catch (x) { } }
        var was = nav(), wasHl = hl();
        input = String(mode || 'gamepad');
        if (tui !== undefined) touchUi = !!tui;
        relight(wasHl);
        if (nav() !== was) tellScene();
        levelText(); keys(true);
    };

    function player() { return document.querySelector('ruffle-player,ruffle-object,ruffle-embed'); }
    function call(name) {
        var p = player(), a = [].slice.call(arguments, 1);
        try { if (p && typeof p[name] === 'function') { var r = p[name].apply(p, a); return r === undefined ? true : r; } } catch (e) { }
        return false;
    }

    // ------------------------------------------------------------------ responsive stage
    function fit() {
        var p = player();
        if (!p) return;
        var vw = window.innerWidth, vh = window.innerHeight;
        var W = 600, H = 400;
        if (opts.responsive !== false) {
            // between 1:1 and 16:9 the stage takes the screen's shape; wider screens get 16:9 and portrait a square at the top
            var a = Math.max(1, Math.min(16 / 9, vw / vh));
            W = Math.max(600, Math.round(400 * a)); H = Math.max(400, Math.round(600 / a));
        }
        var s = Math.min(vw / W, vh / H), top = (vh - H * s) / 2;
        if (vw < vh) {   // portrait: below the camera cutout
            var cut = 0;
            if (bridge && bridge.safeTop) { try { cut = +bridge.safeTop() || 0; } catch (e) { } }
            top = Math.min(vh - H * s, Math.max(cut + 8, vh * 0.04));
        }
        var changed = W !== P.W || H !== P.H;
        P.W = W; P.H = H; P.s = s; P.ox = (vw - W * s) / 2; P.oy = top;
        p.style.cssText += ';position:fixed!important;left:' + P.ox + 'px!important;top:' + P.oy + 'px!important;width:' + W
            + 'px!important;height:' + H + 'px!important;transform:scale(' + s + ');transform-origin:0 0;max-width:none!important;max-height:none!important';
        if (changed) { setTimeout(layout, 60); setTimeout(hud, 60); }
    }
    window.addEventListener('resize', fit);
    [50, 300, 1000, 2500].forEach(function (t) { setTimeout(fit, t); });

    // a point of the 600x400 frame -> page coordinates (the frame is centred in the stage)
    function toPage(x, y) { return [P.ox + ((P.W - 600) / 2 + x) * P.s, P.oy + ((P.H - 400) / 2 + y) * P.s]; }

    // ------------------------------------------------------------------ menu layout (mwLayout)
    // safe box per screen (frame coordinates): what must stay on screen when the art is scaled up to cover the stage.
    // pop: the clip is the popup in front (mwLayout target 1); back: 'full' blurred backdrop where the art does not
    // reach, 'opaque' only while the popup is full-frame art (the level's title card: balloons over the level, then a
    // full card; redrawn while it plays), 'none' (popups over the level, story pages drawn on black).
    var SAFE = {
        title: {box: [118, 0, 492, 392], back: 'full'},
        help1: {box: [38, 2, 562, 392], back: 'full'},
        help2: {box: [38, 2, 562, 392], back: 'full'},
        story: {box: null, back: 'none'},
        intro: {box: [40, 20, 560, 380], back: 'opaque', pop: 1},
        popup: {box: [92, 30, 508, 388], back: 'none', pop: 1},
        score: {box: [80, 0, 520, 392], back: 'none', pop: 1},
        pausehelp: {box: [38, 2, 562, 392], back: 'none', pop: 1}
    };
    function layout() {
        var L = SAFE[P.scene];
        if (!L) return;
        var box = L.box, pop = L.pop ? 1 : 0;
        var W = P.W, H = P.H, cover = Math.max(W / 600, H / 400), s = 1;
        if (box) s = Math.max(1, Math.min(cover, (W / 2) / Math.max(300 - box[0], box[2] - 300), (H / 2) / Math.max(200 - box[1], box[3] - 200)));
        var x = 300 - 300 * s, y = 200 - 200 * s;
        var back = L.back !== 'none' && s < cover - 0.001;
        if (!back) { call('mwLayout', s, x, y, 0, 0, 0, 0, 0, 0, 0, 0, pop, false); return; }
        var k = 6, bw = Math.ceil(W / k), bh = Math.ceil(H / k), ba = cover / k;
        var btx = (W - 600 * cover) / 2 / k, bty = (H - 400 * cover) / 2 / k;
        var X0 = -(W - 600) / 2, Y0 = -(H - 400) / 2;
        call('mwLayout', s, x, y, bw, bh, ba, btx, bty, (X0 - x) / s, (Y0 - y) / s, k / s, pop, L.back === 'opaque');
    }
    // the title card changes from balloons to a full card while it plays: its backdrop follows
    setInterval(function () { if (P.scene === 'intro' && SAFE.intro.back === 'opaque') layout(); }, 200);
    // the HUD's pieces to the corners of the stage (mwHud moves them by the change of the margins)
    var hudAt = [0, 0];
    function hud() {
        if (P.scene !== 'game' && !POPUP[P.scene]) return;
        var dx = opts.responsive === false ? 0 : (P.W - 600) / 2, dy = opts.responsive === false ? 0 : (P.H - 400) / 2;
        if (dx === hudAt[0] && dy === hudAt[1]) return;
        if (call('mwHud', dx - hudAt[0], dy - hudAt[1])) hudAt = [dx, dy];
    }

    // ------------------------------------------------------------------ screens
    var SCREENS = {
        title: {buttons: ['btnToPlayGame', 'btnToInstructions'], row: true},
        help1: {buttons: ['btnToNext']},
        help2: {buttons: ['btnToPlay']},
        story: {buttons: ['btnNext']},
        popup: {buttons: ['btnBack']},
        score: {buttons: ['btnBack']},   // the level's scorecard (won, lost, game won): CONTINUE
        pausehelp: {buttons: ['btnToNext', 'btnToPlay']},   // the "?" of the HUD: instructions as popups (page 1, then 2)
        intro: {buttons: []}   // the level's title card: it closes by itself
    };
    // the on-screen gamepad follows the screen (touchPad.states in patch.json)
    var PAD = {title: 'title', help1: 'a', help2: 'a', story: 'a', popup: 'a', pausehelp: 'a', score: 'a', intro: 'none', game: 'game'};
    function tellScene() {
        var sc = SCREENS[P.scene];
        if (bridge && bridge.scene) { try { bridge.scene(P.scene, !!sc && nav()); } catch (e) { } }
        if (PAD[P.scene] && bridge && bridge.padState) { try { bridge.padState(PAD[P.scene]); } catch (e) { } }
    }
    var quiet = false;   // a screen change frees the old screen (its dropPopup): not a popup closing
    function hush() { quiet = true; setTimeout(function () { quiet = false; }, 0); }
    function setScene(name) {
        unlight();
        P.scene = name;
        P.sel = 0;
        tellScene();
        light();
        if (name === 'title') { P.start = saved(); levelText(); [80, 600].forEach(function (t) { setTimeout(levelText, t); }); }
        if (name !== 'game') keysSoon();
        if (SAFE[name]) [40, 700, 1600].forEach(function (t) { setTimeout(function () { if (P.scene === name) layout(); }, t); });
    }
    var POPUP = {popup: 1, pausehelp: 1, intro: 1, score: 1};
    var SCREEN_OF = {GuiMainMenu: 'title', GuiInstructions: 'help1', GuiInstructions2: 'help2', GuiGame: 'game'};
    var prevEvent = window.__mwEvent;
    window.__mwEvent = function (e, a) {
        if (prevEvent) { try { prevEvent.apply(this, arguments); } catch (x) { } }
        switch (e) {
            case 'screen':
                // PLAY tapped on the title (the game's own click goes to level 1): start at the chosen level instead
                if (a === 'GuiCutScene01' && P.scene === 'title' && P.start > 1 && !P.going) { var to = P.start; setTimeout(function () { startAt(to); }, 0); }
                P.going = false;
                hush();
                P.ready = false;   // its first button lights on 'ready'
                if (a === 'GuiGame') hudAt = [0, 0];   // a new HUD
                setScene(SCREEN_OF[a] || (/^GuiCutScene/.test(a) ? 'story' : 'boot'));
                break;
            case 'popup':
                hush();
                if (/^mcGuiIntroLevel/.test(a)) setScene('intro');
                else if (a === 'mcPopupCheat') setScene('game');   // typed with the keyboard
                else if (/^mcGuiInstructions/.test(a)) setScene('pausehelp');
                else if (/^mcGuiScorecard/.test(a)) setScene('score');
                else setScene('popup');
                break;
            case 'dropPopup':
                if (!quiet && POPUP[P.scene]) setScene('game');
                break;
            case 'ready':   // the screen's first tick: its buttons are built (a hover set before that can be undone)
                P.ready = true; light(); keys(true);
                break;
            case 'level':
                P.level = +a || 1;
                save(P.level);
                setTimeout(hud, 50); setTimeout(hud, 400);
                if (P.invul) setTimeout(function () { call('mwInvul', true); }, 300);
                break;
        }
    };

    // ------------------------------------------------------------------ selection: the game's own hover (mwBtn)
    var lightTry = 0;
    function light() {
        var sc = SCREENS[P.scene], name = P.scene, n = ++lightTry;
        if (!hl() || !sc || !sc.buttons.length) return;
        if (!P.ready && !POPUP[P.scene]) return;   // a screen: wait for its first tick ('ready')
        (function retry(k) {
            if (n !== lightTry || P.scene !== name) return;
            var b = btnName();
            if (b && call('mwBtn', b, 0) === true) { unlight(); if (call('mwBtn', b, 1)) P.lit = b; return; }
            // pausehelp: page 1 or 2, whichever is there
            if (sc.buttons.length > 1 && !sc.row) {
                for (var i = 0; i < sc.buttons.length; i++) if (call('mwBtn', sc.buttons[i], 0) === true) { P.sel = i; unlight(); if (call('mwBtn', sc.buttons[i], 1)) P.lit = sc.buttons[i]; return; }
            }
            if (k < 60) setTimeout(function () { retry(k + 1); }, 150);   // buttons come in with the screen's animation
        })(0);
    }
    function unlight() {
        if (P.lit) { call('mwBtn', P.lit, 2); P.lit = null; }
    }
    function btnName() { var sc = SCREENS[P.scene]; return sc && sc.buttons[P.sel]; }
    function click() {
        var sc = SCREENS[P.scene];
        if (!sc) return;
        var b = btnName();
        if (P.scene === 'pausehelp' || !b || call('mwBtn', b, 0) !== true) {
            for (var i = 0; i < sc.buttons.length; i++) if (call('mwBtn', sc.buttons[i], 0) === true) { b = sc.buttons[i]; break; }
        }
        if (!b) return;
        if (P.scene === 'title' && b === 'btnToPlayGame' && P.start > 1) { startAt(P.start); return; }
        P.lit = null;   // the click changes the screen (or the page); a new hover comes with it
        call('mwBtn', b, 3);
        // a click the game ignored (its button waits a moment before it takes clicks): light it again
        var name = P.scene;
        setTimeout(function () { if (P.scene === name) light(); }, 400);
    }

    // ------------------------------------------------------------------ save: the level reached
    var KEY = 'miniweb.righteousquest.level';
    function saved() { try { return Math.max(1, Math.min(4, parseInt(localStorage.getItem(KEY), 10) || 1)); } catch (e) { return 1; } }
    function save(l) { try { if (l > saved()) localStorage.setItem(KEY, String(l)); } catch (e) { } }
    P.start = saved();
    // the title's level line (a text item added to guiMainMenu.xml by the pack: "mwLevel")
    function levelText() {
        if (P.scene !== 'title') return;
        var top = saved();
        if (P.start > top) P.start = top;
        var show = top > 1 && opts.navigation !== false;
        call('mwText', 'mwLevel', show ? 'LEVEL ' + P.start : '');
        levelArrows(show && pointer());
    }
    function startAt(n) {
        unlight();
        P.going = true;
        if (n >= 4) call('mwGoto', 'GuiGame', 4);   // the boss comes right after level 3, without a story page
        else call('mwGoto', 'GuiCutScene0' + n, n);
    }

    // ------------------------------------------------------------------ key labels on the art (mwKeys)
    // The instructions and hints draw the keys as static texts of the art ("SPACE", "Z"). With the keyboard they stay;
    // with a gamepad they hide and the button that sends the key is drawn in their place (mwKeys), with the text's
    // matrix, colour transform and filters: the gamepad's letter in the art's own font, a PlayStation symbol, or the
    // on-screen gamepad's icon (touch). The button comes from MiniWebPad.keyGlyph(code) when the app has it, else from
    // keyLabel(code) and the pack's icons (touchPad.icons in patch.json).
    var KEYTEXT = {Space: 'SPACE', KeyZ: 'Z'};   // DOM key code -> the art's text
    var KEYMAX = {Space: 3.6, KeyZ: 1.1};   // widest label that fits its place, in text heights ("Z" sits in a small circle)
    // outlines of the game's key-art font (JottFLF, AssetLibrary font 77; tools/flash/glyphs.py): per letter its advance
    // and [op, x, y, ...] (0 moveTo, 1 lineTo) in units of the cap height, baseline at 0, y down
    var FONT = {
        'A': [0.99, [0,0.74,-1.02,1,0.68,-0.99,1,0.61,-0.95,1,0.54,-0.9,1,0.47,-0.84,1,0.4,-0.77,1,0.34,-0.69,1,0.27,-0.6,1,0.21,-0.5,1,0.15,-0.39,1,0.09,-0.28,1,0.05,-0.16,1,0.01,-0.03,1,0,-0.01,1,0.01,0,1,0.01,0.02,1,0.02,0.03,1,0.04,0.03,1,0.05,0.04,1,0.06,0.04,1,0.08,0.04,1,0.09,0.03,1,0.11,0.03,1,0.12,0.01,1,0.12,-0,1,0.14,-0.05,1,0.15,-0.09,1,0.16,-0.13,1,0.17,-0.16,1,0.19,-0.19,1,0.2,-0.21,1,0.21,-0.24,1,0.22,-0.26,1,0.22,-0.28,1,0.23,-0.3,1,0.24,-0.32,1,0.25,-0.34,1,0.29,-0.34,1,0.76,-0.39,1,0.8,-0.39,1,0.8,-0.39,1,0.8,-0.38,1,0.8,-0.37,1,0.8,-0.35,1,0.8,-0.32,1,0.8,-0.29,1,0.8,-0.25,1,0.8,-0.21,1,0.8,-0.17,1,0.79,-0.12,1,0.79,-0.06,1,0.78,0,1,0.78,0.02,1,0.79,0.03,1,0.8,0.04,1,0.81,0.05,1,0.82,0.06,1,0.84,0.06,1,0.85,0.06,1,0.86,0.05,1,0.88,0.05,1,0.89,0.03,1,0.9,0.02,1,0.9,0,1,0.91,-0.16,1,0.92,-0.31,1,0.92,-0.44,1,0.91,-0.56,1,0.89,-0.67,1,0.87,-0.76,1,0.85,-0.84,1,0.83,-0.91,1,0.8,-0.96,1,0.78,-0.99,1,0.76,-1.01,1,0.74,-1.02,1,0.74,-1.02,0,0.7,-0.87,1,0.71,-0.87,1,0.71,-0.86,1,0.72,-0.85,1,0.73,-0.82,1,0.74,-0.8,1,0.75,-0.77,1,0.76,-0.73,1,0.76,-0.69,1,0.77,-0.65,1,0.78,-0.61,1,0.79,-0.56,1,0.79,-0.51,1,0.79,-0.51,1,0.78,-0.51,1,0.78,-0.51,1,0.77,-0.51,1,0.77,-0.51,1,0.76,-0.51,1,0.35,-0.47,1,0.32,-0.46,1,0.34,-0.5,1,0.37,-0.54,1,0.4,-0.58,1,0.43,-0.62,1,0.46,-0.66,1,0.5,-0.69,1,0.53,-0.73,1,0.57,-0.77,1,0.6,-0.8,1,0.64,-0.83,1,0.67,-0.85,1,0.7,-0.87,1,0.7,-0.87]],
        'B': [1.06, [0,0.11,-0.12,1,0.07,-0.12,1,0.05,-0.11,1,0.03,-0.11,1,0.02,-0.1,1,0.01,-0.08,1,0.01,-0.07,1,0,-0.06,1,0.01,-0.04,1,0.01,-0.03,1,0.02,-0.02,1,0.03,-0.01,1,0.05,0,1,0.06,0,1,0.08,0,1,0.1,0,1,0.14,0,1,0.18,-0,1,0.22,-0,1,0.27,-0.01,1,0.33,-0.01,1,0.38,-0.02,1,0.44,-0.03,1,0.51,-0.04,1,0.57,-0.05,1,0.63,-0.06,1,0.69,-0.08,1,0.74,-0.1,1,0.8,-0.12,1,0.85,-0.14,1,0.89,-0.17,1,0.93,-0.2,1,0.96,-0.23,1,0.99,-0.27,1,1,-0.31,1,1.01,-0.36,1,1,-0.41,1,0.99,-0.46,1,0.97,-0.49,1,0.95,-0.52,1,0.92,-0.54,1,0.9,-0.56,1,0.87,-0.58,1,0.84,-0.59,1,0.82,-0.6,1,0.8,-0.6,1,0.77,-0.61,1,0.76,-0.61,1,0.75,-0.61,1,0.75,-0.61,1,0.75,-0.61,1,0.76,-0.62,1,0.77,-0.62,1,0.78,-0.63,1,0.8,-0.64,1,0.82,-0.65,1,0.83,-0.67,1,0.85,-0.69,1,0.86,-0.71,1,0.87,-0.74,1,0.88,-0.76,1,0.88,-0.8,1,0.87,-0.85,1,0.85,-0.89,1,0.82,-0.92,1,0.78,-0.95,1,0.74,-0.97,1,0.69,-0.98,1,0.63,-0.99,1,0.57,-1,1,0.51,-1,1,0.45,-1,1,0.39,-0.99,1,0.33,-0.98,1,0.28,-0.98,1,0.23,-0.97,1,0.18,-0.95,1,0.14,-0.94,1,0.11,-0.93,1,0.08,-0.93,1,0.07,-0.92,1,0.05,-0.9,1,0.05,-0.89,1,0.04,-0.88,1,0.04,-0.86,1,0.04,-0.85,1,0.05,-0.83,1,0.06,-0.82,1,0.07,-0.82,1,0.09,-0.81,1,0.1,-0.81,1,0.12,-0.81,1,0.16,-0.82,1,0.2,-0.84,1,0.24,-0.85,1,0.29,-0.85,1,0.33,-0.86,1,0.38,-0.87,1,0.42,-0.87,1,0.47,-0.88,1,0.51,-0.88,1,0.55,-0.88,1,0.59,-0.88,1,0.63,-0.87,1,0.66,-0.87,1,0.69,-0.86,1,0.72,-0.85,1,0.74,-0.83,1,0.75,-0.81,1,0.76,-0.79,1,0.76,-0.77,1,0.76,-0.75,1,0.74,-0.74,1,0.73,-0.72,1,0.71,-0.71,1,0.69,-0.69,1,0.66,-0.68,1,0.64,-0.67,1,0.61,-0.66,1,0.59,-0.65,1,0.57,-0.64,1,0.56,-0.64,1,0.54,-0.63,1,0.53,-0.62,1,0.53,-0.61,1,0.52,-0.6,1,0.52,-0.59,1,0.52,-0.58,1,0.52,-0.57,1,0.53,-0.56,1,0.53,-0.55,1,0.54,-0.54,1,0.55,-0.54,1,0.56,-0.54,1,0.58,-0.54,1,0.6,-0.53,1,0.63,-0.53,1,0.66,-0.53,1,0.69,-0.53,1,0.72,-0.52,1,0.75,-0.51,1,0.78,-0.5,1,0.81,-0.49,1,0.84,-0.47,1,0.86,-0.44,1,0.88,-0.41,1,0.89,-0.37,1,0.89,-0.34,1,0.87,-0.31,1,0.84,-0.28,1,0.8,-0.25,1,0.76,-0.23,1,0.71,-0.21,1,0.65,-0.19,1,0.59,-0.18,1,0.53,-0.16,1,0.48,-0.15,1,0.42,-0.14,1,0.37,-0.14,1,0.32,-0.13,1,0.28,-0.13,1,0.25,-0.12,1,0.24,-0.12,1,0.23,-0.12,1,0.24,-0.18,1,0.26,-0.23,1,0.27,-0.28,1,0.28,-0.34,1,0.29,-0.39,1,0.31,-0.44,1,0.32,-0.49,1,0.32,-0.55,1,0.33,-0.6,1,0.34,-0.66,1,0.34,-0.71,1,0.35,-0.77,1,0.35,-0.78,1,0.34,-0.8,1,0.33,-0.81,1,0.32,-0.82,1,0.31,-0.82,1,0.29,-0.82,1,0.28,-0.82,1,0.26,-0.82,1,0.25,-0.81,1,0.24,-0.8,1,0.23,-0.79,1,0.23,-0.77,1,0.22,-0.72,1,0.22,-0.66,1,0.21,-0.61,1,0.2,-0.56,1,0.2,-0.5,1,0.19,-0.45,1,0.18,-0.4,1,0.17,-0.34,1,0.16,-0.29,1,0.14,-0.23,1,0.13,-0.17,1,0.11,-0.12,1,0.11,-0.12]],
        'X': [0.88, [0,0.26,-0.96,1,0.25,-0.98,1,0.24,-0.98,1,0.23,-0.99,1,0.21,-0.99,1,0.2,-0.99,1,0.18,-0.98,1,0.17,-0.97,1,0.16,-0.96,1,0.16,-0.95,1,0.15,-0.93,1,0.15,-0.92,1,0.16,-0.9,1,0.18,-0.87,1,0.2,-0.83,1,0.22,-0.79,1,0.24,-0.75,1,0.26,-0.71,1,0.28,-0.68,1,0.3,-0.65,1,0.31,-0.62,1,0.33,-0.59,1,0.34,-0.57,1,0.34,-0.56,1,0.35,-0.56,1,0.34,-0.55,1,0.33,-0.54,1,0.32,-0.53,1,0.3,-0.5,1,0.27,-0.47,1,0.24,-0.43,1,0.21,-0.39,1,0.17,-0.34,1,0.13,-0.29,1,0.09,-0.22,1,0.05,-0.16,1,0.01,-0.09,1,0,-0.07,1,-0,-0.05,1,0,-0.03,1,0.01,-0.02,1,0.02,-0.01,1,0.03,0,1,0.04,0.01,1,0.06,0.01,1,0.07,0.01,1,0.09,0,1,0.1,-0.01,1,0.11,-0.02,1,0.15,-0.09,1,0.19,-0.16,1,0.23,-0.21,1,0.26,-0.26,1,0.29,-0.31,1,0.32,-0.35,1,0.35,-0.38,1,0.37,-0.41,1,0.39,-0.43,1,0.4,-0.44,1,0.41,-0.45,1,0.41,-0.45,1,0.41,-0.45,1,0.42,-0.43,1,0.43,-0.41,1,0.45,-0.38,1,0.46,-0.35,1,0.48,-0.31,1,0.5,-0.26,1,0.53,-0.22,1,0.55,-0.17,1,0.58,-0.12,1,0.6,-0.07,1,0.62,-0.03,1,0.63,-0.01,1,0.64,-0,1,0.66,0.01,1,0.67,0.01,1,0.68,0.01,1,0.7,0,1,0.71,-0.01,1,0.72,-0.02,1,0.73,-0.03,1,0.73,-0.05,1,0.73,-0.06,1,0.72,-0.08,1,0.7,-0.14,1,0.67,-0.2,1,0.64,-0.25,1,0.62,-0.31,1,0.59,-0.36,1,0.57,-0.4,1,0.55,-0.44,1,0.53,-0.48,1,0.52,-0.5,1,0.5,-0.53,1,0.5,-0.54,1,0.5,-0.54,1,0.5,-0.55,1,0.51,-0.56,1,0.53,-0.57,1,0.55,-0.6,1,0.58,-0.62,1,0.61,-0.65,1,0.64,-0.69,1,0.68,-0.72,1,0.72,-0.76,1,0.77,-0.8,1,0.81,-0.85,1,0.86,-0.89,1,0.87,-0.9,1,0.88,-0.91,1,0.88,-0.93,1,0.88,-0.94,1,0.87,-0.96,1,0.87,-0.97,1,0.85,-0.98,1,0.84,-0.99,1,0.83,-0.99,1,0.81,-0.99,1,0.79,-0.99,1,0.78,-0.97,1,0.73,-0.93,1,0.69,-0.89,1,0.64,-0.85,1,0.6,-0.82,1,0.57,-0.78,1,0.53,-0.75,1,0.51,-0.72,1,0.48,-0.7,1,0.46,-0.68,1,0.45,-0.66,1,0.44,-0.65,1,0.43,-0.65,1,0.43,-0.65,1,0.43,-0.66,1,0.42,-0.68,1,0.4,-0.7,1,0.39,-0.73,1,0.37,-0.76,1,0.36,-0.79,1,0.34,-0.82,1,0.32,-0.86,1,0.3,-0.89,1,0.28,-0.93,1,0.26,-0.96,1,0.26,-0.96]],
        'Y': [0.91, [0,0.44,-0.02,1,0.47,-0.15,1,0.49,-0.25,1,0.5,-0.34,1,0.5,-0.4,1,0.51,-0.43,1,0.51,-0.45,1,0.54,-0.48,1,0.57,-0.51,1,0.6,-0.54,1,0.63,-0.57,1,0.66,-0.6,1,0.69,-0.64,1,0.72,-0.67,1,0.76,-0.71,1,0.79,-0.75,1,0.82,-0.79,1,0.86,-0.84,1,0.89,-0.89,1,0.9,-0.91,1,0.9,-0.92,1,0.9,-0.94,1,0.89,-0.96,1,0.88,-0.97,1,0.87,-0.98,1,0.86,-0.98,1,0.85,-0.99,1,0.83,-0.99,1,0.82,-0.98,1,0.8,-0.97,1,0.79,-0.96,1,0.78,-0.93,1,0.76,-0.9,1,0.73,-0.87,1,0.71,-0.83,1,0.68,-0.8,1,0.65,-0.77,1,0.62,-0.73,1,0.59,-0.7,1,0.56,-0.67,1,0.53,-0.64,1,0.51,-0.62,1,0.49,-0.6,1,0.47,-0.58,1,0.46,-0.57,1,0.46,-0.57,1,0.39,-0.63,1,0.33,-0.69,1,0.28,-0.75,1,0.22,-0.81,1,0.18,-0.88,1,0.14,-0.95,1,0.13,-0.97,1,0.12,-0.98,1,0.1,-0.98,1,0.09,-0.99,1,0.07,-0.98,1,0.06,-0.98,1,0.05,-0.97,1,0.04,-0.96,1,0.03,-0.94,1,0.03,-0.92,1,0.03,-0.9,1,0.04,-0.88,1,0.06,-0.84,1,0.08,-0.81,1,0.11,-0.77,1,0.13,-0.74,1,0.16,-0.7,1,0.19,-0.67,1,0.22,-0.64,1,0.25,-0.6,1,0.28,-0.57,1,0.32,-0.54,1,0.35,-0.5,1,0.39,-0.47,1,0.39,-0.46,1,0.39,-0.45,1,0.39,-0.44,1,0.39,-0.42,1,0.38,-0.39,1,0.38,-0.35,1,0.37,-0.32,1,0.37,-0.27,1,0.36,-0.22,1,0.35,-0.17,1,0.34,-0.11,1,0.32,-0.05,1,0.32,-0.03,1,0.32,-0.01,1,0.33,0,1,0.34,0.01,1,0.35,0.02,1,0.37,0.03,1,0.38,0.03,1,0.39,0.02,1,0.41,0.02,1,0.42,0.01,1,0.43,-0.01,1,0.44,-0.02,1,0.44,-0.02]],
        'L': [0.96, [0,0.11,-0.04,1,0.13,-0.02,1,0.15,0,1,0.19,0.01,1,0.23,0.02,1,0.27,0.02,1,0.32,0.02,1,0.37,0.02,1,0.42,0.02,1,0.47,0.01,1,0.53,0,1,0.58,-0,1,0.63,-0.01,1,0.68,-0.02,1,0.72,-0.03,1,0.76,-0.04,1,0.8,-0.05,1,0.83,-0.05,1,0.85,-0.06,1,0.87,-0.07,1,0.88,-0.07,1,0.89,-0.09,1,0.9,-0.1,1,0.9,-0.12,1,0.9,-0.13,1,0.9,-0.15,1,0.89,-0.16,1,0.88,-0.17,1,0.86,-0.18,1,0.84,-0.18,1,0.82,-0.18,1,0.76,-0.16,1,0.69,-0.15,1,0.63,-0.13,1,0.56,-0.12,1,0.5,-0.11,1,0.44,-0.1,1,0.39,-0.1,1,0.34,-0.09,1,0.3,-0.09,1,0.26,-0.09,1,0.24,-0.1,1,0.22,-0.11,1,0.22,-0.12,1,0.22,-0.14,1,0.22,-0.16,1,0.22,-0.19,1,0.22,-0.22,1,0.23,-0.26,1,0.23,-0.31,1,0.24,-0.35,1,0.25,-0.4,1,0.26,-0.46,1,0.27,-0.51,1,0.29,-0.57,1,0.3,-0.62,1,0.32,-0.68,1,0.34,-0.74,1,0.36,-0.79,1,0.38,-0.85,1,0.4,-0.9,1,0.41,-0.92,1,0.41,-0.94,1,0.41,-0.95,1,0.4,-0.97,1,0.39,-0.98,1,0.37,-0.98,1,0.36,-0.98,1,0.35,-0.98,1,0.33,-0.98,1,0.32,-0.97,1,0.3,-0.96,1,0.29,-0.95,1,0.27,-0.9,1,0.25,-0.85,1,0.24,-0.8,1,0.22,-0.74,1,0.2,-0.68,1,0.18,-0.62,1,0.16,-0.55,1,0.15,-0.49,1,0.14,-0.43,1,0.12,-0.37,1,0.11,-0.31,1,0.1,-0.26,1,0.1,-0.21,1,0.09,-0.16,1,0.09,-0.12,1,0.1,-0.08,1,0.1,-0.06,1,0.11,-0.04,1,0.11,-0.04]],
        'R': [1.08, [0,0.38,-0.37,1,0.38,-0.37,1,0.39,-0.36,1,0.4,-0.35,1,0.42,-0.33,1,0.45,-0.31,1,0.48,-0.28,1,0.52,-0.25,1,0.55,-0.22,1,0.6,-0.19,1,0.65,-0.16,1,0.7,-0.12,1,0.75,-0.09,1,0.81,-0.06,1,0.87,-0.03,1,0.93,0,1,0.95,0.01,1,0.97,0.01,1,0.99,0.01,1,1,-0,1,1.01,-0.01,1,1.02,-0.02,1,1.03,-0.04,1,1.03,-0.05,1,1.03,-0.07,1,1.02,-0.08,1,1,-0.09,1,0.98,-0.1,1,0.91,-0.14,1,0.84,-0.18,1,0.78,-0.21,1,0.73,-0.25,1,0.68,-0.28,1,0.64,-0.3,1,0.61,-0.33,1,0.58,-0.35,1,0.56,-0.37,1,0.55,-0.38,1,0.54,-0.39,1,0.53,-0.39,1,0.54,-0.39,1,0.55,-0.4,1,0.57,-0.4,1,0.59,-0.4,1,0.62,-0.41,1,0.66,-0.42,1,0.69,-0.43,1,0.73,-0.44,1,0.77,-0.46,1,0.81,-0.48,1,0.85,-0.5,1,0.89,-0.52,1,0.92,-0.55,1,0.95,-0.58,1,0.98,-0.62,1,1.01,-0.66,1,1.02,-0.7,1,1.03,-0.75,1,1.03,-0.8,1,1.02,-0.84,1,1,-0.88,1,0.98,-0.92,1,0.94,-0.94,1,0.9,-0.97,1,0.85,-0.98,1,0.79,-1,1,0.73,-1,1,0.67,-1.01,1,0.6,-1.01,1,0.53,-1,1,0.45,-0.99,1,0.38,-0.97,1,0.3,-0.95,1,0.23,-0.93,1,0.16,-0.9,1,0.09,-0.87,1,0.07,-0.85,1,0.05,-0.84,1,0.05,-0.83,1,0.04,-0.81,1,0.04,-0.8,1,0.05,-0.78,1,0.05,-0.77,1,0.06,-0.76,1,0.08,-0.75,1,0.09,-0.75,1,0.11,-0.75,1,0.13,-0.75,1,0.18,-0.78,1,0.24,-0.8,1,0.29,-0.82,1,0.34,-0.84,1,0.39,-0.85,1,0.44,-0.86,1,0.48,-0.87,1,0.52,-0.88,1,0.56,-0.88,1,0.59,-0.89,1,0.63,-0.89,1,0.66,-0.89,1,0.67,-0.89,1,0.7,-0.89,1,0.72,-0.89,1,0.75,-0.88,1,0.78,-0.88,1,0.81,-0.87,1,0.84,-0.86,1,0.87,-0.85,1,0.89,-0.83,1,0.91,-0.81,1,0.92,-0.79,1,0.92,-0.76,1,0.91,-0.73,1,0.89,-0.69,1,0.87,-0.66,1,0.84,-0.64,1,0.81,-0.61,1,0.77,-0.59,1,0.73,-0.57,1,0.69,-0.56,1,0.65,-0.54,1,0.6,-0.53,1,0.56,-0.52,1,0.53,-0.51,1,0.49,-0.51,1,0.46,-0.5,1,0.43,-0.5,1,0.41,-0.5,1,0.4,-0.49,1,0.4,-0.49,1,0.4,-0.5,1,0.4,-0.52,1,0.41,-0.56,1,0.42,-0.61,1,0.43,-0.68,1,0.44,-0.75,1,0.44,-0.77,1,0.43,-0.79,1,0.42,-0.8,1,0.41,-0.81,1,0.4,-0.82,1,0.38,-0.82,1,0.37,-0.82,1,0.35,-0.82,1,0.34,-0.81,1,0.33,-0.79,1,0.32,-0.78,1,0.32,-0.76,1,0.31,-0.71,1,0.3,-0.66,1,0.29,-0.6,1,0.28,-0.54,1,0.27,-0.47,1,0.26,-0.4,1,0.25,-0.34,1,0.24,-0.27,1,0.22,-0.21,1,0.21,-0.14,1,0.2,-0.09,1,0.19,-0.04,1,0.18,-0.02,1,0.19,-0,1,0.19,0.01,1,0.2,0.02,1,0.22,0.03,1,0.23,0.03,1,0.24,0.03,1,0.26,0.03,1,0.27,0.03,1,0.29,0.02,1,0.3,0,1,0.3,-0.01,1,0.31,-0.03,1,0.31,-0.05,1,0.32,-0.07,1,0.32,-0.1,1,0.33,-0.13,1,0.34,-0.17,1,0.34,-0.2,1,0.35,-0.23,1,0.36,-0.26,1,0.36,-0.29,1,0.37,-0.32,1,0.37,-0.34,1,0.37,-0.36,1,0.38,-0.37,1,0.38,-0.37,1,0.38,-0.37]],
        '1': [0.71, [0,0.33,-0.03,1,0.48,-0.94,1,0.48,-0.95,1,0.48,-0.96,1,0.48,-0.97,1,0.47,-0.98,1,0.47,-0.99,1,0.46,-0.99,1,0.45,-1,1,0.44,-1,1,0.43,-1,1,0.42,-0.99,1,0.41,-0.99,1,0.4,-0.98,1,0.26,-0.92,1,0.25,-0.91,1,0.23,-0.89,1,0.23,-0.87,1,0.22,-0.86,1,0.22,-0.84,1,0.22,-0.83,1,0.23,-0.82,1,0.25,-0.81,1,0.26,-0.8,1,0.28,-0.8,1,0.3,-0.8,1,0.32,-0.81,1,0.34,-0.83,1,0.21,-0.05,1,0.21,-0.03,1,0.22,-0.02,1,0.22,-0.01,1,0.24,0.01,1,0.25,0.01,1,0.26,0.02,1,0.27,0.02,1,0.29,0.02,1,0.3,0.01,1,0.32,0,1,0.33,-0.01,1,0.33,-0.03,1,0.33,-0.03]],
        '2': [0.71, [0,0.07,-0.85,1,0.06,-0.84,1,0.05,-0.82,1,0.05,-0.81,1,0.06,-0.79,1,0.06,-0.78,1,0.07,-0.77,1,0.08,-0.76,1,0.1,-0.76,1,0.11,-0.75,1,0.13,-0.75,1,0.14,-0.76,1,0.16,-0.77,1,0.2,-0.81,1,0.24,-0.83,1,0.27,-0.85,1,0.31,-0.87,1,0.33,-0.88,1,0.36,-0.88,1,0.38,-0.88,1,0.4,-0.88,1,0.41,-0.87,1,0.42,-0.86,1,0.43,-0.85,1,0.43,-0.84,1,0.44,-0.81,1,0.43,-0.79,1,0.42,-0.76,1,0.4,-0.72,1,0.38,-0.69,1,0.35,-0.65,1,0.32,-0.61,1,0.29,-0.57,1,0.26,-0.52,1,0.22,-0.47,1,0.19,-0.43,1,0.16,-0.38,1,0.13,-0.32,1,0.1,-0.27,1,0.07,-0.22,1,0.05,-0.16,1,0.03,-0.1,1,0.02,-0.05,1,0.02,-0.03,1,0.02,-0.02,1,0.03,-0,1,0.04,0,1,0.05,0.01,1,0.07,0,1,0.12,-0.01,1,0.17,-0.02,1,0.22,-0.03,1,0.26,-0.04,1,0.31,-0.04,1,0.35,-0.04,1,0.39,-0.04,1,0.42,-0.03,1,0.45,-0.03,1,0.49,-0.02,1,0.52,-0.01,1,0.55,-0,1,0.56,-0,1,0.58,-0,1,0.59,-0.01,1,0.61,-0.02,1,0.62,-0.03,1,0.62,-0.04,1,0.63,-0.05,1,0.63,-0.07,1,0.62,-0.08,1,0.61,-0.1,1,0.6,-0.11,1,0.59,-0.12,1,0.57,-0.12,1,0.54,-0.13,1,0.51,-0.14,1,0.47,-0.15,1,0.43,-0.15,1,0.39,-0.15,1,0.35,-0.16,1,0.31,-0.16,1,0.27,-0.16,1,0.23,-0.15,1,0.2,-0.15,1,0.17,-0.14,1,0.17,-0.15,1,0.18,-0.17,1,0.19,-0.19,1,0.21,-0.23,1,0.24,-0.27,1,0.26,-0.32,1,0.29,-0.36,1,0.31,-0.4,1,0.34,-0.44,1,0.37,-0.47,1,0.4,-0.51,1,0.42,-0.55,1,0.45,-0.58,1,0.47,-0.61,1,0.49,-0.65,1,0.51,-0.68,1,0.53,-0.71,1,0.54,-0.75,1,0.55,-0.78,1,0.56,-0.81,1,0.56,-0.84,1,0.55,-0.87,1,0.54,-0.9,1,0.52,-0.93,1,0.49,-0.96,1,0.46,-0.98,1,0.42,-0.99,1,0.38,-0.99,1,0.34,-0.99,1,0.3,-0.99,1,0.26,-0.97,1,0.21,-0.96,1,0.17,-0.93,1,0.13,-0.91,1,0.1,-0.88,1,0.07,-0.85,1,0.07,-0.85]]
    };
    // the on-screen gamepad's icons (patch.json touchPad.icons; Tabler icons, 24x24, stroke 2)
    var PADICON = {A: 'snowflake', B: 'arrow-big-up', X: 'bomb'};
    var ICONS = {
        snowflake: ['M10 4l2 1l2 -1', 'M12 2v6.5l3 1.72', 'M17.928 6.268l.134 2.232l1.866 1.232', 'M20.66 7l-5.629 3.25l.01 3.458',
            'M19.928 14.268l-1.866 1.232l-.134 2.232', 'M20.66 17l-5.629 -3.25l-2.99 1.738', 'M14 20l-2 -1l-2 1', 'M12 22v-6.5l-3 -1.72',
            'M6.072 17.732l-.134 -2.232l-1.866 -1.232', 'M3.34 17l5.629 -3.25l-.01 -3.458', 'M4.072 9.732l1.866 -1.232l.134 -2.232',
            'M3.34 7l5.629 3.25l2.99 -1.738'],
        bomb: ['M15.349 5.349l3.301 3.301a1.2 1.2 0 0 1 0 1.698l-.972 .972a7.5 7.5 0 1 1 -5 -5l.972 -.972a1.2 1.2 0 0 1 1.698 0l.001 .001',
            'M17 7l1.293 -1.293a2.414 2.414 0 0 0 .707 -1.707a1 1 0 0 1 1 -1h1', 'M7 13a3 3 0 0 1 3 -3'],
        'arrow-big-up': ['M9 20v-8h-3.586a1 1 0 0 1 -.707 -1.707l6.586 -6.586a1 1 0 0 1 1.414 0l6.586 6.586a1 1 0 0 1 -.707 1.707h-3.586v8a1 1 0 0 1 -1 1h-4a1 1 0 0 1 -1 -1z']
    };
    // gamepad families: the face label of each Android button (A = bottom, B = right, X = left, Y = top)
    var FACE = {
        nintendo: {A: 'B', B: 'A', X: 'Y', Y: 'X'},
        playstation: {A: 'cross', B: 'circle', X: 'square', Y: 'triangle'}
    };
    var PS = {   // PlayStation symbols, drawn on a 24x24 box like the icons
        cross: ['M6 6L18 18', 'M18 6L6 18'],
        circle: ['M12 4.5a7.5 7.5 0 1 0 0.001 0z'],
        square: ['M5.5 5.5h13v13h-13z'],
        triangle: ['M12 4.5L19.5 18h-15z']
    };

    // SVG path data -> polylines [[x, y, x, y...], ...] (lines, cubic and quadratic curves, arcs; curves flattened)
    function svgPolys(d) {
        var t = d.match(/[a-zA-Z]|-?(?:\d*\.\d+|\d+\.?)(?:e-?\d+)?/g) || [], i = 0, polys = [], cur = null;
        var x = 0, y = 0, sx = 0, sy = 0, cmd = '', lcx = 0, lcy = 0, prev = '';
        function n() { return +t[i++]; }
        function to(px, py) { if (!cur) { cur = [x, y]; polys.push(cur); } cur.push(px, py); x = px; y = py; }
        function cubic(x1, y1, x2, y2, ex, ey) {
            var x0 = x, y0 = y;
            for (var k = 1; k <= 8; k++) {
                var u = k / 8, v = 1 - u;
                to(v * v * v * x0 + 3 * v * v * u * x1 + 3 * v * u * u * x2 + u * u * u * ex,
                   v * v * v * y0 + 3 * v * v * u * y1 + 3 * v * u * u * y2 + u * u * u * ey);
            }
            lcx = x2; lcy = y2;
        }
        function arc(rx, ry, rot, large, sweep, ex, ey) {
            var x0 = x, y0 = y;
            if (!rx || !ry) { to(ex, ey); return; }
            var ph = rot * Math.PI / 180, c = Math.cos(ph), s = Math.sin(ph);
            var dx = (x0 - ex) / 2, dy = (y0 - ey) / 2, x1 = c * dx + s * dy, y1 = -s * dx + c * dy;
            rx = Math.abs(rx); ry = Math.abs(ry);
            var l = x1 * x1 / (rx * rx) + y1 * y1 / (ry * ry);
            if (l > 1) { rx *= Math.sqrt(l); ry *= Math.sqrt(l); }
            var num = rx * rx * ry * ry - rx * rx * y1 * y1 - ry * ry * x1 * x1, den = rx * rx * y1 * y1 + ry * ry * x1 * x1;
            var f = Math.sqrt(Math.max(0, num / den)) * (large === sweep ? -1 : 1);
            var cx1 = f * rx * y1 / ry, cy1 = -f * ry * x1 / rx;
            var cx = c * cx1 - s * cy1 + (x0 + ex) / 2, cy = s * cx1 + c * cy1 + (y0 + ey) / 2;
            var a0 = Math.atan2((y1 - cy1) / ry, (x1 - cx1) / rx), a1 = Math.atan2((-y1 - cy1) / ry, (-x1 - cx1) / rx), da = a1 - a0;
            if (sweep && da < 0) da += 2 * Math.PI;
            if (!sweep && da > 0) da -= 2 * Math.PI;
            var steps = Math.max(2, Math.ceil(Math.abs(da) / (Math.PI / 12)));
            for (var k = 1; k <= steps; k++) {
                var a = a0 + da * k / steps;
                if (k === steps) to(ex, ey);
                else to(cx + c * rx * Math.cos(a) - s * ry * Math.sin(a), cy + s * rx * Math.cos(a) + c * ry * Math.sin(a));
            }
        }
        while (i < t.length) {
            if (/[a-zA-Z]/.test(t[i])) cmd = t[i++];
            var r = cmd === cmd.toLowerCase(), bx = r ? x : 0, by = r ? y : 0, C = cmd.toUpperCase();
            if (C === 'M') { x = bx + n(); y = by + n(); sx = x; sy = y; cur = [x, y]; polys.push(cur); cmd = r ? 'l' : 'L'; }
            else if (C === 'L') to(bx + n(), by + n());
            else if (C === 'H') to(bx + n(), y);
            else if (C === 'V') to(x, by + n());
            else if (C === 'C') { var c1 = [bx + n(), by + n(), bx + n(), by + n(), bx + n(), by + n()]; cubic.apply(null, c1); }
            else if (C === 'S') {
                var rx1 = /[CS]/.test(prev) ? 2 * x - lcx : x, ry1 = /[CS]/.test(prev) ? 2 * y - lcy : y;
                var c2 = [bx + n(), by + n(), bx + n(), by + n()]; cubic(rx1, ry1, c2[0], c2[1], c2[2], c2[3]);
            } else if (C === 'Q') {
                var q = [bx + n(), by + n(), bx + n(), by + n()];
                cubic(x + 2 / 3 * (q[0] - x), y + 2 / 3 * (q[1] - y), q[2] + 2 / 3 * (q[0] - q[2]), q[3] + 2 / 3 * (q[1] - q[3]), q[2], q[3]);
            } else if (C === 'A') { var a7 = [n(), n(), n(), n(), n(), bx + n(), by + n()]; arc.apply(null, a7); }
            else if (C === 'Z') { to(sx, sy); cur = null; }
            else { i++; continue; }
            prev = C;
        }
        return polys;
    }
    // stroke spec for mwKeys: paths of a viewBox (default 0 0 24 24, stroke 2 in 24) drawn `size` text-heights tall, centred
    function strokeSpec(paths, size, vb, stroke) {
        vb = vb && vb[2] > 0 && vb[3] > 0 ? vb : [0, 0, 24, 24];
        var u = size / Math.max(vb[2], vb[3]), cx = vb[0] + vb[2] / 2, cy = vb[1] + vb[3] / 2, sp = [0, 0xFFFFFF, size * (stroke || 1 / 12)];
        paths.forEach(function (d) {
            svgPolys(d).forEach(function (pl) {
                for (var k = 0; k < pl.length; k += 2) sp.push(k ? 1 : 0, +((pl[k] - cx) * u).toFixed(3), +((pl[k + 1] - cy) * u).toFixed(3));
            });
        });
        return sp;
    }
    // fill spec: a label in the art's font, centred, as tall as the text it replaces or narrowed to `max` text heights
    // (null when a letter is missing)
    function textSpec(s, max) {
        var w = 0, sp = [1, 0xFFFFFF, 0];
        for (var k = 0; k < s.length; k++) { if (!FONT[s[k]]) return null; w += FONT[s[k]][0]; }
        var x0 = -w / 2, z = Math.min(1, (max || 9) / w);
        for (k = 0; k < s.length; k++) {
            var g = FONT[s[k]], d = g[1];
            for (var j = 0; j < d.length; j += 3) sp.push(d[j], +((x0 + d[j + 1]) * z).toFixed(3), +((d[j + 2] + 0.5) * z).toFixed(3));
            x0 += g[0];
        }
        return sp;
    }
    function json(f, code) {
        if (!bridge || typeof bridge[f] !== 'function') return null;
        try { return JSON.parse(bridge[f](code) || 'null'); } catch (e) { return null; }
    }
    var ICON_SIZE = 1.3;   // icons a bit taller than the letters, like the on-screen gamepad shows them
    // what to draw for a key: null = the original art
    function keySpec(code) {
        var ICON = Math.min(ICON_SIZE, KEYMAX[code] || ICON_SIZE);   // the icon fits its place too
        if (opts.instructions === false || input === 'keyboard') return null;
        var g = json('keyGlyph', code);
        if (g && g.kind) {
            // app 0.17.3: {kind: 'icon', size, stroke, path} (one path, absolute M/L in a size x size box)
            var paths = g.paths || (g.path ? [g.path] : null);
            if (g.kind === 'icon' && paths && paths.length) {
                var vb = g.viewBox ? String(g.viewBox).split(/[\s,]+/).map(Number) : [0, 0, +g.size || 24, +g.size || 24];
                return strokeSpec(paths, ICON, vb, g.stroke ? +g.stroke / Math.max(vb[2], vb[3]) : 0);
            }
            if (g.kind === 'text' && g.text) return label(String(g.text).toUpperCase(), KEYMAX[code]);
            return null;   // 'original' (keyboard, or no button sends the key)
        }
        var l = json('keyLabel', code), b = l && l.button;   // older apps: keyLabel and the pack's own icons
        if (!b) return null;
        var mode = l.mode || input, fam = l.family || '';
        if (mode === 'touch' && PADICON[b]) return strokeSpec(ICONS[PADICON[b]], ICON);
        var face = (FACE[fam] && FACE[fam][b]) || l.label || b;
        if (PS[face]) return strokeSpec(PS[face], Math.min(1.05, ICON));
        return label(String(face).toUpperCase(), KEYMAX[code]);
    }
    function label(s, max) { return textSpec(s, max) || textSpec(s.replace(/[^A-Z0-9]/g, ''), max) || null; }
    var lastKeys = '';
    function keys(force) {
        if (P.scene === 'game' || P.scene === 'boot') return;
        var specs = [];
        for (var code in KEYTEXT) specs.push(KEYTEXT[code], keySpec(code));
        var sig = JSON.stringify(specs) + P.scene;
        if (!force && sig === lastKeys) return;
        lastKeys = sig;
        call('mwKeys', specs);
    }
    // the art of a screen comes in with its animation: draw again as it appears
    function keysSoon() { lastKeys = ''; [0, 150, 500, 1200, 2500].forEach(function (t) { setTimeout(function () { keys(true); }, t); }); }
    window.addEventListener('miniweb:keymap', function () { keys(true); });

    // ------------------------------------------------------------------ title: the level line takes taps (touch, mouse)
    // arrows beside "LEVEL n" (in the text's colour and glow): a tap on the left one picks the level below, anywhere
    // else on the line the one above. With a gamepad, up/down pick it (no arrows).
    var ARROWS = [0, -0.45, -0.42, 1, -1.05, 0, 1, -0.45, 0.42, 1, -0.45, -0.42, 2, 0.45, -0.42, 3, 1.05, 0, 3, 0.45, 0.42, 3, 0.45, -0.42];
    var levelBox = null;   // the line's bounds on the stage while it takes taps
    function pointer() { return input !== 'gamepad'; }   // touch and keyboard/mouse
    function levelArrows(show) {
        var r = call('mwArrows', show ? ARROWS : null);
        levelBox = show && r && r.length === 4 && r[2] > 0 ? r : null;
    }
    function onLevel(e) {
        if (!levelBox || P.scene !== 'title') return 0;
        var x = (e.clientX - P.ox) / P.s, y = (e.clientY - P.oy) / P.s, b = levelBox, m = b[3] * 0.6;
        if (x < b[0] - m || x > b[0] + b[2] + m || y < b[1] - m || y > b[1] + b[3] + m) return 0;
        return x < b[0] + b[3] * 1.2 ? -1 : 1;
    }
    var levelPtr = {};
    window.addEventListener('pointerdown', function (e) {
        var dir = onLevel(e);
        if (!dir) return;
        e.stopImmediatePropagation(); e.preventDefault();
        levelPtr[e.pointerId] = 1;
        var top = saved();
        P.start = dir > 0 ? (P.start % top) + 1 : ((P.start + top - 2) % top) + 1;
        levelText();
    }, {capture: true, passive: false});
    ['pointerup', 'pointercancel', 'pointermove'].forEach(function (t) {
        window.addEventListener(t, function (e) {
            if (!levelPtr[e.pointerId]) return;
            e.stopImmediatePropagation(); e.preventDefault();
            if (t !== 'pointermove') delete levelPtr[e.pointerId];
        }, {capture: true, passive: false});
    });

    // ------------------------------------------------------------------ touch: every finger reaches the game
    // a touch in landscape hides the highlight until the next gamepad action
    window.addEventListener('pointerdown', function (e) {
        if (e.pointerType !== 'touch' || !e.isTrusted || !padUsed) return;
        var was = hl(); padUsed = false; relight(was);
    }, {capture: true, passive: true});
    (function () {   // the page never scrolls (mouse moves fade in its overlay scroll bar)
        var st = document.createElement('style');
        st.textContent = 'html,body{overflow:hidden!important}::-webkit-scrollbar{display:none!important}';
        (document.head || document.documentElement).appendChild(st);
    })();

    // ------------------------------------------------------------------ gamepad actions
    // up/down/left/right, ok (A), back (B), start, select. Returns true when the action was used.
    window.__mwNav = function (action) {
        if (!nav()) return false;
        if (touchUi && !padUsed && P.scene !== 'game') {   // first gamepad action after a touch: just show the highlight
            padUsed = true; light(); return true;
        }
        padUsed = true;
        if (P.scene === 'game') {
            if (action === 'start') return call('mwBtn', 'btnHelp', 3) === true;   // the HUD's "?": pause with the instructions
            if (action === 'select') return call('mwBtn', 'btnSound', 3) === true;
            return false;
        }
        var sc = SCREENS[P.scene];
        if (!sc) return false;
        switch (action) {
            case 'left': case 'right':
                if (sc.row) { unlight(); P.sel = (P.sel + 1) % sc.buttons.length; light(); levelText(); }
                return true;
            case 'up': case 'down':
                if (P.scene === 'title' && P.sel === 0 && saved() > 1) {
                    var top = saved();
                    P.start = action === 'up' ? (P.start % top) + 1 : ((P.start + top - 2) % top) + 1;
                    levelText();
                }
                return true;
            case 'ok': case 'start':
                click(); return true;
            case 'back':
                if (P.scene !== 'title') click();   // one-button screens: B goes on too
                return true;
            case 'home':
                light(); return true;
            case 'select':
                return true;
        }
        return false;
    };
    window.__mwNavScene = function () { return P.scene; };

    // ------------------------------------------------------------------ savestates
    window.__mwStateHooks = {save: function () {
        return {scene: P.scene, sel: P.sel, ready: P.ready, level: P.level, start: P.start, lit: P.lit, hudAt: hudAt};
    }};
    window.addEventListener('miniweb:stateloaded', function (e) {
        var st = e.detail && e.detail.patch;
        lightTry++;   // a pending light() of the old timeline stops
        if (st) {
            P.scene = st.scene; P.sel = st.sel; P.ready = st.ready; P.level = st.level; P.start = Math.min(st.start, saved());
            P.lit = st.lit; hudAt = st.hudAt || [0, 0];   // the game's hover and HUD offset are back as they were
        } else {
            P.lit = null;   // a state from before this script kept its own: the game's hover state is unknown
        }
        tellScene();
        if (hl()) light(); else unlight();
        layout(); hud(); levelText(); keysSoon();
        if (P.invul) call('mwInvul', true);   // the cheat follows the pause menu, not the state
    });

    // ------------------------------------------------------------------ cheats
    var invulTimer = null;
    window.__mwCheat = function (name, arg) {
        if (name === 'mwInvul') {
            P.invul = !!arg;
            if (invulTimer) { clearInterval(invulTimer); invulTimer = null; }
            // a hit makes the player blink for 2 s and then ends his invulnerability: keep it on
            if (P.invul) invulTimer = setInterval(function () { if (P.scene === 'game') call('mwInvul', true); }, 400);
            return call('mwInvul', P.invul);
        }
        return call(name);
    };
})();
