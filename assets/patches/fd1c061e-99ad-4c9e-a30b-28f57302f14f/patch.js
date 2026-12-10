/*
 * miniWEB patch for "Fight-O-Sphere" (Flashpoint fd1c061e). Loaded into the Flash page when the game's patches are on.
 * Needs the SWF hooks (window.__mwEvent calls and ExternalInterface callbacks) injected by the app.
 *
 * - responsive: the game uses StageScaleMode.NO_SCALE and draws the level beyond its 600x400 frame, so the stage
 *   gets the screen's aspect ratio (at least 600x400) and is scaled to fill the screen: no bars, no stretching.
 * - navigation: the app sends gamepad actions to window.__mwNav(action) while a menu screen is shown; each screen
 *   has its buttons (from GUI_structure.xml); the app's stick cursor points at the selected one (the game shows its
 *   hover state) and "ok" clicks it (no marker without the app's cursor). After the stick moved
 *   the cursor, the app sends "home": back to the screen's first button.
 * - hover: the selected button gets the game's own rollOver (SWF hook mwHover), with no mouse and no cursor drawn;
 *   the app's cursor (below) is only the fallback when the hook is missing.
 * - pointer: the app's cursor is a mouse for the page (hover events) and is reported here too
 *   (window.__mwPointer(x, y), page pixels): after a touch Ruffle needs a pointerenter before mouse moves count again,
 *   so the game gets its hover (buttons light up, with their sound); Ruffle's cursor style (pointer over buttons) goes
 *   back to the app (MiniWebPad.cursorHand), which draws a hand.
 * - input mode (the app's MiniWebPad.inputMode(), updated by window.__miniwebInput): "gamepad" and "touch" (on-screen
 *   gamepad) get the navigation above; "keyboard" (keyboard and mouse) gets the original game: no cursor of the app,
 *   no navigation, the real mouse clicks and hovers by itself.
 * - touch: with the gamepad (built-in, external or on-screen) a finger on the game does nothing, except on the HUD's
 *   two flags (sound and "?"), so the on-screen gamepad needs no Start/Select. The app's own taps (A on a button,
 *   a click under its cursor) are touches too: they pass because they land where this script asked or where the
 *   app's cursor is. Keyboard and mouse: every touch passes.
 * Options (window.__mwPatchOpts): {responsive: bool, navigation: bool, ...} from the game settings.
 * Cheats: window.__mwCheat(callback, arg) calls the game's ExternalInterface callbacks (mwInvul, mwCoins, mwWin, mwLose).
 */
(function () {
    'use strict';
    var opts = window.__mwPatchOpts || {responsive: true, navigation: true};
    var P = window.__mwPatch = {scene: 'boot', sel: 0, W: 600, H: 400, s: 1, ox: 0, oy: 0, pause: 0};
    var bridge = window.MiniWebPad || null;   // the app (scene changes drive the gamepad navigation)
    // input mode: the navigation is for the gamepad (built-in, external or on-screen), not for keyboard and mouse
    var input = 'gamepad';
    if (bridge && bridge.inputMode) { try { input = String(bridge.inputMode() || 'gamepad'); } catch (e) { } }
    function nav() { return opts.navigation && input !== 'keyboard'; }
    var prevInput = window.__miniwebInput;
    window.__miniwebInput = function (mode) {
        if (prevInput) { try { prevInput.apply(this, arguments); } catch (x) { } }
        var was = nav();
        input = String(mode || 'gamepad');
        if (nav() === was) return;
        if (nav()) { place(); ensureHover(P.scene, 0); }   // back to the gamepad: the cursor comes to the button
        else {
            gameHover(null);   // the real mouse takes over
            if (bridge && bridge.cursorAt) { try { bridge.cursorAt(-1, -1); bridge.cursorHand(false); } catch (e) { } }
        }
    };

    function player() { return document.querySelector('ruffle-player,ruffle-object,ruffle-embed'); }

    // ------------------------------------------------------------------ responsive stage
    function fit() {
        var p = player();
        if (!p) return;
        var vw = window.innerWidth, vh = window.innerHeight;
        if (!opts.responsive) { P.W = 600; P.H = 400; P.s = Math.min(vw / 600, vh / 400); P.ox = (vw - 600 * P.s) / 2; P.oy = (vh - 400 * P.s) / 2; place(); return; }
        // between 1:1 and 16:9 the stage takes the screen's shape; wider screens get 16:9 (centred, black at the
        // sides) and portrait screens a 1:1 square at the top (the space below is for a touch gamepad)
        var a = Math.max(1, Math.min(16 / 9, vw / vh));
        var W = Math.max(600, Math.round(400 * a)), H = Math.max(400, Math.round(600 / a));
        var s = Math.min(vw / W, vh / H);
        // portrait: a gap at the top, below the camera cutout if there is one, so the game is not cut by it
        var top = 0;
        if (vw < vh) {
            var cut = 0;
            if (bridge && bridge.safeTop) { try { cut = +bridge.safeTop() || 0; } catch (e) { } }
            top = Math.min(vh - H * s, Math.max(cut + 8, vh * 0.04));
        }
        P.W = W; P.H = H; P.s = s; P.ox = (vw - W * s) / 2; P.oy = vw < vh ? top : (vh - H * s) / 2;
        p.style.cssText += ';position:fixed!important;left:' + P.ox + 'px!important;top:' + P.oy + 'px!important;width:' + W
            + 'px!important;height:' + H + 'px!important;transform:scale(' + s + ');transform-origin:0 0;max-width:none!important;max-height:none!important';
        place();
    }
    window.addEventListener('resize', function () {
        fit();
        // the HUD is anchored to the stage top when a level starts: anchor it again for the new stage height
        setTimeout(function () { if (P.scene === 'game') callback('mwHud', null); }, 250);
    });
    [50, 300, 1000, 2500].forEach(function (t) { setTimeout(fit, t); });

    // a point of the 600x400 frame -> page coordinates (the frame is centered in the stage)
    function toPage(x, y) { return [P.ox + ((P.W - 600) / 2 + x) * P.s, P.oy + ((P.H - 400) / 2 + y) * P.s]; }

    // ------------------------------------------------------------------ screens and buttons (frame coordinates)
    // x, y, w, h in the 600x400 frame; dx, dy, hang: the responsive layout of the SWF hook (fight-o-sphere.hooks.json,
    // the same numbers): x + dx * tw (tw: 0 at 3:2 .. 1 at 16:9), y + dy * t + hang * ((400 - H) / 2 + 37.25 * t)
    // (t: 0 at 3:2 .. 1 at 1:1; hang: follows the chained plate)
    function B(x, y, w, h, dx, dy, hang) { return {x: x, y: y, w: w, h: h, dx: dx || 0, dy: dy || 0, hang: hang || 0}; }
    var SCREENS = {
        title: {buttons: [B(508.5, 352.4, 168, 72, 40, 50)]},
        story: {buttons: [B(298.9, 361.7, 158, 66, 0, 40)], back: 0},
        levels: {buttons: [B(106.9, 246, 171, 279), B(302.9, 246, 171, 279), B(501.9, 246, 171, 279)], row: true, keep: true, tip: [0, -0.02]},   // in the cave's mouth
        levelintro: {buttons: [B(300.1, 366.6, 168, 72, 0, 45)], wait: true},   // PLAY appears when the level is loaded
        menu: {buttons: [B(300.1, 164.1, 284, 62), B(300.1, 237.7, 284, 54), B(300.1, 316.2, 284, 56)], back: 0, start: 0, tip: [0.34, -0.22]},   // wide: the red part after the label
        help: {buttons: [B(301.5, 362.8, 166, 64, 0, 35)], back: 0, start: 0, sub: true, left: B(52, 250.1, 37, 70, 0, 0, 1), right: B(545.9, 248.4, 37, 70, 0, 0, 1)},
        quit: {buttons: [B(207.8, 339.7, 156, 64), B(389.6, 339.9, 162, 68)], row: true, back: 1, initial: 1, sub: true},
        win: {buttons: [B(197.5, 361.9, 162, 68, 0, 45), B(382.3, 360.9, 162, 68, 0, 45)], row: true},   // Menu (next level) first
        lose: {buttons: [B(196.9, 363.1, 162, 68, 0, 45), B(391.5, 359.8, 156, 60, 0, 45)], row: true, initial: 1},
        final: {buttons: [B(299.6, 361.8, 162, 68, 0, 45)]}
    };
    function clamp01(v) { return Math.max(0, Math.min(1, v)); }
    // where the button is now, in frame coordinates
    function at(b) {
        var t = clamp01((P.H - 400) / 200), tw = clamp01((P.W - 600) / 111.111);
        return {x: b.x + b.dx * tw, y: b.y + b.dy * t + b.hang * ((400 - P.H) / 2 + 37.25 * t), w: b.w, h: b.h};
    }
    var lastLevel = 0;

    // level states from the game's save ("l:<state><coins><flag>..." in the session string; state l = locked)
    function lockedLevels() {
        try {
            for (var i = 0; i < localStorage.length; i++) {
                var k = localStorage.key(i);
                if (!/CN_AdventureTime4_2_STANDALONE$/.test(k)) continue;
                var m = /l:([a-z0-9]+)\|/.exec(atob(localStorage.getItem(k)));
                if (!m) return [];
                return (m[1].match(/[a-z]\d*/g) || []).map(function (t) { return t.charAt(0) === 'l'; });
            }
        } catch (e) { }
        return [];
    }

    // the on-screen gamepad follows the screen (touchPad.states in patch.json; app 0.15.24+, MiniWebPad.padState)
    var PAD = {title: 'a', story: 'a', levelintro: 'a', final: 'a', levels: 'row', win: 'row', lose: 'row',
        menu: 'pause', help: 'pause', quit: 'pause', game: 'game'};
    function padFor(name) {
        if (PAD[name] && bridge && bridge.padState) { try { bridge.padState(PAD[name]); } catch (e) { } }
    }
    function setScene(name, sub) {
        if (P.scene === name) return;
        if (P.scene === 'levels') lastLevel = P.sel;
        P.scene = name;
        var sc = SCREENS[name];
        P.sel = P.sel0 = sc ? (name === 'levels' ? lastLevel : (sc.initial || 0)) : 0;
        // the cursor shows the clicked button for a moment, then hides during the screen's transition and comes
        // back on the new screen's first button once it is open (screenReady) and, for the level intro, loaded
        P.opened = false; P.loaded = !(sc && sc.wait); P.ready = false;
        if (bridge && bridge.scene) { try { bridge.scene(name, !!sc); } catch (e) { } }
        padFor(name);
        setTimeout(function () { if (P.scene === name && !P.ready) place(); }, 180);
        // fallback: screens opened without the game's Screen class (the pause menu's pages) have no screenReady
        setTimeout(function () { if (P.scene === name && !P.opened) { P.opened = true; readyCheck(); } }, (sub || (sc && sc.sub)) ? 450 : 2500);
    }
    function readyCheck() {
        var was = P.ready;
        P.ready = P.opened && P.loaded;
        if (!P.ready || was) return;
        // the screen's content fades in after its opening: the cursor comes once the buttons are there
        var name = P.scene;
        setTimeout(function () { if (P.scene === name && P.ready) { place(); ensureHover(name, 0); } }, 400);
    }
    // the cursor always points at a button, so Ruffle should show its hand: if not, the pointerenter was lost
    // (Ruffle drops events while its core is busy) or the button was not there yet; send it again
    var usesGameHover = false;   // the game lights its buttons itself (mwHover): Ruffle shows no hand to check
    function ensureHover(name, n) {
        setTimeout(function () {
            var c = canvas();
            if (usesGameHover || P.scene !== name || !P.ready || !nav() || !c || !c.style || c.style.cursor === 'pointer' || n >= 8) return;
            mouseOut = true;
            place();
            ensureHover(name, n + 1);
        }, 300);
    }

    // events from the game (SWF hooks)
    var prevEvent = window.__mwEvent;
    window.__mwEvent = function (e) {
        if (prevEvent) { try { prevEvent.apply(this, arguments); } catch (x) { } }
        switch (e) {
            case 'showTC': setScene('title'); break;
            case 'showStory': setScene('story'); break;
            case 'showChoiceMenu': setScene('levels'); break;
            case 'showTCLevel': setScene('levelintro'); break;
            case 'screenReady': if (!P.opened) { P.opened = true; readyCheck(); } break;
            case 'levelReady': P.loaded = true; readyCheck(); break;
            case 'launchLevel': case 'retryLevel': case 'nextLevel':
                setScene('game');
                if (P.invul) setTimeout(function () { callback('mwInvul', true); }, 300);   // stays on across levels
                break;
            case 'showMenu': setScene('menu'); P.pause = 1; break;
            case 'menu.switchToHelpMenu': setScene('help'); P.helpFromMenu = true; break;
            case 'menu.switchToQuitMenu': setScene('quit'); break;
            case 'menu.switchToMenu': setScene('menu', true); break;
            case 'showHowtoPlayInGame': setScene('help'); P.helpFromMenu = false; P.pause = 1; break;
            case 'closeHowToPlayInGame': setScene('game'); P.pause = 1; break;
            case 'switchPause':
                // the first switchPause after opening a menu is the pause itself; the next one is the resume
                if (P.pause > 0) { P.pause--; }
                else if (P.scene === 'menu' || P.scene === 'help' || P.scene === 'quit') setScene('game');
                break;
            case 'showWinMenu': setScene('win'); break;
            case 'showLoseMenu': setScene('lose'); break;
            case 'showFinalWinMenu': setScene('final'); break;
        }
    };

    // ------------------------------------------------------------------ selection: the app's cursor
    // the game's own hover (SWF hook mwHover(x, y, type): a rollOver/rollOut event to the button at a frame point),
    // so no mouse and no cursor are needed; without the hook (older pack), the app's cursor below
    var lit = null;
    function gameHover(pt) {
        var p = player();
        if (!p || typeof p.mwHover !== 'function') return false;
        try {
            if (lit && (!pt || lit[0] !== pt[0] || lit[1] !== pt[1])) p.mwHover(lit[0], lit[1], 'rollOut');
            if (pt) p.mwHover(pt[0], pt[1], 'rollOver');
            lit = pt;
            return true;
        } catch (e) { return false; }
    }
    function place() {
        var sc = SCREENS[P.scene];
        if (!nav() || !sc || !P.ready) {
            lit = null;   // the screen changed: its buttons are gone
            if (bridge && bridge.cursorAt && sc && !P.ready && nav()) { try { bridge.cursorAt(-1, -1); } catch (e) { } }   // hidden
            return;
        }
        var b = at(sc.buttons[P.sel] || sc.buttons[0]);
        if (gameHover([b.x, b.y])) { usesGameHover = true; return; }   // the button's center, in the frame (= stage coordinates)
        // the cursor's tip in the lower right part of the button, clear of its centered label (sc.tip: other spot)
        var f = sc.tip || [0.28, 0.08];
        var tip = toPage(b.x + b.w * f[0], b.y + b.h * f[1]);
        var ok = false;
        if (bridge && bridge.cursorAt) { try { ok = bridge.cursorAt(tip[0], tip[1]); } catch (e) { } }
        if (ok) hoverAt(tip[0], tip[1]);
    }

    // ------------------------------------------------------------------ clicks
    function canvas() {
        var p = player();
        return (p && p.shadowRoot && p.shadowRoot.querySelector('canvas')) || p;
    }
    function clickFrame(x, y) {
        var c = canvas();
        if (!c) return;
        var pt = toPage(x, y);
        if (bridge && bridge.tap) { tapAsked = [pt[0], pt[1], Date.now()]; bridge.tap(pt[0], pt[1]); return; }   // the app: a real touch
        ['pointermove', 'pointerdown', 'pointerup'].forEach(function (t, i) {
            c.dispatchEvent(new PointerEvent(t, {clientX: pt[0], clientY: pt[1], bubbles: true, composed: true, pointerId: 1,
                pointerType: 'mouse', isPrimary: true, button: 0, buttons: t === 'pointerdown' ? 1 : 0}));
        });
    }
    // the game's pointer (hover) at a page point. Ruffle starts with the mouse out of the stage and takes it out again
    // after every touch (the app's A button is a real tap): mouse moves change nothing until a pointerenter
    var mouseOut = true, outWatched = null;
    function hoverAt(x, y) {
        lastPtr = [x, y];
        var c = canvas();
        if (!c || !c.dispatchEvent) return;
        if (outWatched !== c) {
            outWatched = c;
            mouseOut = true;
            c.addEventListener('pointerup', function (e) { if (e.pointerType !== 'mouse') mouseOut = true; }, true);
            c.addEventListener('pointerleave', function (e) { if (e.isTrusted) mouseOut = true; }, true);
        }
        var o = {clientX: x, clientY: y, composed: true, pointerId: 1, pointerType: 'mouse', isPrimary: true};
        if (mouseOut) { mouseOut = false; c.dispatchEvent(new PointerEvent('pointerenter', o)); }
        // no synthetic pointermove: the app sends real mouse moves, and Chrome 113 (older WebViews) gives synthetic
        // events a wrong offsetX/offsetY (halved), which made the game's pointer jump back and forth (hover sound
        // repeating while the cursor moved)
        watchCursor(c);
    }
    window.__mwPointer = hoverAt;

    // ------------------------------------------------------------------ touch: only the HUD flags take a finger
    var lastPtr = null, tapAsked = null, blocked = {};
    // the HUD's sound and "?" flags (GUI_structure.xml: btnSound 512.35, btnHelp 556.35, about 40 x 42), in the frame;
    // the HUD sits at the top of the stage (hook: hud.y = (400 - H) / 2). The touch area is a bit bigger than the art
    // and reaches the stage's top and right edges.
    var FLAGS = [[504, 0, 556, 50], [552, 0, 600, 50]];
    function onFlag(x, y) {
        if (!(P.scene in {game: 1, menu: 1, help: 1, quit: 1})) return false;
        var top = (400 - P.H) / 2, right = 600 + (P.W - 600) / 2;
        for (var i = 0; i < FLAGS.length; i++) {
            var f = FLAGS[i], a = toPage(f[0], top + f[1]), b = toPage(i === FLAGS.length - 1 ? right : f[2], top + f[3]);
            if (x >= a[0] && x <= b[0] && y >= toPage(0, top)[1] - 40 && y <= b[1]) return true;
        }
        return false;
    }
    function near(p, x, y) { return p && Math.abs(p[0] - x) < 6 && Math.abs(p[1] - y) < 6; }
    function touchOk(e) {
        if (!nav()) return true;   // keyboard and mouse (or navigation off): the game as it was
        var x = e.clientX, y = e.clientY;
        if (tapAsked && Date.now() - tapAsked[2] < 1500 && near(tapAsked, x, y)) return true;   // A on a button
        if (near(lastPtr, x, y)) return true;   // a click under the app's cursor
        return onFlag(x, y);
    }
    ['pointerdown', 'pointermove', 'pointerup', 'pointercancel', 'pointerenter', 'pointerleave', 'pointerover', 'pointerout'].forEach(function (t) {
        window.addEventListener(t, function (e) {
            if (e.pointerType !== 'touch' || !e.isTrusted) return;
            if (t === 'pointerdown') blocked[e.pointerId] = !touchOk(e);
            if (blocked[e.pointerId]) { e.stopImmediatePropagation(); e.preventDefault(); }
            if (t === 'pointerup' || t === 'pointercancel') {
                // the app hides its cursor when a finger lands: a touch that did nothing puts it back on the button
                if (blocked[e.pointerId]) setTimeout(function () { place(); ensureHover(P.scene, 0); }, 60);
                setTimeout(function () { delete blocked[e.pointerId]; }, 0);
            }
        }, {capture: true, passive: false});
    });
    ['touchstart', 'touchmove', 'touchend', 'touchcancel'].forEach(function (t) {
        window.addEventListener(t, function (e) {
            var c = e.changedTouches && e.changedTouches[0];
            if (!c || !nav()) return;
            if (!touchOk({clientX: c.clientX, clientY: c.clientY})) { e.stopImmediatePropagation(); e.preventDefault(); }
        }, {capture: true, passive: false});
    });
    // mouse moves fade in the page's overlay scroll bar: the page never scrolls
    (function () {
        var st = document.createElement('style');
        st.textContent = 'html,body{overflow:hidden!important}::-webkit-scrollbar{display:none!important}';
        (document.head || document.documentElement).appendChild(st);
    })();
    // Ruffle's cursor style (pointer over buttons) -> the app's cursor shape
    var watched = null, hand = false;
    function watchCursor(c) {
        if (watched === c || !bridge || !bridge.cursorHand || !window.MutationObserver) return;
        watched = c;
        new MutationObserver(function () {
            var h = c.style.cursor === 'pointer' && nav();   // keyboard and mouse: the real pointer, not the app's
            if (h !== hand) { hand = h; try { bridge.cursorHand(h); } catch (e) { } }
        }).observe(c, {attributes: true, attributeFilter: ['style']});
    }
    function clickButton(b) { if (b) { b = at(b); clickFrame(b.x, b.y); } }
    // a synthetic pointer is not a real one on Android (no mouse): Ruffle's pointer capture on it throws and the
    // click is lost. Capture failures are harmless, so they are ignored.
    ['setPointerCapture', 'releasePointerCapture'].forEach(function (m) {
        var f = Element.prototype[m];
        if (f) Element.prototype[m] = function (id) { try { return f.call(this, id); } catch (e) { } };
    });
    // the movie's callbacks check the argument count: onCheatAddCoins takes none, the others take one
    var NO_ARGS = {mwCoins: true};
    function callback(name, arg) {
        var p = player();
        try {
            if (p && typeof p[name] === 'function') {
                if (NO_ARGS[name]) p[name](); else p[name](arg === undefined ? null : arg);
                return true;
            }
        } catch (e) { }
        return false;
    }

    // ------------------------------------------------------------------ gamepad actions
    // up/down/left/right, ok (A), back (B), start, select. Returns true when the action was used.
    window.__mwNav = function (action) {
        if (input === 'keyboard') return false;   // keyboard and mouse: the game as it was
        var sc = SCREENS[P.scene];
        if (P.scene === 'game') {
            if (action === 'start') return callback('mwHelp', null);
            if (action === 'select') return callback('mwSound', null);
            return false;
        }
        if (!sc) return false;
        var n = sc.buttons.length;
        switch (action) {
            case 'left': case 'right':
                if (sc.left && sc.right) { clickButton(action === 'left' ? sc.left : sc.right); return true; }
                if (sc.row) {
                    var lock = P.scene === 'levels' ? lockedLevels() : [], s = P.sel;
                    for (var i = 0; i < n; i++) {   // skip locked levels
                        s = (s + (action === 'left' ? n - 1 : 1)) % n;
                        if (!lock[s]) break;
                    }
                    P.sel = s; place(); ensureHover(P.scene, 0);
                }
                return true;
            case 'up': case 'down':
                if (!sc.row && n > 1) { P.sel = (P.sel + (action === 'up' ? n - 1 : 1)) % n; place(); ensureHover(P.scene, 0); }
                return true;
            case 'ok':
                if (P.ready) clickButton(sc.buttons[P.sel]);
                return true;
            case 'home':   // the stick had moved the cursor away: back to the first button
                P.sel = P.sel0 || 0; place(); ensureHover(P.scene, 0); return true;
            case 'back':
                if (sc.back !== undefined) clickButton(sc.buttons[sc.back]);
                return true;
            case 'start':
                if (sc.start !== undefined) clickButton(sc.buttons[sc.start]);
                else clickButton(sc.buttons[P.sel]);
                return true;
            case 'select':
                return true;
        }
        return false;
    };
    window.__mwNavScene = function () { return P.scene; };
    window.__mwCheat = function (name, arg) {
        if (name === 'mwInvul') P.invul = !!arg;
        return callback(name, arg);
    };
})();
