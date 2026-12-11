// miniWEB savestates for Ruffle. Loaded before ruffle.js.
//
// A state is a copy of the engine's wasm memory plus its externref table (the JS objects Rust holds:
// WebGL objects, the AudioContext, the canvas, wasm-bindgen closures).
//
// In the same page (fast, exact): the JS objects stay alive. WebGL deletions wait while a state still needs
// the object, wasm-bindgen's closure and finalizer bookkeeping is put back on load, the clock goes back to the
// moment of the state and the engine is told the page's focus again.
//
// In a file (survives closing the game, works on any device with the same Ruffle build): every table entry
// is described. Objects the engine creates while starting (canvas, contexts, AudioContext, Ruffle's own JS
// objects, event closures) land in the same table slots on every start, so a new page maps them by slot.
// WebGL objects are recreated with their contents (buffers, texture pixels, shader sources, uniforms,
// sampler/VAO/framebuffer state), audio buffers are recreated and the audio chain is restarted.
//
// API (results are JSON strings, for WebView.evaluateJavascript):
//   __mwSavestate.supported()      -> "true" | reason
//   __mwSavestate.save(slot)       -> {"ok":true,"mb":..,"ms":..} | {"error":"busy"|...}
//   __mwSavestate.load(slot)       -> {"ok":true,"ms":..} | {"error":"empty"|...}
//   __mwSavestate.slots()          -> {"1":timeMillis,...}
//   __mwSavestate.exportFile(slot) -> Promise<Uint8Array> (file contents; save(slot) first)
//   __mwSavestate.importFile(slot, bytes) -> Promise<result JSON> (loads it into this page)
//   __mwSavestate.exportTo(slot, write) / loadFile(slot, url): the same, through the host
(() => {
    "use strict";
    if (window.__mwSavestate) return;
    const S = (window.__mwSavestate = {});
    const FORMAT = 1;
    let inst = null, wasmId = "", inflight = 0, epoch = 0;
    const states = new Map();

    // Real clocks (the virtual ones are below).
    const pnow = Performance.prototype.now;
    const realNow = () => pnow.call(performance);
    const dnow = Date.now;

    // 1. The engine instance: the one that exports the externref table. Its file name carries a content hash.
    const keep = (r, src) => {
        const i = r && (r.instance || r);
        const ex = i && i.exports;
        if (ex && ex.memory && ex.__wbindgen_externrefs && ex.__externref_table_alloc) {
            inst = i;
            if (src) wasmId = src;
        }
        return r;
    };
    const srcOf = (x) => {
        try { return x && x.url ? String(x.url).split("/").pop() : ""; } catch (e) { return ""; }
    };
    const is = WebAssembly.instantiateStreaming;
    if (is) WebAssembly.instantiateStreaming = function (resp) {
        const p = Promise.resolve(resp);
        return is.apply(this, arguments).then((r) => p.then((x) => keep(r, srcOf(x))));
    };
    const ii = WebAssembly.instantiate;
    WebAssembly.instantiate = function () { return ii.apply(this, arguments).then((r) => keep(r, "")); };

    // 2. Virtual clocks: getTimer, frame pacing, Date and the audio schedule all come from here. A load sets
    // them back to the state's moment, otherwise the game would see the time in between pass at once.
    let offset = 0, audioOffset = 0;
    Performance.prototype.now = function () { return pnow.call(this) - offset; };
    Date.now = function () { return dnow.call(Date) - offset; };
    const raf = window.requestAnimationFrame;
    window.requestAnimationFrame = function (cb) { return raf.call(window, (t) => cb(t - offset)); };
    const BAC = window.BaseAudioContext || window.AudioContext;
    const ctDesc = BAC && Object.getOwnPropertyDescriptor(BAC.prototype, "currentTime");
    if (ctDesc && ctDesc.get) {
        Object.defineProperty(BAC.prototype, "currentTime", {
            configurable: true, enumerable: true,
            get() { return ctDesc.get.call(this) + audioOffset; },
        });
    }
    const ASSN = window.AudioScheduledSourceNode;
    // start/stop take times on the (virtual) audio clock. AudioBufferSourceNode has its own start.
    for (const C of [ASSN, window.AudioBufferSourceNode]) {
        if (!C) continue;
        for (const m of ["start", "stop"]) {
            if (!Object.prototype.hasOwnProperty.call(C.prototype, m)) continue;
            const orig = C.prototype[m];
            C.prototype[m] = function (when) {
                if (typeof when === "number" && when > 0) arguments[0] = Math.max(0, when - audioOffset);
                return orig.apply(this, arguments);
            };
        }
    }
    const realAudioTime = (ctx) => (ctDesc && ctDesc.get ? ctDesc.get.call(ctx) : 0);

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
    let regs = []; // {reg, token: WeakRef, epoch, n}
    let regCount = 0;
    const closureOf = new WeakMap(); // closure function -> its {a, b, cnt}
    const FR = window.FinalizationRegistry;
    if (FR) {
        window.FinalizationRegistry = class extends FR {
            register(target, held, token) {
                super.register(target, held, token);
                if (token && typeof token === "object") {
                    regs.push({ reg: this, token: new WeakRef(token), epoch, n: regCount++ });
                    if (typeof target === "function" && "cnt" in token) closureOf.set(target, token);
                }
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

    // 5. Audio: which closure each source node calls when it ends (it refills and schedules the next buffer).
    const onendedOf = new WeakMap();
    if (ASSN) {
        const d = Object.getOwnPropertyDescriptor(ASSN.prototype, "onended");
        if (d && d.set) {
            Object.defineProperty(ASSN.prototype, "onended", {
                configurable: true, enumerable: true,
                get() { return d.get.call(this); },
                set(v) { if (v) onendedOf.set(this, v); else onendedOf.delete(this); d.set.call(this, v); },
            });
        }
    }

    // 6. WebGL objects: an object the engine deletes stays alive while a state references it. For files,
    // what can't be queried back is recorded: shader sources, program links, uniform names, texture formats.
    const live = new Set(), deferred = new Set(), deleter = new WeakMap();
    const info = new WeakMap(); // object -> {kind, gl, ...}
    const needed = (o) => { for (const st of states.values()) if (st.gl.has(o)) return true; return false; };
    const GL2 = window.WebGL2RenderingContext;
    const KINDS = {
        createTexture: ["deleteTexture", "texture"], createBuffer: ["deleteBuffer", "buffer"],
        createFramebuffer: ["deleteFramebuffer", "framebuffer"], createRenderbuffer: ["deleteRenderbuffer", "renderbuffer"],
        createVertexArray: ["deleteVertexArray", "vao"], createProgram: ["deleteProgram", "program"],
        createShader: ["deleteShader", "shader"], createQuery: ["deleteQuery", "query"],
        createSampler: ["deleteSampler", "sampler"], createTransformFeedback: ["deleteTransformFeedback", "tf"],
        fenceSync: ["deleteSync", "sync"],
    };
    const hookGL = (proto) => {
        if (!proto) return;
        for (const c of Object.keys(KINDS)) {
            const [d, kind] = KINDS[c];
            const create = proto[c], del = proto[d];
            if (!create || !del) continue;
            proto[c] = function () {
                const o = create.apply(this, arguments), gl = this;
                if (o) {
                    live.add(o);
                    deleter.set(o, () => del.call(gl, o));
                    const i = { kind, gl };
                    if (kind === "shader") i.type = arguments[0];
                    if (kind === "program") { i.shaders = []; i.attribs = []; }
                    info.set(o, i);
                }
                return o;
            };
            proto[d] = function (o) {
                if (!o) return del.call(this, o);
                live.delete(o);
                if (needed(o)) { deferred.add(o); return; }
                return del.call(this, o);
            };
        }
        const wrap = (name, fn) => {
            const orig = proto[name];
            if (!orig) return;
            proto[name] = function () { fn.apply(this, arguments); return orig.apply(this, arguments); };
        };
        wrap("shaderSource", (sh, src) => { const i = info.get(sh); if (i) i.source = src; });
        wrap("attachShader", (p, sh) => { const i = info.get(p); if (i && !i.shaders.includes(sh)) i.shaders.push(sh); });
        wrap("detachShader", (p, sh) => { const i = info.get(p); if (i) i.shaders = i.shaders.filter((x) => x !== sh); });
        wrap("bindAttribLocation", (p, n, name) => { const i = info.get(p); if (i) i.attribs.push([n, name]); });
        wrap("transformFeedbackVaryings", (p, v, m) => { const i = info.get(p); if (i) i.varyings = [Array.from(v), m]; });
        // index buffers can only be bound as such: once seen there, that's the buffer's kind
        wrap("bindBuffer", (t, b) => { const i = b && info.get(b); if (i && (t === 0x8893 || !i.target)) i.target = t; });
        wrap("bindTexture", (t, x) => { const i = x && info.get(x); if (i && !i.target) i.target = t; });
        wrap("texStorage2D", function (t, levels, fmt, w, h) {
            const x = this.getParameter(t === 0x8513 ? 0x8514 : 0x8069);
            const i = x && info.get(x);
            if (i) Object.assign(i, { storage: 2, levels, fmt, w, h, d: 1 });
        });
        wrap("texStorage3D", function (t, levels, fmt, w, h, d) {
            const x = this.getParameter(t === 0x806f ? 0x806a : 0x8c1d);
            const i = x && info.get(x);
            if (i) Object.assign(i, { storage: 3, levels, fmt, w, h, d });
        });
        wrap("texImage2D", function (t, level, fmt, w, h) {
            if (arguments.length < 9 || level !== 0) return;
            const x = this.getParameter(t >= 0x8515 && t <= 0x851a ? 0x8514 : 0x8069);
            const i = x && info.get(x);
            if (i && !i.storage) Object.assign(i, { storage: 1, levels: 1, fmt, w, h, d: 1, ext: [arguments[6], arguments[7]] });
        });
        const gul = proto.getUniformLocation;
        if (gul) proto.getUniformLocation = function (p, name) {
            const l = gul.call(this, p, name);
            if (l) info.set(l, { kind: "uniform", gl: this, program: p, name });
            return l;
        };
    };
    hookGL(GL2 && GL2.prototype);
    hookGL(window.WebGLRenderingContext && WebGLRenderingContext.prototype);
    const collect = () => {
        for (const o of [...deferred]) {
            if (live.has(o) || needed(o)) continue;
            deferred.delete(o);
            const d = deleter.get(o);
            try { if (d) d(); } catch (e) { /* context lost */ }
        }
    };

    // 7. wasm-bindgen's table slot allocator aborts if the table is longer than it remembers, and a table
    // can't shrink. Before the first state it reserves a large table once; from then on the length stays.
    let reserved = false;
    const RESERVE = 65536;
    const reserve = (ex) => {
        if (reserved) return;
        const n = Math.max(RESERVE, ex.__wbindgen_externrefs.length * 4);
        const idx = new Array(n);
        for (let i = 0; i < n; i++) idx[i] = ex.__externref_table_alloc();
        for (let i = n - 1; i >= 0; i--) ex.__externref_table_dealloc(idx[i]);
        reserved = true;
    };

    // 8. Memory pages: zero pages aren't stored, and a page equal to the same page of the last state is shared.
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

    // 9. The engine keeps edge-triggered page state (focus, the object under the mouse) in its memory:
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

    // ---------------------------------------------------------------- describing objects (for files)

    const typeOf = (v) => {
        if (v === undefined) return "undefined";
        if (v === null) return "null";
        const t = typeof v;
        if (t !== "object" && t !== "function") return t;
        return (v.constructor && v.constructor.name) || t;
    };
    const SINGLETONS = () => [["window", window], ["document", document], ["localStorage", safe(() => localStorage)],
        ["sessionStorage", safe(() => sessionStorage)], ["performance", performance]];
    const safe = (fn) => { try { return fn(); } catch (e) { return undefined; } };

    // Saved GL state for one object. blob() stores bytes and returns a reference.
    const describeGL = (o, ids, blob) => {
        const i = info.get(o);
        if (!i) throw new Error("untracked " + typeOf(o));
        const gl = i.gl, d = { kind: i.kind };
        const id = (x) => (x ? ids(x) : -1);
        switch (i.kind) {
            case "buffer": {
                d.target = i.target || 0;
                if (!d.target) break;
                const t = bindForRead(gl, o, d.target);
                d.size = gl.getBufferParameter(t, 0x8764);
                d.usage = gl.getBufferParameter(t, 0x8765);
                if (d.size > 0) {
                    const data = new Uint8Array(d.size);
                    gl.getBufferSubData(t, 0, data);
                    d.data = blob(data);
                }
                break;
            }
            case "texture":
                Object.assign(d, { target: i.target || 0, storage: i.storage || 0, levels: i.levels, fmt: i.fmt,
                    w: i.w, h: i.h, d: i.d, ext: i.ext });
                if (d.target && d.storage) {
                    d.params = texParams(gl, o, d.target);
                    d.pixels = readTexture(gl, o, d, blob);
                }
                break;
            case "sampler":
                d.params = SAMPLER_PARAMS.map((p) => [p, gl.getSamplerParameter(o, p)]);
                break;
            case "shader":
                Object.assign(d, { type: i.type, source: i.source || "" });
                break;
            case "program":
                d.shaders = i.shaders.map(id);
                d.attribs = i.attribs;
                d.varyings = i.varyings || null;
                Object.assign(d, programState(gl, o));
                break;
            case "uniform":
                d.program = id(i.program);
                d.name = i.name;
                break;
            case "vao":
                d.state = vaoState(gl, o, id);
                break;
            case "framebuffer":
                d.state = fbState(gl, o, id);
                break;
            case "renderbuffer": {
                const prev = gl.getParameter(0x8ca7);
                gl.bindRenderbuffer(0x8d41, o);
                d.w = gl.getRenderbufferParameter(0x8d41, 0x8d42);
                d.h = gl.getRenderbufferParameter(0x8d41, 0x8d43);
                d.fmt = gl.getRenderbufferParameter(0x8d41, 0x8d44);
                d.samples = gl.getRenderbufferParameter(0x8d41, 0x8cab);
                gl.bindRenderbuffer(0x8d41, prev);
                break;
            }
            default: // query, sync, transform feedback: recreated empty
                break;
        }
        return d;
    };

    const SAMPLER_PARAMS = [0x2801, 0x2800, 0x2802, 0x2803, 0x8072, 0x813a, 0x813b, 0x884c, 0x884d];
    const TEX_PARAMS = [0x2801, 0x2800, 0x2802, 0x2803, 0x8072, 0x813c, 0x813d, 0x813a, 0x813b, 0x884c, 0x884d];
    const bindingOf = (target) => ({ 0x0de1: 0x8069, 0x8513: 0x8514, 0x8c1a: 0x8c1d, 0x806f: 0x806a })[target];
    const texParams = (gl, o, target) => {
        const prev = gl.getParameter(bindingOf(target));
        gl.bindTexture(target, o);
        const out = TEX_PARAMS.map((p) => [p, gl.getTexParameter(target, p)]);
        gl.bindTexture(target, prev);
        return out;
    };

    // Helper objects of our own (one per context), not tracked as the engine's.
    const scratch = new WeakMap();
    const helper = (gl, kind) => {
        let s = scratch.get(gl);
        if (!s) scratch.set(gl, (s = {}));
        if (!s[kind]) {
            const o = kind === "vao" ? gl.createVertexArray() : gl.createFramebuffer();
            live.delete(o);
            info.delete(o);
            s[kind] = o;
        }
        return s[kind];
    };
    // Element array buffers can only be bound as such, and that binding lives in the bound VAO.
    const bindForRead = (gl, buf, target) => {
        if (target === 0x8893) {
            gl.bindVertexArray(helper(gl, "vao"));
            gl.bindBuffer(0x8893, buf);
            return 0x8893;
        }
        gl.bindBuffer(0x8f36, buf);
        return 0x8f36;
    };

    // Readable texture formats: [readFormat, readType, channels, uploadFormat, uploadType, bytesPerChannel]
    const FORMATS = {
        0x8058: [0x1908, 0x1401, 4, 0x1908, 0x1401, 1], // RGBA8
        0x8c43: [0x1908, 0x1401, 4, 0x1908, 0x1401, 1], // SRGB8_ALPHA8
        0x1908: [0x1908, 0x1401, 4, 0x1908, 0x1401, 1], // RGBA (unsized)
        0x8229: [0x1908, 0x1401, 1, 0x1903, 0x1401, 1], // R8
        0x822b: [0x1908, 0x1401, 2, 0x8227, 0x1401, 1], // RG8
        0x881a: [0x1908, 0x1406, 4, 0x1908, 0x1406, 4], // RGBA16F
        0x8814: [0x1908, 0x1406, 4, 0x1908, 0x1406, 4], // RGBA32F
        0x822e: [0x1908, 0x1406, 1, 0x1903, 0x1406, 4], // R32F
        0x822d: [0x1908, 0x1406, 1, 0x1903, 0x1406, 4], // R16F
    };
    const readTexture = (gl, o, d, blob) => {
        const f = FORMATS[d.fmt];
        if (!f) return null;
        if (f[5] === 4 && !gl.getExtension("EXT_color_buffer_float")) return null;
        const scratchFb = helper(gl, "fb");
        const prevFb = gl.getParameter(0x8caa), prevPack = gl.getParameter(0x88ed), prevAlign = gl.getParameter(0x0d05);
        gl.bindFramebuffer(0x8ca8, scratchFb);
        gl.bindBuffer(0x88eb, null);
        gl.pixelStorei(0x0d05, 1);
        const out = [];
        const faces = d.target === 0x8513 ? 6 : 1;
        try {
            for (let lv = 0; lv < d.levels; lv++) {
                const w = Math.max(1, d.w >> lv), h = Math.max(1, d.h >> lv);
                const layers = d.target === 0x806f ? Math.max(1, d.d >> lv) : d.target === 0x8c1a ? d.d : faces;
                for (let z = 0; z < layers; z++) {
                    if (d.target === 0x806f || d.target === 0x8c1a) gl.framebufferTextureLayer(0x8ca8, 0x8ce0, o, lv, z);
                    else gl.framebufferTexture2D(0x8ca8, 0x8ce0, d.target === 0x8513 ? 0x8515 + z : 0x0de1, o, lv);
                    if (gl.checkFramebufferStatus(0x8ca8) !== 0x8cd5) return null;
                    const px = f[5] === 4 ? new Float32Array(w * h * 4) : new Uint8Array(w * h * 4);
                    while (gl.getError()) { /* drain earlier errors */ }
                    gl.readPixels(0, 0, w, h, f[0], f[1], px);
                    // A lost context (e.g. GPU memory pressure) leaves px all zeros: fail the save
                    // instead of writing a state with blank textures.
                    if (gl.isContextLost() || gl.getError()) throw new Error("texture readback failed");
                    out.push(blob(new Uint8Array(px.buffer)));
                }
            }
        } finally {
            gl.framebufferTexture2D(0x8ca8, 0x8ce0, 0x0de1, null, 0);
            gl.bindFramebuffer(0x8ca8, prevFb);
            gl.bindBuffer(0x88eb, prevPack);
            gl.pixelStorei(0x0d05, prevAlign);
        }
        return out;
    };

    const programState = (gl, p) => {
        const out = { uniforms: [], blocks: [] };
        if (!gl.getProgramParameter(p, 0x8b82)) return out; // not linked
        const n = gl.getProgramParameter(p, 0x8b86);
        for (let i = 0; i < n; i++) {
            const u = gl.getActiveUniform(p, i);
            if (!u) continue;
            if (gl.getActiveUniforms(p, [i], 0x8a3a)[0] !== -1) continue; // in a uniform block
            const base = u.name.replace(/\[0\]$/, "");
            for (let k = 0; k < u.size; k++) {
                const name = u.size > 1 ? base + "[" + k + "]" : u.name;
                const loc = gl.getUniformLocation(p, name);
                if (!loc) continue;
                const v = gl.getUniform(p, loc);
                out.uniforms.push([name, u.type, v && v.length !== undefined ? Array.from(v) : v]);
            }
        }
        const b = gl.getProgramParameter(p, 0x8a36);
        for (let i = 0; i < b; i++) out.blocks.push([gl.getActiveUniformBlockName(p, i), gl.getActiveUniformBlockParameter(p, i, 0x8a3f)]);
        return out;
    };

    const vaoState = (gl, v, id) => {
        const prev = gl.getParameter(0x85b5);
        gl.bindVertexArray(v);
        const n = gl.getParameter(0x8869), attrs = [];
        for (let i = 0; i < n; i++) {
            const buf = gl.getVertexAttrib(i, 0x889f);
            if (!buf) continue;
            attrs.push([i, id(buf), gl.getVertexAttrib(i, 0x8622), gl.getVertexAttrib(i, 0x8623), gl.getVertexAttrib(i, 0x8625),
                gl.getVertexAttrib(i, 0x886a), gl.getVertexAttrib(i, 0x8624), gl.getVertexAttrib(i, 0x88fd),
                gl.getVertexAttrib(i, 0x88fe), gl.getVertexAttribOffset(i, 0x8645)]);
        }
        const el = gl.getParameter(0x8895);
        gl.bindVertexArray(prev);
        return { attrs, element: id(el) };
    };

    const fbState = (gl, fb, id) => {
        const prev = gl.getParameter(0x8caa);
        gl.bindFramebuffer(0x8ca8, fb);
        const atts = [];
        const n = gl.getParameter(0x8cdf);
        const points = [];
        for (let i = 0; i < n; i++) points.push(0x8ce0 + i);
        points.push(0x8d00, 0x8d20);
        for (const a of points) {
            const type = gl.getFramebufferAttachmentParameter(0x8ca8, a, 0x8cd0);
            if (!type) continue;
            const obj = gl.getFramebufferAttachmentParameter(0x8ca8, a, 0x8cd1);
            const e = [a, type, id(obj)];
            if (type === 0x1702) {
                e.push(gl.getFramebufferAttachmentParameter(0x8ca8, a, 0x8cd2),
                    gl.getFramebufferAttachmentParameter(0x8ca8, a, 0x8cd3),
                    gl.getFramebufferAttachmentParameter(0x8ca8, a, 0x8cd4));
            }
            atts.push(e);
        }
        gl.bindFramebuffer(0x8ca8, prev);
        return { atts };
    };

    // ---------------------------------------------------------------- recreating objects (from files)

    const UPLOAD = (gl, d, f, lv, z, w, h, px) => {
        const data = f[5] === 4 ? new Float32Array(px.buffer, px.byteOffset, px.byteLength / 4) : px;
        // read back as RGBA: keep the channels the format has
        let src = data;
        if (f[2] !== 4) {
            src = new data.constructor(w * h * f[2]);
            for (let i = 0, j = 0; i < w * h; i++) for (let c = 0; c < f[2]; c++) src[j++] = data[i * 4 + c];
        }
        if (d.target === 0x806f || d.target === 0x8c1a) gl.texSubImage3D(d.target, lv, 0, 0, z, w, h, 1, f[3], f[4], src);
        else gl.texSubImage2D(d.target === 0x8513 ? 0x8515 + z : d.target, lv, 0, 0, w, h, f[3], f[4], src);
    };

    const recreate = (gl, list, blobAt) => {
        const made = new Array(list.length);
        const get = (i) => (i < 0 ? null : made[i]);
        const order = ["shader", "program", "buffer", "texture", "renderbuffer", "sampler", "uniform", "vao", "framebuffer", "query", "sync", "tf"];
        const keepState = saveBindings(gl);
        // plain uploads: no flips, conversions, row lengths or unpack buffer
        gl.bindBuffer(0x88ec, null);
        for (const [p, v] of [[0x0cf5, 1], [0x9240, false], [0x9241, false], [0x9243, 0], [0x0cf2, 0], [0x0cf3, 0],
            [0x0cf4, 0], [0x806e, 0], [0x806d, 0]]) gl.pixelStorei(p, v);
        try {
            for (const kind of order) {
                list.forEach((d, i) => {
                    if (d.kind !== kind) return;
                    made[i] = makeGL(gl, d, get, blobAt);
                });
            }
        } finally {
            restoreBindings(gl, keepState);
        }
        return made;
    };

    const makeGL = (gl, d, get, blobAt) => {
        switch (d.kind) {
            case "shader": {
                const s = gl.createShader(d.type);
                gl.shaderSource(s, d.source);
                gl.compileShader(s);
                return s;
            }
            case "program": {
                const p = gl.createProgram();
                for (const s of d.shaders) if (s >= 0) gl.attachShader(p, get(s));
                for (const [n, name] of d.attribs) gl.bindAttribLocation(p, n, name);
                if (d.varyings) gl.transformFeedbackVaryings(p, d.varyings[0], d.varyings[1]);
                gl.linkProgram(p);
                if (d.uniforms.length) {
                    gl.useProgram(p);
                    for (const [name, type, v] of d.uniforms) setUniform(gl, gl.getUniformLocation(p, name), type, v);
                }
                d.blocks.forEach(([name, binding]) => {
                    const i = gl.getUniformBlockIndex(p, name);
                    if (i !== 0xffffffff) gl.uniformBlockBinding(p, i, binding);
                });
                return p;
            }
            case "buffer": {
                const b = gl.createBuffer();
                if (!d.target) return b;
                const t = bindForRead(gl, b, d.target);
                if (d.size > 0) gl.bufferData(t, d.data ? blobAt(d.data) : d.size, d.usage);
                return b;
            }
            case "texture": {
                const x = gl.createTexture();
                if (!d.target || !d.storage) return x;
                gl.bindTexture(d.target, x);
                if (d.storage === 3) gl.texStorage3D(d.target, d.levels, d.fmt, d.w, d.h, d.d);
                else if (d.storage === 2) gl.texStorage2D(d.target, d.levels, d.fmt, d.w, d.h);
                else gl.texImage2D(d.target, 0, d.fmt, d.w, d.h, 0, d.ext[0], d.ext[1], null);
                for (const [p, v] of d.params || []) {
                    if (v === null) continue;
                    if (p === 0x813a || p === 0x813b) gl.texParameterf(d.target, p, v); else gl.texParameteri(d.target, p, v);
                }
                const f = FORMATS[d.fmt];
                if (d.pixels && f) {
                    let k = 0;
                    const faces = d.target === 0x8513 ? 6 : 1;
                    for (let lv = 0; lv < d.levels; lv++) {
                        const w = Math.max(1, d.w >> lv), h = Math.max(1, d.h >> lv);
                        const layers = d.target === 0x806f ? Math.max(1, d.d >> lv) : d.target === 0x8c1a ? d.d : faces;
                        for (let z = 0; z < layers; z++) UPLOAD(gl, d, f, lv, z, w, h, blobAt(d.pixels[k++]));
                    }
                }
                return x;
            }
            case "renderbuffer": {
                const r = gl.createRenderbuffer();
                gl.bindRenderbuffer(0x8d41, r);
                if (d.w && d.h) {
                    if (d.samples) gl.renderbufferStorageMultisample(0x8d41, d.samples, d.fmt, d.w, d.h);
                    else gl.renderbufferStorage(0x8d41, d.fmt, d.w, d.h);
                }
                return r;
            }
            case "sampler": {
                const s = gl.createSampler();
                for (const [p, v] of d.params) {
                    if (p === 0x813a || p === 0x813b) gl.samplerParameterf(s, p, v); else gl.samplerParameteri(s, p, v);
                }
                return s;
            }
            case "uniform":
                return d.program >= 0 ? gl.getUniformLocation(get(d.program), d.name) : null;
            case "vao": {
                const v = gl.createVertexArray();
                gl.bindVertexArray(v);
                for (const [i, buf, enabled, size, type, normalized, stride, integer, divisor, off] of d.state.attrs) {
                    gl.bindBuffer(0x8892, get(buf));
                    if (integer) gl.vertexAttribIPointer(i, size, type, stride, off);
                    else gl.vertexAttribPointer(i, size, type, normalized, stride, off);
                    if (enabled) gl.enableVertexAttribArray(i);
                    gl.vertexAttribDivisor(i, divisor);
                }
                if (d.state.element >= 0) gl.bindBuffer(0x8893, get(d.state.element));
                gl.bindVertexArray(null);
                return v;
            }
            case "framebuffer": {
                const fb = gl.createFramebuffer();
                gl.bindFramebuffer(0x8ca8, fb);
                const atts = d.state.atts;
                const depth = atts.find((a) => a[0] === 0x8d00), stencil = atts.find((a) => a[0] === 0x8d20);
                for (const a of atts) {
                    let point = a[0];
                    if (point === 0x8d20 && depth && depth[2] === a[2]) continue;
                    if (point === 0x8d00 && stencil && stencil[2] === a[2]) point = 0x821a;
                    const obj = get(a[2]);
                    if (a[1] === 0x8d41) gl.framebufferRenderbuffer(0x8ca8, point, 0x8d41, obj);
                    else if (a[1] === 0x1702) {
                        const td = obj && info.get(obj);
                        const t = td && td.target;
                        if (t === 0x806f || t === 0x8c1a) gl.framebufferTextureLayer(0x8ca8, point, obj, a[3], a[5]);
                        else gl.framebufferTexture2D(0x8ca8, point, t === 0x8513 ? a[4] : 0x0de1, obj, a[3]);
                    }
                }
                return fb;
            }
            case "query": return gl.createQuery();
            case "sync": return gl.fenceSync(0x9117, 0);
            case "tf": return gl.createTransformFeedback();
        }
        return null;
    };

    const setUniform = (gl, loc, type, v) => {
        if (!loc || v === null || v === undefined) return;
        const a = Array.isArray(v) ? v : [v];
        switch (type) {
            case 0x1406: return gl.uniform1fv(loc, a);
            case 0x8b50: return gl.uniform2fv(loc, a);
            case 0x8b51: return gl.uniform3fv(loc, a);
            case 0x8b52: return gl.uniform4fv(loc, a);
            case 0x8b53: case 0x8b57: return gl.uniform2iv(loc, a.map(Number));
            case 0x8b54: case 0x8b58: return gl.uniform3iv(loc, a.map(Number));
            case 0x8b55: case 0x8b59: return gl.uniform4iv(loc, a.map(Number));
            case 0x1405: return gl.uniform1uiv(loc, a);
            case 0x8dc6: return gl.uniform2uiv(loc, a);
            case 0x8dc7: return gl.uniform3uiv(loc, a);
            case 0x8dc8: return gl.uniform4uiv(loc, a);
            case 0x8b5a: return gl.uniformMatrix2fv(loc, false, a);
            case 0x8b5b: return gl.uniformMatrix3fv(loc, false, a);
            case 0x8b5c: return gl.uniformMatrix4fv(loc, false, a);
            default: return gl.uniform1iv(loc, a.map(Number)); // int, bool, samplers
        }
    };

    // GL bindings a save or load touches, put back afterwards (the engine also resets its state every frame).
    const BINDINGS = [0x8894, 0x8f36, 0x8f37, 0x85b5, 0x8caa, 0x8ca6, 0x8ca7, 0x84e0, 0x8069, 0x8514, 0x8c1d, 0x806a,
        0x0d05, 0x0cf5, 0x88ed, 0x88ef, 0x8b8d, 0x9240, 0x9241, 0x9243, 0x0cf2, 0x0cf3, 0x0cf4, 0x806e, 0x806d];
    const saveBindings = (gl) => BINDINGS.map((p) => [p, gl.getParameter(p)]);
    const restoreBindings = (gl, s) => {
        const m = new Map(s);
        gl.bindVertexArray(m.get(0x85b5));
        gl.bindBuffer(0x8892, m.get(0x8894));
        gl.bindBuffer(0x8f36, m.get(0x8f36));
        gl.bindBuffer(0x8f37, m.get(0x8f37));
        gl.bindBuffer(0x88eb, m.get(0x88ed));
        gl.bindBuffer(0x88ec, m.get(0x88ef));
        gl.bindFramebuffer(0x8ca9, m.get(0x8ca6)); // draw
        gl.bindFramebuffer(0x8ca8, m.get(0x8caa)); // read
        gl.bindRenderbuffer(0x8d41, m.get(0x8ca7));
        gl.bindTexture(0x0de1, m.get(0x8069));
        gl.bindTexture(0x8513, m.get(0x8514));
        gl.bindTexture(0x8c1a, m.get(0x8c1d));
        gl.bindTexture(0x806f, m.get(0x806a));
        gl.activeTexture(m.get(0x84e0));
        for (const p of [0x0d05, 0x0cf5, 0x9240, 0x9241, 0x9243, 0x0cf2, 0x0cf3, 0x0cf4, 0x806e, 0x806d]) gl.pixelStorei(p, m.get(p));
        gl.useProgram(m.get(0x8b8d));
    };

    // ---------------------------------------------------------------- in-page states

    // Pack scripts (patch.js) keep their own JS state (current screen, selection...), which the wasm state does not
    // hold: window.__mwStateHooks.save() returns it as plain JSON, saved with the state; after every load the window
    // gets "miniweb:stateloaded" with detail {slot, source: "session" | "file", patch: that JSON or null}.
    const patchState = () => {
        try {
            const h = window.__mwStateHooks;
            return h && typeof h.save === "function" ? JSON.parse(JSON.stringify(h.save())) : null;
        } catch (e) { return null; }
    };
    // A load from the app's pause menu happens while the movie is paused, and calls into it (a button's hover) do not
    // take then: the event waits until the movie plays again.
    const moviePaused = () => {
        const p = document.querySelector("ruffle-player,ruffle-object,ruffle-embed");
        let r = null;
        try { r = p && (p.ruffle ? p.ruffle() : p); } catch (e) { r = p; }
        return !!r && r.isPlaying === false;
    };
    const loaded = (slot, source, patch) => {
        const fire = () => {
            try {
                window.dispatchEvent(new CustomEvent("miniweb:stateloaded", { detail: { slot, source, patch: patch || null } }));
            } catch (e) { /* a listener failed: the state is loaded anyway */ }
        };
        if (!moviePaused()) { fire(); return; }
        const t0 = realNow();
        const wait = () => { if (moviePaused() && realNow() - t0 < 600000) setTimeout(wait, 100); else fire(); };
        setTimeout(wait, 100);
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
            const st = { pages, length: ex.memory.buffer.byteLength, refs, book, gl: new Set(live), epoch,
                vtime: performance.now(), time: dnow.call(Date), file: null, patch: patchState() };
            // what a file needs that only this moment has: GL contents, closure pointers, audio
            try { st.file = describe(st); } catch (e) { st.file = { error: String(e && e.message || e) }; }
            states.set(slot, st);
            lastPages = pages;
            if (old) collect();
            return json({ ok: true, mb: Math.round(bytes / 1048576), ms: Math.round(realNow() - t0),
                file: st.file && st.file.error ? st.file.error : true });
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
                if (t && !kept.has(t)) neutralize(r, t);
                regs.splice(i, 1);
            }
            putMemory(ex, st.length, st.pages);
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
            loaded(slot, "session", st.patch);
            return json({ ok: true, ms: Math.round(realNow() - t0) });
        } catch (e) {
            return json({ error: String(e && e.message || e) });
        }
    };

    const neutralize = (r, t) => {
        try { r.reg.unregister(t); } catch (e) { /* gone */ }
        if ("cnt" in t) { t.a = 0; t.cnt = 0; } else if ("__wbg_ptr" in t) t.__wbg_ptr = 0;
    };

    // Memory only grows: the part past the state is cleared.
    const putMemory = (ex, length, pages) => {
        if (ex.memory.buffer.byteLength < length) ex.memory.grow((length - ex.memory.buffer.byteLength) / PAGE);
        const mem = new Uint8Array(ex.memory.buffer);
        for (let i = 0; i < pages.length; i++) {
            const p = pages[i];
            if (p) mem.set(p, i * PAGE); else mem.fill(0, i * PAGE, (i + 1) * PAGE);
        }
        if (mem.length > pages.length * PAGE) mem.fill(0, pages.length * PAGE);
    };

    S.slots = () => {
        const o = {};
        for (const [k, v] of states) o[k] = v.time;
        return json(o);
    };

    // ---------------------------------------------------------------- files

    // Builds the table description of a state. Blobs (GL contents) are kept apart.
    const describe = (st) => {
        const blobs = [];
        const blob = (u8) => { blobs.push(u8.slice()); return blobs.length - 1; };
        const singles = SINGLETONS();
        const glList = [], glIds = new Map();
        const gls = new Set();
        const ids = (o) => {
            if (glIds.has(o)) return glIds.get(o);
            const i = glList.length;
            glIds.set(o, i);
            glList.push(null);
            const inf = info.get(o);
            if (inf) gls.add(inf.gl);
            glList[i] = describeGL(o, ids, blob);
            return i;
        };
        const ctxSlot = new Map();
        const slots = new Array(st.refs.length);
        const audio = [];
        // GL work below changes bindings: keep them for every context in the table
        const ctxs = new Set(st.refs.filter((v) => GL2 && v instanceof GL2));
        const kept = [...ctxs].map((gl) => [gl, saveBindings(gl)]);
        try {
            st.refs.forEach((v, i) => {
                const t = typeOf(v);
                if (v === undefined || v === null || t === "boolean" || t === "number" || t === "string") { slots[i] = { v }; return; }
                const single = singles.find((s) => s[1] === v);
                if (single) { slots[i] = { s: single[0] }; return; }
                if (typeof v === "function") {
                    const j = closureOf.get(v);
                    slots[i] = j ? { c: [j.a, j.b, j.cnt] } : { m: t };
                    return;
                }
                if (GL2 && v instanceof GL2) { if (!ctxSlot.has(v)) ctxSlot.set(v, i); slots[i] = { m: t }; return; }
                if (info.has(v)) { slots[i] = { g: ids(v) }; return; }
                if (window.AudioBuffer && v instanceof AudioBuffer) {
                    slots[i] = { ab: [v.numberOfChannels, v.length, v.sampleRate] };
                    return;
                }
                if (window.AudioBufferSourceNode && v instanceof AudioBufferSourceNode) {
                    const fn = onendedOf.get(v);
                    slots[i] = { an: 1 };
                    if (fn) audio.push([i, st.refs.indexOf(fn)]);
                    return;
                }
                slots[i] = { m: t };
            });
        } finally {
            for (const [gl, s] of kept) restoreBindings(gl, s);
        }
        // each GL object's context, as a table slot
        const glCtx = glList.map((d, i) => {
            const o = [...glIds.entries()].find((e) => e[1] === i)[0];
            const g = info.get(o).gl;
            return ctxSlot.has(g) ? ctxSlot.get(g) : -1;
        });
        // exported objects (Rust structs with a JS wrapper), by registration order
        const wbg = [];
        for (const r of regs) {
            const t = r.token.deref();
            if (t && !("cnt" in t) && "__wbg_ptr" in t) wbg.push([r.n, typeOf(t), t.__wbg_ptr]);
        }
        let ctxTime = 0;
        for (const v of st.refs) if (window.AudioContext && v instanceof AudioContext) { ctxTime = v.currentTime; break; }
        return { slots, gl: glList, glCtx, audio, wbg, ctxTime, blobs };
    };

    const enc = new TextEncoder(), dec = new TextDecoder();
    const MAGIC = "MWSTATE1";

    // File: MAGIC, then deflate-raw of [u32 header length][header JSON][blobs...][memory pages...].
    S.exportFile = async (slot) => {
        const st = states.get(slot);
        if (!st) throw new Error("empty");
        if (!st.file || st.file.error) throw new Error("not saveable: " + (st.file ? st.file.error : "?"));
        const fd = st.file;
        const blobIndex = [];
        let off = 0;
        for (const b of fd.blobs) { blobIndex.push([off, b.byteLength]); off += b.byteLength; }
        const pageList = [];
        st.pages.forEach((p, i) => { if (p) pageList.push(i); });
        const header = enc.encode(json({ format: FORMAT, engine: wasmId, time: st.time, vtime: st.vtime,
            length: st.length, table: st.refs.length, slots: fd.slots, gl: fd.gl, glCtx: fd.glCtx, audio: fd.audio,
            wbg: fd.wbg, ctxTime: fd.ctxTime, patch: st.patch || null, blobs: blobIndex, pages: pageList }));
        const cs = new CompressionStream("deflate-raw");
        const w = cs.writable.getWriter();
        const out = new Response(cs.readable).arrayBuffer();
        const len = new Uint8Array(4);
        new DataView(len.buffer).setUint32(0, header.byteLength, true);
        await w.write(len);
        await w.write(header);
        for (const b of fd.blobs) await w.write(b);
        for (const i of pageList) await w.write(st.pages[i]);
        await w.close();
        const body = new Uint8Array(await out);
        const file = new Uint8Array(MAGIC.length + body.byteLength);
        file.set(enc.encode(MAGIC), 0);
        file.set(body, MAGIC.length);
        return file;
    };

    S.importFile = async (slot, bytes) => {
        try {
            const w = why();
            if (w) return json({ error: "unsupported: " + w });
            if (inflight > 0) return json({ error: "busy" });
            const t0 = realNow();
            const u8 = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
            if (dec.decode(u8.subarray(0, MAGIC.length)) !== MAGIC) return json({ error: "not a state" });
            const raw = new Uint8Array(await new Response(new Blob([u8.subarray(MAGIC.length)]).stream()
                .pipeThrough(new DecompressionStream("deflate-raw"))).arrayBuffer());
            const hl = new DataView(raw.buffer, raw.byteOffset, 4).getUint32(0, true);
            const h = JSON.parse(dec.decode(raw.subarray(4, 4 + hl)));
            if (h.format !== FORMAT) return json({ error: "incompatible: format " + h.format });
            if (h.engine && wasmId && h.engine !== wasmId) return json({ error: "incompatible: engine " + h.engine });
            const base = 4 + hl;
            const blobsEnd = base + (h.blobs.length ? h.blobs[h.blobs.length - 1][0] + h.blobs[h.blobs.length - 1][1] : 0);
            const blobAt = (k) => raw.subarray(base + h.blobs[k][0], base + h.blobs[k][0] + h.blobs[k][1]);
            const ex = inst.exports, table = ex.__wbindgen_externrefs;
            if (table.length > h.table) return json({ error: "incompatible: table" });
            // the objects this page made while starting, by slot
            const fresh = new Array(table.length);
            for (let i = 0; i < table.length; i++) fresh[i] = table.get(i);
            const refs = new Array(h.table);
            const singles = new Map(SINGLETONS());
            const missing = [];
            h.slots.forEach((d, i) => {
                if ("v" in d) refs[i] = d.v;
                else if (d.s) refs[i] = singles.get(d.s);
                else if (d.m || d.c) {
                    const f = fresh[i];
                    const want = d.c ? "function" : d.m;
                    if (f === undefined || (d.c ? typeof f !== "function" : typeOf(f) !== want)) missing.push(i + ":" + want);
                    refs[i] = f;
                }
            });
            if (missing.length) return json({ error: "incompatible: " + missing.slice(0, 5).join(",") });
            // GL objects, in the context at the same slot
            const byCtx = new Map();
            h.gl.forEach((d, i) => {
                const gl = h.glCtx[i] >= 0 ? refs[h.glCtx[i]] : null;
                if (!gl) return;
                if (!byCtx.has(gl)) byCtx.set(gl, []);
                byCtx.get(gl).push(i);
            });
            const made = new Array(h.gl.length);
            for (const [gl, idx] of byCtx) {
                const sub = idx.map((i) => h.gl[i]);
                // references inside descriptions are global indices: map them through this context's list
                const local = new Map(idx.map((g, k) => [g, k]));
                const remap = (d) => {
                    const c = JSON.parse(JSON.stringify(d));
                    const L = (x) => (x >= 0 && local.has(x) ? local.get(x) : -1);
                    if (c.kind === "program") c.shaders = c.shaders.map(L);
                    if (c.kind === "uniform") c.program = L(c.program);
                    if (c.kind === "vao") { c.state.attrs.forEach((a) => { a[1] = L(a[1]); }); c.state.element = L(c.state.element); }
                    if (c.kind === "framebuffer") c.state.atts.forEach((a) => { a[2] = L(a[2]); });
                    return c;
                };
                const objs = recreate(gl, sub.map(remap), blobAt);
                idx.forEach((g, k) => { made[g] = objs[k]; });
            }
            let ctx = null;
            for (const v of refs) if (window.AudioContext && v instanceof AudioContext) { ctx = v; break; }
            h.slots.forEach((d, i) => {
                if ("g" in d) refs[i] = made[d.g] || null;
                else if (d.ab) refs[i] = ctx ? ctx.createBuffer(d.ab[0], d.ab[1], d.ab[2]) : null;
                else if (d.an) refs[i] = ctx ? ctx.createBufferSource() : null;
            });
            // This page's own wasm-bindgen objects: closures at mapped slots take the state's pointers,
            // exported objects take theirs by creation order, and everything else is dropped.
            const savedOf = new Map(); // this page's closure state -> the state's [a, b, cnt]
            h.slots.forEach((d, i) => {
                const tok = d.c && closureOf.get(refs[i]);
                if (tok) savedOf.set(tok, d.c);
            });
            const wbg = new Map(h.wbg.map((x) => [x[0], x]));
            for (const r of [...regs]) { // re-registering below adds entries
                const t = r.token.deref();
                if (!t) continue;
                if ("cnt" in t) {
                    const fn = savedOf.get(t);
                    if (fn) { t.a = fn[0]; t.b = fn[1]; t.cnt = fn[2]; } else neutralize(r, t);
                } else if ("__wbg_ptr" in t) {
                    const x = wbg.get(r.n);
                    if (x && x[1] === typeOf(t)) {
                        t.__wbg_ptr = x[2];
                        try { r.reg.unregister(t); r.reg.register(t, x[2], t); } catch (e) { /* ignore */ }
                    } else neutralize(r, t);
                }
            }
            // memory and table
            if (table.length < h.table) table.grow(h.table - table.length, null);
            reserved = true;
            const pages = new Array(h.length / PAGE).fill(0);
            let p = blobsEnd;
            for (const i of h.pages) { pages[i] = raw.slice(p, p + PAGE); p += PAGE; }
            putMemory(ex, h.length, pages);
            for (let i = 0; i < h.table; i++) table.set(i, refs[i] === undefined ? null : refs[i]);
            // this page's GL objects the state doesn't use can go
            const keep = new Set(made.filter(Boolean));
            for (const o of [...live]) if (!keep.has(o)) { live.delete(o); deferred.add(o); }
            for (const o of keep) live.add(o);
            collect();
            // clocks: back to the state's moment
            offset = realNow() - h.vtime;
            if (ctx) audioOffset = h.ctxTime - realAudioTime(ctx);
            epoch++;
            lastPages = null;
            resync();
            // restart the audio chain: each buffer refills and schedules itself when its node ends
            for (const [, fnSlot] of h.audio) {
                const fn = fnSlot >= 0 ? refs[fnSlot] : null;
                if (typeof fn === "function") setTimeout(() => { try { fn(); } catch (e) { /* ignore */ } }, 0);
            }
            loaded(slot, "file", h.patch);
            // keep it as an in-page state too (instant reloads)
            const r = JSON.parse(S.save(slot));
            const kept = states.get(slot);
            if (kept) kept.patch = h.patch || null;   // the pack's script may not have taken it back yet (paused movie)
            return json({ ok: true, ms: Math.round(realNow() - t0), slot: r.ok ? slot : 0 });
        } catch (e) {
            return json({ error: String(e && e.stack || e) });
        }
    };

    // Host helpers. exportTo hands the file to the host in pieces, as Latin-1 strings (one char per byte),
    // since a WebView bridge passes strings. loadFile reads a file the host serves at url.
    S.exportTo = async (slot, write) => {
        const b = await S.exportFile(slot);
        const C = 1 << 20;
        for (let i = 0; i < b.length; i += C) {
            const e = Math.min(b.length, i + C);
            let str = "";
            for (let j = i; j < e; j += 32768) str += String.fromCharCode.apply(null, b.subarray(j, Math.min(e, j + 32768)));
            write(str, i === 0);
        }
        return b.length;
    };
    S.loadFile = async (slot, url) => {
        const r = await f.call(window, url);
        if (!r.ok) return json({ error: "empty" });
        return S.importFile(slot, await r.arrayBuffer());
    };

    S._inst = () => inst;
    S._regs = () => regs.map((r) => { const t = r.token.deref(); return t ? [r.n, typeOf(t), "cnt" in t ? "c" : t.__wbg_ptr] : null; });
})();
