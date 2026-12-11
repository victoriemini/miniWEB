# miniWEB file formats

These formats are the contract between miniWEB on every platform (Android today; desktop, iOS and a libretro core
are planned). Any build must read what another build wrote. Change a format only by bumping its version field and
keeping the reader of the old one.

Names follow what emulator users already know: RetroArch's `.state1`, `.state2`... with a `.png` thumbnail beside
each, and `.sav` for in-game saves (like most emulators, the extension names the purpose, not the encoding).

## `.web`: game package

A `.zip` with another extension. The player opens the shallowest `index.html`. With no `index.html`, a `.swf`
(Flash, played in Ruffle) or `.dcr`/`.dir`/`.dxr` (Shockwave, played in DirPlayer) inside is opened instead.
A loose `.swf` also opens, and files next to it are served too.

Optional `miniweb.json` next to `index.html`, the game's metadata and settings:

```json
{"id": "itch:123456", "description": "Shown on the game page", "author": "Studio", "gamepad": true,
 "cursor": false, "orientation": "landscape", "cover": "cover.png", "keyboard": {"A": "Space", "DPAD_UP": "ArrowUp"}}
```

| Key | Meaning |
|---|---|
| `id` | `source:id`; fixes the game's identity (saves, settings, cover) even if the content changes in an update. Without it, the identity is a hash of the content. |
| `description`, `author` | Game page text. |
| `gamepad` | The game reads the Gamepad API itself. |
| `cursor` | Move a cursor with the analog stick (mouse games). |
| `orientation` | `landscape`, `portrait` or `free`. |
| `cover` | Image inside the package used as the cover. |
| `keyboard` | Gamepad button → `KeyboardEvent.code`, for keyboard-only games. Buttons: `A B X Y L1 R1 L2 R2 SELECT START DPAD_UP DPAD_DOWN DPAD_LEFT DPAD_RIGHT`. |

Portuguese keys from early versions (`descricao`, `autor`, `orientacao` with `paisagem`/`retrato`/`livre`, `capa`,
`teclado`) are still read.

## `.sav`: in-game save

The game's own storage (localStorage and IndexedDB; Flash SharedObjects live in localStorage), as UTF-8 JSON:

```json
{"miniweb": 1, "ls": {"key": "value"}, "idb": [{"name": "db", "version": 1, "stores": [...]}]}
```

- `ls`: localStorage, key → string.
- `idb`: one entry per database: `name`, `version`, and `stores`, each with `name`, `keyPath`, `autoIncrement`,
  `indexes` (`name`, `keyPath`, `unique`, `multiEntry`) and `recs` (`k`, `v`: key and value, typed-encoded so binary
  data and dates survive JSON).

Written on exit, on pause and every minute; restored on launch. In folders the user sees, it's named after the game
(`<name>.sav`, characters storage refuses such as `:` become `_`); in the app's data folder, after the game's id.
Files named `<name>.sav.json` (up to 0.16.0) are renamed to `.sav` when found.

## `.state1`, `.state2`, `.state3`: savestate (Flash)

The whole running game at one moment, next to the `.sav`: `<name>.state<slot>`, with the thumbnail
`<name>.state<slot>.png` beside it.

```
"MWSTATE1"                      8 bytes, uncompressed
deflate-raw stream of:
  u32 little-endian             header length
  header                        UTF-8 JSON (below)
  blobs                         concatenated (GL contents), indexed by header.blobs
  memory pages                  64 KiB each, in header.pages order
```

Header fields:

| Field | Meaning |
|---|---|
| `format` | `1`. |
| `engine` | File name of Ruffle's `.wasm`, which carries a content hash. A state only loads into the same build. |
| `time`, `vtime` | Wall clock (ms) and the engine's clock (`performance.now`) at the moment of the state. |
| `length`, `pages` | Size of the wasm memory and the indices of its non-zero pages (the others are zero). |
| `table`, `slots` | Length of wasm-bindgen's externref table and a description of each entry: `{v}` a plain value, `{s}` a page singleton (`window`, `localStorage`...), `{m: type}` an object the engine creates while starting (mapped by slot), `{c: [a, b, cnt]}` a closure (mapped by slot, given these pointers), `{g: i}` WebGL object `i`, `{ab: [channels, length, rate]}` an AudioBuffer, `{an: 1}` an audio source node. |
| `gl`, `glCtx` | WebGL objects (buffers with contents, textures with pixels, shaders with source, programs with uniforms, samplers, VAOs, framebuffers, renderbuffers) and the table slot of each one's context. |
| `audio` | `[nodeSlot, closureSlot]` per audio buffer node: the closure that refills and schedules the next buffer. |
| `wbg` | Exported Rust objects (`[creation order, class, pointer]`). |
| `ctxTime` | The AudioContext clock at the moment of the state. |
| `blobs` | `[offset, length]` of each blob. |

How a state loads into a fresh page: the engine starts as usual, so the objects it creates while starting sit in the
same table slots as in the saved page; WebGL objects and audio buffers are recreated from their descriptions; the
memory and table are put back; the clocks are set back to the state's moment; focus and pointer state are sent again.
The implementation is `assets/miniweb/savestate.js`; it runs in any browser engine, so the same file loads on every
platform with the same Ruffle build.

The header also keeps `patch`: the JSON a remaster pack's script returned from `window.__mwStateHooks.save()` when
the state was saved (or `null`). After every load the page gets the window event `miniweb:stateloaded` with
`detail = {slot, source: "session" | "file", patch}`, so the pack puts its own state back (current screen, selection)
and tells the app the screen again. The clocks the page sees (`performance.now`, `Date.now`, the rAF timestamp,
`AudioContext.currentTime`) jump to the state's moment, possibly backwards: pack timers must accept that.

## Patch categories and shared modules

Each option of a pack's `patch.json` has a `category`, shown in the game settings: `display` (screen fit, 16:9 to
1:1), `input` (gamepad navigation, remapping, on-screen gamepad, instructions with the buttons), `translation`,
`save` (progress), `cheats`, `fix` (bugs, loading screens), `graphics`, `audio`, `achievements`.

A shared module is a fix for every game that has the same file, with or without a pack:
`assets/patches/_modules/<id>/module.json` = `{name{pt,en}, category, default, variants[{file, sha256, swfpatch}]}`.
When the game serves a file with that name and that sha256 (one variant per version of the file), the app applies
the variant's `.swfpatch`; a pack's own patch of the same file comes first. Switch per game: `"module:<id>"` in the
game's patch settings; the settings list the modules that applied to the game at least once. The modules are also
listed in miniWEB-db (`modules/<id>.json`, with the games that still need a variant). First module:
`cn-loading-screen` (Cartoon Network loading screen in full screen; Fight-O-Sphere's `preload.swf`).

## Remaster packs: what the app gives `patch.js`

`MiniWebPad` (Android bridge; other platforms give the same names):

- `inputMode()`: `"gamepad"`, `"keyboard"` or `"touch"`; `inputName()`, `inputFamily()` (`"xbox"`, `"playstation"`,
  `"nintendo"` or `""`: from the vendor id, else from the controllers of miniWEB-db, RetroArch autoconfig and
  SDL_GameControllerDB by vendor:product). Changes call `window.__miniwebInput(mode, name, family, touchUi)`.
- `touchUi()`: touch in landscape. The finger taps the game's own buttons: menus (`scene(name, true)`) get no on-screen
  gamepad and the pack shows no highlight until the first gamepad action (and hides it again on the next touch).
  Touch in portrait keeps the on-screen gamepad and the highlight. With a gamepad or keyboard the on-screen gamepad
  follows the player's option: hidden when the app decides (the default), shown when "On-screen gamepad" is on, even
  over menus. It changes with the orientation (4th argument of
  `__miniwebInput`).
- `scene(name, menu)`, `padState(name)`, `tap(x, y)`, `cursorAt(x, y)`: screen changes, on-screen gamepad state,
  real taps and the stick cursor.
- `keyLabel(code)`: the gamepad button that sends a key in the current mapping. `code` is a DOM `KeyboardEvent.code`
  (`"Space"`, `"KeyZ"`, `"ArrowUp"`). Returns JSON `{code, button, label, family, mode}` (`button` is `""` when no button
  sends it). The window event `miniweb:keymap` (`detail = {family, mode}`) fires when the mapping, the gamepad family
  or the input mode changes.

- `keyGlyph(code)`: what an on-screen instruction shows for a key in the current input mode, as JSON (with `code`,
  `button`, `family`, `mode`). Touch (the on-screen gamepad): the pad button that sends the key as the pad draws it in
  gameplay (state `game`, else the state showing the most controls): `{kind: "icon", name, size: 24, stroke: 2, path}`
  when it has an icon there, else `{kind: "text", text}` (its letter). Gamepad: the physical button by family
  (PlayStation face buttons as the icons `ps-cross`, `ps-circle`, `ps-square`, `ps-triangle`; Nintendo letters swapped
  by position, since Android's A is the south button, Nintendo's B; others as text). Keyboard, or no button sends the
  key: `{kind: "original"}` (the game's own art). `path` is the icon flattened to absolute `M x y L x y … Z` commands in
  its 24-unit box, for Flash `Graphics.moveTo`/`lineTo` with a round-capped stroke of 2 units. Changes come with
  `miniweb:keymap`.

In `patch.json`, a `replace` text may hold `{Key:<code>}` (for example `{Key:Space}`, `{Key:KeyZ}`): the label of the
button that sends that key, or nothing. `{Space}` is the same as `{Key:Space}`.
