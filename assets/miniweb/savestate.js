// miniWEB savestates for Ruffle. Loaded before ruffle.js.
//
// A state is a copy of the engine's wasm memory plus its externref table (the JS objects Rust holds:
// WebGL objects, the AudioContext, the canvas). The JS objects themselves are not copied, so the page
// keeps them as they are: WebGL deletions wait while a state still needs the object, wasm-bindgen's
// closure and finalizer bookkeeping is put back on load, the clock goes back to the moment of the state
// and the engine is told the page's focus again. States live in this page (until the game is closed).
//
// API (results are JSON strings, for WebView.evaluateJavascript):
//   __mwSavestate.supported() -> "true" | reason
//   __mwSavestate.save(slot)  -> {"ok":true,"mb":..,"ms":..} | {"error":"busy"|...}
//   __mwSavestate.load(slot)  -> {"ok":true,"ms":..} | {"error":"empty"|...}
//   __mwSavestate.slots()     -> {"1":timeMillis,...}
(() => {
    "use strict";
    if (window.__mwSavestate) return;
    const S = (window.__mwSavestate = {});
    let inst = null, inflight = 0, epoch = 0;
    const states = new Map();

    // Real clocks (the virtual ones are below).
    const pnow = Performance.prototype.now;
    const realNow = () => pnow.call(performance);
    const dnow = Date.now;

    // 1. The engine instance: the one that exports the externref table.
    const keep = (r) => {
        const i = r && (r.instance || r);
        const ex = i && i.exports;
        if (ex && ex.memory && ex.__wbindgen_externrefs && ex.__externref_table_alloc) inst = i;
        return r;
    };
    const is = WebAssembly.instantiateStreaming;
    if (is) WebAssembly.instantiateStreaming = function () { return is.apply(this, arguments).then(keep); };
    const ii = WebAssembly.instantiate;
    WebAssembly.instantiate = function () { return ii.apply(this, arguments).then(keep); };

    // 2. Virtual clock: getTimer, frame pacing and Date all come from here. A load sets it back to the
    // state's moment, otherwise the game would see the time in between pass at once.
    let offset = 0;
    Performance.prototype.now = function () { return pnow.call(this) - offset; };
    Date.now = function () { return dnow.call(Date) - offset; };
    const raf = window.requestAnimationFrame;
    window.requestAnimationFrame = function (cb) { return raf.call(window, (t) => cb(t - offset)); };

    // 3. Downloads in flight: no state while the engine waits for data.
    const f = window.fetch;
    window.fetch = function () {
        inflight++;
        const done = () => { inflight--; };
        const p = f.apply(this, arguments);
        p.then(done, done);
        return p;
    };

    // 4. wasm-bindgen registers each closure state ({a, b, cnt}) and each exported object (__wbg_ptr) in a
    // FinalizationRegistry, with itself as the token: that's how we reach them.
    let regs = []; // {reg, token: WeakRef, epoch}
    const FR = window.FinalizationRegistry;
    if (FR) {
        window.FinalizationRegistry = class extends FR {
            register(target, held, token) {
                super.register(target, held, token);
                if (token && typeof token === "object") regs.push({ reg: this, token: new WeakRef(token), epoch });
            }
        };
    }
    const bookkeeping = () => {
        const out = [];
        regs = regs.filter((r) => {
            const t = r.token.deref();
            if (!t) return false;
            if ("cnt" in t && "a" in t) out.push([t, t.a, t.b, t.cnt]);
            else if ("__wbg_ptr" in t) out.push([t, t.__wbg_ptr]);
            return true;
        });
        return out;
    };

    // 5. WebGL objects: an object the engine deletes stays alive while a state references it.
    const live = new Set(), deferred = new Set(), deleter = new WeakMap();
    const needed = (o) => { for (const st of states.values()) if (st.gl.has(o)) return true; return false; };
    const hookGL = (proto) => {
        if (!proto) return;
        const pairs = [["createTexture", "deleteTexture"], ["createBuffer", "deleteBuffer"], ["createFramebuffer", "deleteFramebuffer"],
            ["createRenderbuffer", "deleteRenderbuffer"], ["createVertexArray", "deleteVertexArray"], ["createProgram", "deleteProgram"],
            ["createShader", "deleteShader"], ["createQuery", "deleteQuery"], ["createSampler", "deleteSampler"],
            ["createTransformFeedback", "deleteTransformFeedback"], ["fenceSync", "deleteSync"]];
        for (const [c, d] of pairs) {
            const create = proto[c], del = proto[d];
            if (!create || !del) continue;
            proto[c] = function () {
                const o = create.apply(this, arguments), gl = this;
                if (o) { live.add(o); deleter.set(o, () => del.call(gl, o)); }
                return o;
            };
            proto[d] = function (o) {
                if (!o) return del.call(this, o);
                live.delete(o);
                if (needed(o)) { deferred.add(o); return; }
                return del.call(this, o);
            };
        }
    };
    hookGL(window.WebGL2RenderingContext && WebGL2RenderingContext.prototype);
    hookGL(window.WebGLRenderingContext && WebGLRenderingContext.prototype);
    const collect = () => {
        for (const o of [...deferred]) {
            if (live.has(o) || needed(o)) continue;
            deferred.delete(o);
            const d = deleter.get(o);
            try { if (d) d(); } catch (e) { /* context lost */ }
        }
    };

    // 6. wasm-bindgen's table slot allocator aborts if the table is longer than it remembers, and a table
    // can't shrink. Before the first state it reserves a large table once; from then on the length stays.
    let reserved = false;
    const reserve = (ex) => {
        if (reserved) return;
        const n = Math.max(65536, ex.__wbindgen_externrefs.length * 4);
        const idx = new Array(n);
        for (let i = 0; i < n; i++) idx[i] = ex.__externref_table_alloc();
        for (let i = n - 1; i >= 0; i--) ex.__externref_table_dealloc(idx[i]);
        reserved = true;
    };

    // 7. Memory pages: zero pages aren't stored, and a page equal to the same page of the last state is shared.
    const PAGE = 65536;
    let lastPages = null;
    const capture = (buf) => {
        const n = buf.byteLength / PAGE, pages = new Array(n);
        let bytes = 0;
        for (let i = 0; i < n; i++) {
            const v = new Int32Array(buf, i * PAGE, PAGE / 4);
            let k = 0;
            while (k < v.length && v[k] === 0) k++;
            if (k === v.length) { pages[i] = 0; continue; }
            const p = lastPages && lastPages[i];
            if (p) {
                const w = new Int32Array(p.buffer, p.byteOffset, PAGE / 4);
                let j = 0;
                while (j < v.length && v[j] === w[j]) j++;
                if (j === v.length) { pages[i] = p; continue; }
            }
            pages[i] = new Uint8Array(buf.slice(i * PAGE, (i + 1) * PAGE));
            bytes += PAGE;
        }
        return { pages, bytes };
    };

    // 8. The engine keeps edge-triggered page state (focus, the object under the mouse) in its memory:
    // after a load, tell it again.
    const resync = () => {
        for (const el of document.querySelectorAll("ruffle-player, ruffle-embed, ruffle-object")) {
            const canvas = el.shadowRoot && el.shadowRoot.querySelector("canvas");
            if (canvas) {
                canvas.dispatchEvent(new PointerEvent("pointerleave"));
                canvas.dispatchEvent(new PointerEvent("pointerenter"));
            }
            el.dispatchEvent(new FocusEvent("focusout"));
            const a = document.activeElement;
            if (a === el || (a && el.contains(a))) el.dispatchEvent(new FocusEvent("focusin"));
        }
    };

    const json = (o) => JSON.stringify(o);
    const why = () => {
        if (!inst) return "no engine";
        if (!FR) return "no FinalizationRegistry";
        return "";
    };

    S.supported = () => { const w = why(); return w ? w : "true"; };

    S.save = (slot) => {
        try {
            const w = why();
            if (w) return json({ error: "unsupported: " + w });
            if (inflight > 0) return json({ error: "busy" });
            const t0 = realNow();
            const ex = inst.exports, table = ex.__wbindgen_externrefs;
            reserve(ex);
            const { pages, bytes } = capture(ex.memory.buffer);
            const refs = new Array(table.length);
            for (let i = 0; i < table.length; i++) refs[i] = table.get(i);
            const book = bookkeeping();
            epoch++;
            const old = states.get(slot);
            states.set(slot, { pages, length: ex.memory.buffer.byteLength, refs, book, gl: new Set(live), epoch,
                vtime: performance.now(), time: dnow.call(Date) });
            lastPages = pages;
            if (old) collect();
            return json({ ok: true, mb: Math.round(bytes / 1048576), ms: Math.round(realNow() - t0) });
        } catch (e) {
            return json({ error: String(e && e.message || e) });
        }
    };

    S.load = (slot) => {
        try {
            const st = states.get(slot);
            if (!st) return json({ error: "empty" });
            if (inflight > 0) return json({ error: "busy" });
            const ex = inst.exports, table = ex.__wbindgen_externrefs;
            if (table.length !== st.refs.length) return json({ error: "incompatible" });
            const t0 = realNow();
            // Closures and exported objects created after the state: their Rust side doesn't exist there.
            const kept = new Set(st.book.map((b) => b[0]));
            for (let i = regs.length - 1; i >= 0; i--) {
                const r = regs[i];
                if (r.epoch < st.epoch) continue;
                const t = r.token.deref();
                if (t && !kept.has(t)) {
                    try { r.reg.unregister(t); } catch (e) { /* gone */ }
                    if ("cnt" in t) { t.a = 0; t.cnt = 0; } else if ("__wbg_ptr" in t) t.__wbg_ptr = 0;
                }
                regs.splice(i, 1);
            }
            // Memory (it only grows: the part past the state is left alone) and table.
            if (ex.memory.buffer.byteLength < st.length) ex.memory.grow((st.length - ex.memory.buffer.byteLength) / PAGE);
            const mem = new Uint8Array(ex.memory.buffer);
            for (let i = 0; i < st.pages.length; i++) {
                const p = st.pages[i];
                if (p) mem.set(p, i * PAGE); else mem.fill(0, i * PAGE, (i + 1) * PAGE);
            }
            for (let i = 0; i < table.length; i++) table.set(i, st.refs[i]);
            for (const b of st.book) {
                if (b.length === 4) { b[0].a = b[1]; b[0].b = b[2]; b[0].cnt = b[3]; } else b[0].__wbg_ptr = b[1];
            }
            // WebGL: the state's objects are alive again; what only the abandoned timeline had can go.
            const before = [...live];
            live.clear();
            for (const o of st.gl) { live.add(o); deferred.delete(o); }
            for (const o of before) if (!live.has(o)) deferred.add(o);
            collect();
            offset += performance.now() - st.vtime;
            epoch++;
            lastPages = st.pages;
            resync();
            return json({ ok: true, ms: Math.round(realNow() - t0) });
        } catch (e) {
            return json({ error: String(e && e.message || e) });
        }
    };

    S.slots = () => {
        const o = {};
        for (const [k, v] of states) o[k] = v.time;
        return json(o);
    };
})();
