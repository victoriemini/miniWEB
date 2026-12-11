/*
 * miniWEB patch for "Adventure Time: Righteous Quest" (Flashpoint b5044740, Bamtang 2010). Loaded into the Flash page
 * when the game's patches are on. Needs the SWF hooks of game.swfpatch (tools/flash/righteous-quest.hooks.json):
 * window.__mwEvent calls and the ExternalInterface callbacks mwBtn, mwLayout, mwHud, mwGoto, mwText and the cheats.
 *
 * - responsive: the hooks put the stage in NO_SCALE and give the level's camera the stage's size, so the page gives the
 *   stage the screen's shape (1:1 to 16:9, at least 600x400) and scales it to fill the screen. The menus (600x400 art)
 *   are scaled up as far as their buttons stay on screen ("cover", capped by a safe box per screen); where they do not
 *   reach, a blurred copy of the screen fills the stage (mwLayout). The HUD's pieces go to the stage's corners (mwHud).
 * - navigation: every menu button is found by its instance name inside the game (mwBtn): the selected one shows the
 *   game's own hover art (its over state) and A clicks it with the game's own click listeners. No mouse, no cursor, no
 *   touch: nothing depends on coordinates. D-pad picks on the title; one-button screens just light their button.
 * - save: the game saves nothing. The level reached is kept here (localStorage); with more than level 1 reached, the
 *   title shows "LEVEL n" above PLAY (the highest reached; up/down picks another) and PLAY starts there (the game's own screen change, mwGoto).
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
        if (nav() !== was) { levelText(); tellScene(); }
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
                P.ready = true; light();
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
        call('mwText', 'mwLevel', top > 1 && nav() ? 'LEVEL ' + P.start : '');
    }
    function startAt(n) {
        unlight();
        P.going = true;
        if (n >= 4) call('mwGoto', 'GuiGame', 4);   // the boss comes right after level 3, without a story page
        else call('mwGoto', 'GuiCutScene0' + n, n);
    }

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
        layout(); hud(); levelText();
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
