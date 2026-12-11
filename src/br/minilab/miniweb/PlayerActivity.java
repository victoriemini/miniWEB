package br.minilab.miniweb;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.brotli.dec.BrotliInputStream;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * miniWEB: opens a web game packed in a .web file (a renamed .zip) or a Flash game (.swf, or a .web
 * with a .swf inside and no index.html), which runs in Ruffle (Flash emulator in WebAssembly, bundled in the APK).
 * The game is served from a fake https origin (no server), the handheld buttons become a gamepad in the
 * Gamepad API (or keys, through the profile), the stick can move a mouse cursor, and the game save
 * (localStorage + IndexedDB) is copied to a .sav file.
 */
public class PlayerActivity extends Activity {
    private static final String TAG = "miniWEB";
    private static final String DOMAIN = ".miniweb.local";
    private static final String BOOT = "/__miniweb/boot.html";
    private static final String FLASH = "__miniweb/flash.html";

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Prefs.withLanguage(base));
    }
    private static final String RUFFLE = "/__miniweb/ruffle/";
    private static final String DIRPLAYER = "/__miniweb/dirplayer/";
    private static final long SAVE_INTERVAL = 60_000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private WebView web;
    private LinearLayout notice;
    private TextView noticeText;
    private Button noticeButton;

    // state of the open game
    private volatile ZipFile zip;
    private volatile String host;
    private volatile String root = "";       // prefix inside the zip where index.html is
    private volatile String pageName = "index.html";
    private volatile String gameName;        // file name without .web/.swf
    private volatile String gameKey;           // game identity (save, config, cover): see GameId
    private volatile String gamePath;     // real path of the game (null if it came only as content://)
    private volatile File swfDir;          // loose Flash game: folder the .swf and its sibling files come from
    private volatile String swfUrl;          // Flash game: address of the .swf on the fake origin (null = HTML5 game)
    // Shockwave (Director) movie (.dcr/.dir/.dxr) in swfUrl: runs in DirPlayer instead of Ruffle. directorLaunch: the
    // Flashpoint launch command when it carries projector flags (--forceTheExitLock 0...), which DirPlayer reads itself
    private volatile String directorLaunch;
    private volatile File saveFile;
    // Flashpoint game zip (content/<host>/<path>): served on the game's original origin (http://<host>), so
    // sitelocks pass and files the .swf loads from its own domain (or sibling domains) come from the zip
    private volatile boolean flashpoint;
    private volatile boolean gameRunning = false;
    private long playTimerStart = 0;      // play time: start of the stretch being counted (0 = stopped)
    private String timedKey;
    /** Origin → {save file, key}: a save that arrives late goes to the right game, even after switching games. */
    private final Map<String, String[]> saveTargets = new java.util.concurrent.ConcurrentHashMap<>();
    private Intent pending;                 // intent waiting for file permission

    // resolved configuration (miniweb.json → game config → profile)
    private volatile boolean useGamepad = true;
    private final Map<Integer, Integer> keyboard = new HashMap<>();

    // stick cursor (mouse games, like almost every Flash game)
    private volatile boolean cursorEnabled = false;
    // pack "cursorHidden": cursorAt still points (real hover moves) but the cursor is never drawn, the right stick
    // does not move it and R2 does not click; the selected button shows by its own hover state
    private volatile boolean cursorHidden = false;
    private volatile float safeTop = 0;   // CSS px of the screen's top hidden by a camera cutout
    private View cursor;
    private float cx = -1, cy = -1;
    // pack menus: the cursor marks the selected button; once the stick moves it, it is free until the next D-pad press
    private boolean cursorFree;
    private boolean cursorPressed = false;
    private long cursorDownAt = 0, lastFrame = 0;
    private final Runnable cursorMover = this::cursorMover;
    private final Runnable hideCursor = () -> { if (cursor != null && !cursorPressed && !(this.patchMenu && patchNav())) cursor.setVisibility(View.GONE); };
    private boolean hatUp, hatDown, hatLeft, hatRight, triggerClick, cursorMoving;
    // game patch pack (GamePatch): its page script reports the screen shown; on a menu screen the gamepad navigates
    private volatile GamePatch pack;
    private volatile String patchBase;            // zip folder of the movie: pack file paths are relative to it
    private volatile String spaceLabel;           // gamepad button that sends Space (on-screen instructions)
    // key name (as in profiles: "Space", "Z", "ArrowUp") -> gamepad button that sends it ("A"), first in BUTTONS order
    private volatile Map<String, String> keyToButton = new HashMap<>();
    private volatile String patchScene = "";
    private volatile boolean patchMenu;
    private boolean stickKeys, l2Cursor, cheatInvul;
    private final boolean[] stickDir = new boolean[4];   // left stick as D-pad: up, down, left, right
    private final Map<Integer, Integer> turboKeys = new HashMap<>();
    private final Map<Integer, Runnable> turboRunners = new HashMap<>();
    private LinearLayout cheatBox;
    private VirtualPad pad;   // on-screen gamepad (shown while a game runs)
    private InputDevices.Info input = InputDevices.scan();   // connected gamepad / keyboard and mouse / touch only
    private boolean inputAnnounced;   // the "Controller: ..." message, once per game (like RetroArch)
    private android.hardware.input.InputManager inputManager;
    private final android.hardware.input.InputManager.InputDeviceListener inputListener =
            new android.hardware.input.InputManager.InputDeviceListener() {
                @Override public void onInputDeviceAdded(int id) { inputChanged(); }
                @Override public void onInputDeviceRemoved(int id) { inputChanged(); }
                @Override public void onInputDeviceChanged(int id) { inputChanged(); }
            };
    private TextView hud;   // debug log on: live input panel
    /** keyboard key sent to the game → sources holding it (Android button or HAT direction) */
    private final Map<Integer, java.util.Set<Integer>> heldKeys = new HashMap<>();

    // virtual gamepad (Gamepad API "standard" mapping)
    private final float[] keyButtons = new float[17];
    private final float[] axisButtons = new float[17];
    private final float[] axes = new float[4];
    private volatile boolean gamepadConnected = false;
    private boolean connectionNotified = false;

    // exit
    private boolean exiting = false;
    private JSONObject moduleSettings;   // the game's patch settings, for the shared modules ("module:<id>")
    private final Map<String, byte[]> moduleCache = new HashMap<>();   // zip entry -> patched bytes (empty: unchanged)

    /** A game file changed by the shared patch modules (GamePatch.applyModules), or null. */
    private byte[] moduleServe(String entry, GamePatch.Source original) {
        synchronized (moduleCache) {
            byte[] c = moduleCache.get(entry);
            if (c != null) return c.length == 0 ? null : c;
        }
        final String key = gameKey;
        byte[] b = GamePatch.applyModules(this, entry, original, moduleSettings, id -> { if (key != null) GamePatch.markSeen(this, key, id); });
        synchronized (moduleCache) { moduleCache.put(entry, b == null ? new byte[0] : b); }
        return b;
    }

    private boolean fromLibrary = false;     // opened from the library (otherwise: Cocoon, ES-DE, file manager)
    private final Runnable exitNow = this::finishPlayer;
    private final Runnable savingNotice = () -> Toast.makeText(this, getString(R.string.saving), Toast.LENGTH_SHORT).show();

    // pause menu
    private FrameLayout menu;
    private android.widget.ImageView pauseBackdrop;   // game screenshot behind the menu (the WebView is hidden while paused)
    private TextView pauseMenuTitle;
    private Button pauseMenuFirst;
    private boolean paused = false;
    private android.graphics.Bitmap pauseShot;
    /**
     * Savestates: <save name>.state1..3 next to the save, with a .png thumbnail beside each (RetroArch's naming).
     * The page (savestate.js) also keeps the states of this session in memory, for instant loads.
     */
    private static final int STATE_SLOTS = 3;
    private Button stateSaveItem, stateLoadItem;
    /** Slots saved or loaded in this page (in its memory). */
    private final boolean[] stateInPage = new boolean[STATE_SLOTS + 1];
    private android.app.Dialog stateBusy;
    /** State file being received from the page (written to .tmp, renamed when complete). */
    private java.io.OutputStream stateOut;
    private File stateTmp;
    /** First error writing the state file, shown in the failure message. */
    private volatile String stateWriteError;
    private final Runnable selectStart = () -> {
        if (keyButtons[8] > 0 && keyButtons[9] > 0) exitGame();
    };
    private final Runnable periodicSave = new Runnable() {
        @Override
        public void run() {
            exportSave();
            ui.postDelayed(this, SAVE_INTERVAL);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        input = InputDevices.scan(this);   // with miniWEB-db (needs the context the field initializer lacks)
        DebugLog.init(this);
        DebugLog.log("APP", "player opened " + getIntent().getStringExtra("path"));
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) {
            w.getAttributes().layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        FrameLayout screen = new FrameLayout(this);
        screen.setBackgroundColor(Color.BLACK);

        web = new WebView(this) {
            // An accessibility service (e.g. the Retroid's Game Assistant sidebar) makes Chromium build its
            // accessibility tree, and then it takes the mouse hover for "explore by touch": the stick cursor's
            // hover never reaches the game. The movie is a canvas with nothing to read, so the tree is not exposed.
            @Override
            public android.view.accessibility.AccessibilityNodeProvider getAccessibilityNodeProvider() {
                return null;
            }

            // a finger on the game is dropped when the patch says so for this input mode ("gameTouch")
            @Override
            public boolean dispatchTouchEvent(MotionEvent e) {
                if (blockFinger(e)) return true;
                return super.dispatchTouchEvent(e);
            }
        };
        web.setBackgroundColor(Color.BLACK);
        setupWebView();
        screen.addView(web, new FrameLayout.LayoutParams(-1, -1));
        // the game draws under the camera cutout (SHORT_EDGES): the page asks how much of the top is covered
        screen.setOnApplyWindowInsetsListener((v, in) -> {
            int top = 0;
            if (Build.VERSION.SDK_INT >= 28 && in.getDisplayCutout() != null) top = in.getDisplayCutout().getSafeInsetTop();
            safeTop = top / getResources().getDisplayMetrics().density;
            if (pad != null) pad.setTopInset(safeTop);
            return v.onApplyWindowInsets(in);
        });

        notice = new LinearLayout(this);
        notice.setOrientation(LinearLayout.VERTICAL);
        notice.setGravity(Gravity.CENTER);
        notice.setPadding(48, 48, 48, 48);
        notice.setBackgroundColor(Ui.BACKGROUND);
        noticeText = new TextView(this);
        noticeText.setTextColor(Color.WHITE);
        noticeText.setTextSize(18);
        noticeText.setGravity(Gravity.CENTER);
        notice.addView(noticeText);
        noticeButton = Ui.button(this, "", true);
        noticeButton.setVisibility(View.GONE);
        notice.addView(noticeButton);
        screen.addView(notice, new FrameLayout.LayoutParams(-1, -1));
        pauseBackdrop = new android.widget.ImageView(this);
        pauseBackdrop.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
        pauseBackdrop.setVisibility(View.GONE);
        screen.addView(pauseBackdrop, new FrameLayout.LayoutParams(-1, -1));
        cursor = new CursorArrow(this);
        cursor.setVisibility(View.GONE);
        int lc = Ui.dp(this, 26);
        screen.addView(cursor, new FrameLayout.LayoutParams(lc, lc));
        pad = new VirtualPad(this, new VirtualPad.Listener() {
            @Override
            public void onPadKey(int keyCode, boolean down) {
                if (paused || !gameRunning) return;
                long t = android.os.SystemClock.uptimeMillis();
                // the same key event a physical gamepad sends: mapping, patches and menus treat it alike
                dispatchKeyEvent(new KeyEvent(t, t, down ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, keyCode, 0, 0,
                        KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_GAMEPAD));
            }

            @Override
            public void onPadMenu() {
                if (gameRunning) openPauseMenu();
            }
        });
        pad.setVisibility(View.GONE);
        screen.addView(pad, new FrameLayout.LayoutParams(-1, -1));
        if (DebugLog.on()) {
            hud = new TextView(this);
            hud.setTextColor(Color.WHITE);
            hud.setTextSize(11);
            hud.setTypeface(android.graphics.Typeface.MONOSPACE);
            hud.setBackgroundColor(0x99000000);
            hud.setPadding(12, 6, 12, 6);
            hud.setFocusable(false);
            hud.setClickable(false);
            screen.addView(hud, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
            updateHud();
        }
        menu = buildPauseMenu();
        screen.addView(menu, new FrameLayout.LayoutParams(-1, -1));
        setContentView(screen);

        open(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        exportSave();
        if (paused) {
            paused = false;
            updatePad();
            menu.setVisibility(View.GONE);
            web.setVisibility(View.VISIBLE);
            pauseBackdrop.setVisibility(View.GONE);
            web.onResume();
            web.evaluateJavascript("window.__miniwebResume&&window.__miniwebResume()", null);
        }
        setIntent(i);
        open(i);
    }

    @Override
    protected void onResume() {
        super.onResume();
        DebugLog.log("APP", "resume");
        if (inputManager == null) inputManager = (android.hardware.input.InputManager) getSystemService(INPUT_SERVICE);
        inputManager.registerInputDeviceListener(inputListener, ui);
        inputChanged();
        if (!paused) web.onResume();
        enterFullscreen();
        startPlayTimer();
        ui.removeCallbacks(periodicSave);
        ui.postDelayed(periodicSave, SAVE_INTERVAL);
        if (pending != null && Prefs.canReadFiles()) {
            Intent i = pending;
            pending = null;
            open(i);
        }
    }

    @Override
    protected void onPause() {
        DebugLog.log("APP", "pause");
        stopPlayTimer();
        ui.removeCallbacks(periodicSave);
        releaseKeys();
        exportSave();
        web.onPause();
        if (inputManager != null) inputManager.unregisterInputDeviceListener(inputListener);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        web.destroy();
        closeZip();
        final File f = fpFile;
        final String id = fpId;
        final android.content.Context app = getApplicationContext();
        if (f != null && id != null) new Thread(() -> Flashpoint.mergeExtras(app, f, id)).start();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        DebugLog.log("APP", "window focus " + hasFocus);
        if (hasFocus) enterFullscreen();
        else if (web != null) releaseKeys();
    }

    @SuppressWarnings("deprecation")
    private void enterFullscreen() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    /** "Exit" in the pause menu: asks first, unless turned off in Advanced settings. */
    private void confirmExit() {
        if (!Prefs.confirmExit(this)) {
            exitGame();
            return;
        }
        android.app.AlertDialog d = Ui.dialog(this).setTitle(R.string.exit_confirm_title).setMessage(R.string.exit_confirm_msg)
                .setPositiveButton(R.string.exit, (x, w) -> exitGame())
                .setNegativeButton(R.string.cancel, null).create();
        d.setOnShowListener(x -> {
            View no = d.getButton(android.app.AlertDialog.BUTTON_NEGATIVE);
            if (no != null) no.requestFocus();   // the default answer keeps playing
        });
        d.show();
    }

    /** Exits saving: asks the game for the save and closes when it answers (or after 2.5 s). */
    private void exitGame() {
        if (exiting) return;
        exiting = true;
        stopPlayTimer();
        if (!gameRunning) {
            finishPlayer();
            return;
        }
        if (paused) {   // the WebView must run JS (visible, without the hidden-page throttle) to answer the save request
            web.setVisibility(View.VISIBLE);
            web.onResume();
        }
        ui.postDelayed(savingNotice, 600);   // only show the notice if saving takes a while
        exportSave();
        ui.postDelayed(exitNow, 2500);
    }

    /**
     * Closes the player. When opened from outside (Cocoon, ES-DE), it also leaves the recents list, so the launcher
     * does not find miniWEB "already open" and does not ask whether to close it next time.
     */
    private void finishPlayer() {
        ui.removeCallbacks(savingNotice);
        if (fromLibrary) finish();
        else finishAndRemoveTask();
    }

    // ---------------------------------------------------------------- pause menu

    private FrameLayout buildPauseMenu() {
        FrameLayout m = new FrameLayout(this);
        m.setBackgroundColor(Color.argb(215, 12, 10, 20));
        m.setClickable(true);
        m.setFocusable(false);   // clickable becomes focusable by itself (API 26+); focus must go only to the buttons
        m.setVisibility(View.GONE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 20);
        box.setPadding(p, p, p, p);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Ui.BACKGROUND);
        bg.setCornerRadius(Ui.dp(this, 20));
        box.setBackground(bg);
        TextView pauseLabel = Ui.textView(this, getString(R.string.pause_title), 13, Ui.ACCENT);
        pauseLabel.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        pauseLabel.setLetterSpacing(0.12f);
        box.addView(pauseLabel);
        pauseMenuTitle = Ui.titleView(this, "");
        pauseMenuTitle.setSingleLine(true);
        pauseMenuTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        pauseMenuTitle.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 14));
        box.addView(pauseMenuTitle);
        pauseMenuFirst = item(box, getString(R.string.pause_resume), true, this::closePauseMenu);
        cheatBox = new LinearLayout(this);
        cheatBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(cheatBox);
        item(box, getString(R.string.save_now), false, () -> {
            exportSave();
            Toast.makeText(this, getString(R.string.game_saved), Toast.LENGTH_SHORT).show();
        });
        // savestates (Ruffle games): shown when the page says it supports them
        stateSaveItem = item(box, getString(R.string.savestate_save), false, () -> chooseState(true));
        stateLoadItem = item(box, getString(R.string.savestate_load), false, () -> chooseState(false));
        stateSaveItem.setVisibility(View.GONE);
        stateLoadItem.setVisibility(View.GONE);
        final Button[] padItem = new Button[1];
        padItem[0] = item(box, padModeLabel(), false, () -> {
            Prefs.setPadShow(this, !Prefs.padShow(this));
            padItem[0].setText(padModeLabel());
        });
        item(box, getString(R.string.use_screen_as_cover), false, this::useShotAsCover);
        item(box, getString(R.string.reload_game), false, () -> {
            exportSave();
            closePauseMenu();
            clearStates();
            ui.postDelayed(() -> { if (web != null) web.reload(); }, 600);
        });
        item(box, getString(R.string.exit), false, this::confirmExit);
        TextView hint = Ui.textView(this, getString(R.string.pause_hint), 12, Ui.TEXT2);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, Ui.dp(this, 10), 0, 0);
        box.addView(hint);
        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.addView(box);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(this, 340), -2, Gravity.CENTER);
        m.addView(scroll, lp);
        return m;
    }

    private String padModeLabel() {
        return getString(R.string.pad_mode) + ": " + getString(Prefs.padShow(this) ? R.string.on : R.string.off);
    }

    private Button item(LinearLayout box, String text, boolean primary, Runnable action) {
        Button b = Ui.button(this, text, primary);
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Ui.dp(this, 8);
        box.addView(b, lp);
        return b;
    }

    /**
     * A device was connected or removed (or the activity came back): new mode, a message as in RetroArch, the
     * on-screen gamepad shown or hidden, and the game's patch told (window.__miniwebInput(mode, name, family)).
     */
    private void inputChanged() {
        InputDevices.Info now = InputDevices.scan(this), before = input;
        input = now;
        if (!now.sameAs(before)) {
            DebugLog.log("INPUT", now.toString());
            if (gameRunning) {
                for (String g : before.gamepads) if (!now.gamepads.contains(g)) toast(getString(R.string.input_gamepad_gone, g));
                if (!now.gamepads.isEmpty() && !now.gamepads.equals(before.gamepads)) announceInput();
                else if (!now.mode.equals(before.mode)) announceInput();
            }
            notifyInputMode();
            if (!now.mode.equals(before.mode) || !now.family.equals(before.family)) notifyKeymap();
        }
        lastTouchUi = touchUi();
        updatePad();
    }

    /** "Controller: Retroid Pocket Controller", "Keyboard and mouse" or "Touch screen: on-screen gamepad". */
    private void announceInput() {
        inputAnnounced = true;
        String m = input.mode.equals(InputDevices.GAMEPAD) ? getString(R.string.input_gamepad, input.gamepad)
                : input.mode.equals(InputDevices.KEYBOARD) ? getString(R.string.input_keyboard) : getString(R.string.input_touch);
        toast(m);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private void notifyInputMode() {
        if (web == null || !gameRunning) return;
        web.evaluateJavascript("window.__miniwebInput&&window.__miniwebInput(" + JSONObject.quote(input.mode) + ","
                + JSONObject.quote(input.gamepad) + "," + JSONObject.quote(input.family) + "," + touchUi() + ")", null);
    }

    /**
     * Touch in landscape: the finger taps the game's own buttons, so menus get no on-screen gamepad and the pack
     * script shows no highlight (MiniWebPad.touchUi(), 4th argument of window.__miniwebInput). Portrait keeps the
     * on-screen gamepad (Game Boy style) and the highlight; gamepad and keyboard always have the highlight.
     */
    private boolean touchUi() {
        return InputDevices.TOUCH.equals(input.mode)
                && getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
    }

    /** The key mapping or the gamepad family changed: pack scripts update their key labels (MiniWebPad.keyLabel). */
    private void notifyKeymap() {
        if (web == null || !gameRunning) return;
        web.evaluateJavascript("window.dispatchEvent(new CustomEvent('miniweb:keymap',{detail:{family:"
                + JSONObject.quote(input.family) + ",mode:" + JSONObject.quote(input.mode) + "}}))", null);
    }

    /** Gamepad button label for a key (DOM code "KeyZ", "Space", or a profile key name "Z"), or null. */
    String keyButtonLabel(String code) {
        String b = keyToButton.get(KeyEvent.keyCodeToString(keyCodeForDom(code)));
        return b == null ? null : Controls.buttonLabel(this, b);
    }

    private JSONObject keyGlyph(String code) throws Exception {
        String b = keyToButton.get(KeyEvent.keyCodeToString(keyCodeForDom(code)));
        InputDevices.Info in = input;
        JSONObject r = new JSONObject().put("code", code).put("button", b == null ? "" : b)
                .put("family", in.family).put("mode", in.mode);
        if (b == null || InputDevices.KEYBOARD.equals(in.mode)) return r.put("kind", "original");
        if (InputDevices.TOUCH.equals(in.mode)) {
            GamePatch pk = pack;
            JSONObject tp = pk != null ? pk.json.optJSONObject("touchPad") : null;
            String icon = padIconFor(tp, b);
            JSONObject g = icon != null ? iconGlyph(icon, pk.id) : null;
            if (g != null) return copy(g, r);
            return r.put("kind", "text").put("text", b.startsWith("DPAD_") ? Controls.buttonLabel(this, b) : b);
        }
        // a physical gamepad
        String[] face = {"A", "B", "X", "Y"};
        int i = java.util.Arrays.asList(face).indexOf(b);
        if (i >= 0 && "playstation".equals(in.family)) {
            JSONObject g = iconGlyph(new String[]{"ps-cross", "ps-circle", "ps-square", "ps-triangle"}[i], null);
            if (g != null) return copy(g, r);
        }
        if (i >= 0 && "nintendo".equals(in.family)) return r.put("kind", "text").put("text", new String[]{"B", "A", "Y", "X"}[i]);
        return r.put("kind", "text").put("text", Controls.buttonLabel(this, b));
    }

    private static JSONObject copy(JSONObject from, JSONObject to) throws Exception {
        for (Iterator<String> it = from.keys(); it.hasNext(); ) { String k = it.next(); to.put(k, from.get(k)); }
        return to;
    }

    /** Icon of a pad button in the gameplay state: the "game" state, else the one that shows the most controls. */
    private static String padIconFor(JSONObject touchPad, String button) {
        JSONObject states = touchPad != null ? touchPad.optJSONObject("states") : null;
        if (states == null) return null;
        JSONObject best = states.optJSONObject("game");
        if (best == null) {
            int most = -1;
            for (Iterator<String> it = states.keys(); it.hasNext(); ) {
                JSONObject st = states.optJSONObject(it.next());
                JSONArray show = st != null ? st.optJSONArray("show") : null;
                int n = show != null ? show.length() : 0;
                if (st != null && n > most) { most = n; best = st; }
            }
        }
        JSONObject icons = best != null ? best.optJSONObject("icons") : null;
        String n = icons != null ? icons.optString(button, "") : "";
        return n.isEmpty() ? null : n;
    }

    /** {kind: "icon", name, size, stroke, path}: the pack's icons/<name>.svg, else assets/pad/icons, flattened. */
    private JSONObject iconGlyph(String name, String packId) throws Exception {
        if (!name.matches("[a-z0-9-]+")) return null;
        String[] where = packId != null ? new String[]{"patches/" + packId + "/icons/", "pad/icons/"} : new String[]{"pad/icons/"};
        for (String dir : where) {
            SvgIcon ic;
            try (InputStream in = getAssets().open(dir + name + ".svg")) {
                ic = SvgIcon.parse(new String(Library.readBytes(in), StandardCharsets.UTF_8));
            } catch (IOException e) {
                continue;
            }
            StringBuilder d = new StringBuilder();
            android.graphics.PathMeasure pm = new android.graphics.PathMeasure(ic.path, false);
            float[] pt = new float[2];
            float step = ic.size / 96f;   // a quarter unit in a 24-unit box: smooth at any size an instruction uses
            do {
                float len = pm.getLength();
                if (len <= 0) continue;
                int n = Math.max(1, (int) Math.ceil(len / step));
                java.util.List<float[]> pts = new java.util.ArrayList<>();
                for (int k = 0; k <= n; k++) {
                    pm.getPosTan(len * k / n, pt, null);
                    float[] q = {pt[0], pt[1]};
                    int m = pts.size();
                    if (m >= 2) {   // a point on the line of the last two replaces the last one (straight runs: 2 points)
                        float[] a = pts.get(m - 2), b = pts.get(m - 1);
                        float cross = (b[0] - a[0]) * (q[1] - a[1]) - (b[1] - a[1]) * (q[0] - a[0]);
                        float base = (float) Math.hypot(q[0] - a[0], q[1] - a[1]);
                        if (base > 0 && Math.abs(cross) / base < ic.size / 1200f) { pts.set(m - 1, q); continue; }   // 0.02 units
                    }
                    pts.add(q);
                }
                for (int k = 0; k < pts.size(); k++)
                    d.append(k == 0 ? "M" : "L").append(fmt(pts.get(k)[0])).append(' ').append(fmt(pts.get(k)[1]));
                if (pm.isClosed()) d.append("Z");
            } while (pm.nextContour());
            return new JSONObject().put("kind", "icon").put("name", name).put("size", ic.size).put("stroke", 2).put("path", d.toString());
        }
        return null;
    }

    private static String fmt(float v) {
        String s = String.format(Locale.ROOT, "%.2f", v);
        return s.contains(".") ? s.replaceAll("0+$", "").replaceAll("\\.$", "") : s;
    }

    /** DOM KeyboardEvent.code ("KeyZ", "Digit1", "ShiftLeft", "Space") or a profile key name to an Android key code. */
    static int keyCodeForDom(String code) {
        String n = code == null ? "" : code.trim();
        if (n.matches("Key[A-Z]")) n = n.substring(3);
        else if (n.matches("Digit[0-9]")) n = n.substring(5);
        else if (n.matches("(Shift|Control|Alt)(Left|Right)")) n = n.replaceAll("(Left|Right)$", "");
        return keyCodeFor(n);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        boolean ui = touchUi();
        if (ui != lastTouchUi) {   // the pad and the pack's highlight follow the orientation at once
            lastTouchUi = ui;
            updatePad();
            notifyInputMode();
        }
    }
    private boolean lastTouchUi;

    /** The on-screen gamepad shows while a game runs (not over the pause menu or a notice). */
    private void updatePad() {
        if (pad == null) return;
        boolean wanted = Prefs.padShow(this) && (!Prefs.padHide(this) || input.mode.equals(InputDevices.TOUCH));
        boolean show = wanted && gameRunning && !paused && notice.getVisibility() != View.VISIBLE;
        if (pack != null && patchMenu && touchUi()) show = false;   // touch + landscape: the finger taps the menu itself
        if (!show) pad.releaseAll();
        pad.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    /** Takes a screenshot (for "Use as cover"), releases the game buttons and shows the menu. */
    private void openPauseMenu() {
        if (paused || exiting) return;
        boolean padShown = pad.getVisibility() == View.VISIBLE;
        DebugLog.log("APP", "pause menu");
        if (!gameRunning) {
            exitGame();
            return;
        }
        paused = true;
        updatePad();
        stopPlayTimer();
        releaseCursor();
        releaseKeys();
        cursor.setVisibility(View.GONE);
        java.util.Arrays.fill(keyButtons, 0f);
        java.util.Arrays.fill(axisButtons, 0f);
        java.util.Arrays.fill(axes, 0f);
        pauseShot = null;
        Runnable showMenu = () -> {
            if (!paused) return;
            pauseMenuTitle.setText(gameName == null ? "" : gameName);
            fillCheats();
            // the stopped game does not need redrawing on every menu frame: the screenshot takes the WebView's place
            if (pauseShot != null) {
                pauseBackdrop.setImageBitmap(pauseShot);
                pauseBackdrop.setVisibility(View.VISIBLE);
            }
            web.setVisibility(View.INVISIBLE);
            menu.setVisibility(View.VISIBLE);
            menu.setAlpha(0f);
            menu.animate().alpha(1f).setDuration(120).start();
            web.evaluateJavascript("window.__miniwebPause&&window.__miniwebPause()", null);
            web.evaluateJavascript("window.__mwSavestate?__mwSavestate.supported():'no'", r -> {
                int v = "\"true\"".equals(r) ? View.VISIBLE : View.GONE;
                stateSaveItem.setVisibility(v);
                stateLoadItem.setVisibility(v);
            });
            // Flash game: Ruffle pauses internally; WebView.onPause() with its WebGL alive freezes the app drawing
            if (swfUrl == null && !flashpoint) web.onPause();
            // the patch's menu clicks are real touches, which put the window in touch mode: plain requestFocus()
            // fails there, and the first D-pad press would only bring the focus back
            pauseMenuFirst.requestFocusFromTouch();
        };
        View d = getWindow().getDecorView();
        if (padShown && Build.VERSION.SDK_INT >= 26) {
            // the screenshot is also "Use as cover": wait for a frame drawn without the on-screen gamepad
            ui.postDelayed(() -> pauseShot(showMenu), 80);
            return;
        }
        pauseShot(showMenu);
    }

    /** Copies the window into pauseShot (API 26+), then shows the menu. */
    private void pauseShot(Runnable showMenu) {
        if (!paused) return;
        View d = getWindow().getDecorView();
        if (Build.VERSION.SDK_INT >= 26 && d.getWidth() > 0 && d.getHeight() > 0) {
            final android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(d.getWidth(), d.getHeight(),
                    android.graphics.Bitmap.Config.ARGB_8888);
            try {
                android.view.PixelCopy.request(getWindow(), bm, r -> {
                    if (r == android.view.PixelCopy.SUCCESS) pauseShot = bm;
                    showMenu.run();
                }, ui);
                return;
            } catch (Exception e) {
                Log.w(TAG, "pause: screenshot failed", e);
            }
        }
        showMenu.run();
    }

    private boolean isInPauseMenu(View v) {
        if (v == menu) return false;
        for (View x = v; x != null; x = x.getParent() instanceof View ? (View) x.getParent() : null) {
            if (x == menu) return true;
        }
        return false;
    }

    private void closePauseMenu() {
        if (!paused) return;
        DebugLog.log("APP", "resume from menu");
        paused = false;
        updatePad();
        startPlayTimer();
        menu.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
        pauseBackdrop.setVisibility(View.GONE);
        pauseBackdrop.setImageBitmap(null);
        web.onResume();
        web.evaluateJavascript("window.__miniwebResume&&window.__miniwebResume()", null);
        if (pack != null && pack.opt("cheats")) {
            final String js = "window.__mwCheat&&__mwCheat('mwInvul'," + cheatInvul + ")";
            ui.postDelayed(() -> { if (web != null && !paused) web.evaluateJavascript(js, null); }, 200);
        }
        web.requestFocus();
        enterFullscreen();
    }

    private void clearStates() {
        java.util.Arrays.fill(stateInPage, false);
    }

    private File stateFile(int slot) {
        File sv = saveFile;
        return sv == null ? null : Prefs.stateFile(sv, slot);
    }

    private static File thumbOf(File state) {
        return new File(state.getPath() + ".png");
    }

    /** Slot list (thumbnail and time) to save into or load from. */
    private void chooseState(final boolean save) {
        final Integer[] slots = new Integer[STATE_SLOTS];
        final File[] files = new File[STATE_SLOTS + 1];
        final android.graphics.Bitmap[] shots = new android.graphics.Bitmap[STATE_SLOTS + 1];
        for (int i = 1; i <= STATE_SLOTS; i++) {
            slots[i - 1] = i;
            files[i] = stateFile(i);
            File t = files[i] == null ? null : thumbOf(files[i]);
            if (t != null && t.exists()) shots[i] = android.graphics.BitmapFactory.decodeFile(t.getPath());
        }
        final java.text.DateFormat date = android.text.format.DateFormat.getDateFormat(this);
        final java.text.DateFormat time = android.text.format.DateFormat.getTimeFormat(this);
        android.widget.ArrayAdapter<Integer> rows = new android.widget.ArrayAdapter<Integer>(this, 0, slots) {
            private boolean has(int n) { return stateInPage[n] || (files[n] != null && files[n].exists()); }
            @Override public boolean isEnabled(int pos) { return save || has(pos + 1); }
            @Override public View getView(int pos, View old, android.view.ViewGroup parent) {
                int n = pos + 1, pad = Ui.dp(getContext(), 10);
                LinearLayout row = new LinearLayout(getContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(pad * 2, pad, pad * 2, pad);
                android.widget.ImageView img = new android.widget.ImageView(getContext());
                img.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                img.setBackgroundColor(Color.rgb(30, 27, 40));
                if (shots[n] != null) img.setImageBitmap(shots[n]);
                row.addView(img, new LinearLayout.LayoutParams(Ui.dp(getContext(), 96), Ui.dp(getContext(), 54)));
                String when = getString(R.string.savestate_empty);
                if (files[n] != null && files[n].exists()) {
                    java.util.Date d = new java.util.Date(files[n].lastModified());
                    when = date.format(d) + " " + time.format(d);
                }
                TextView t = Ui.textView(getContext(), getString(R.string.savestate_slot, n) + "  ·  " + when, 16,
                        isEnabled(pos) ? Color.WHITE : Ui.TEXT2);
                t.setPadding(pad * 2, 0, 0, 0);
                row.addView(t);
                return row;
            }
        };
        Ui.dialog(this)
                .setTitle(getString(save ? R.string.savestate_save : R.string.savestate_load))
                .setAdapter(rows, (d, pos) -> {
                    if (save) saveState(pos + 1); else loadState(pos + 1);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void stateBusy(int text) {
        if (stateBusy != null) stateBusy.dismiss();
        stateBusy = text == 0 ? null : Ui.dialog(this).setMessage(getString(text)).setCancelable(false).show();
    }

    /** Saves in the page, then the page sends the file in pieces (Bridge.stateChunk) and reports (stateDone). */
    private void saveState(final int slot) {
        if (web == null || stateFile(slot) == null) return;
        stateBusy(R.string.savestate_saving);
        final android.graphics.Bitmap shot = pauseShot;
        if (shot != null) {
            final File thumb = thumbOf(stateFile(slot));
            new Thread(() -> {
                int w = Ui.dp(this, 192), h = Math.max(1, w * shot.getHeight() / Math.max(1, shot.getWidth()));
                File tmp = new File(thumb.getPath() + ".tmp");
                try (java.io.FileOutputStream o = new java.io.FileOutputStream(tmp)) {
                    android.graphics.Bitmap.createScaledBitmap(shot, w, h, true).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o);
                } catch (IOException e) {
                    Log.w(TAG, "state: thumbnail failed", e);
                }
                // renamed only with the state (stateDone)
            }).start();
        }
        web.evaluateJavascript("(function(){var r=__mwSavestate.save(" + slot + "),o=JSON.parse(r);"
                + "if(!o.ok||o.file!==true){MiniWebPad.stateDone('save'," + slot + ",r);return;}"
                + "__mwSavestate.exportTo(" + slot + ",function(s,first){MiniWebPad.stateChunk(" + slot + ",s,first);})"
                + ".then(function(){MiniWebPad.stateDone('save'," + slot + ",r);},"
                + "function(e){MiniWebPad.stateDone('save'," + slot + ",JSON.stringify({error:String(e&&e.message||e)}));});})()", null);
    }

    private void loadState(final int slot) {
        if (web == null) return;
        if (stateInPage[slot]) {
            web.evaluateJavascript("__mwSavestate.load(" + slot + ")", r -> stateDone("load", slot, r));
            return;
        }
        stateBusy(R.string.savestate_loading);
        web.evaluateJavascript("__mwSavestate.loadFile(" + slot + ",'" + RUFFLE + "state" + slot + "')"
                + ".then(function(r){MiniWebPad.stateDone('load'," + slot + ",r);},"
                + "function(e){MiniWebPad.stateDone('load'," + slot + ",JSON.stringify({error:String(e&&e.message||e)}));})", null);
    }

    /** Result of a save or load (op), as the page's JSON. On the UI thread. */
    private void stateDone(String op, int slot, String result) {
        stateBusy(0);
        DebugLog.log("STATE", op + " " + slot + ": " + result);
        Log.i(TAG, "state " + op + " " + slot + ": " + (result == null ? "null" : result.length() > 300 ? result.substring(0, 300) : result));
        boolean save = "save".equals(op);
        File file = stateFile(slot);
        File tmp = file == null ? null : new File(file.getPath() + ".tmp");
        File thumbTmp = file == null ? null : new File(thumbOf(file).getPath() + ".tmp");
        String err = stateError(result);
        if (save) {
            try {
                if (stateOut != null) stateOut.close();
            } catch (IOException e) {
                if (err == null) err = getString(R.string.savestate_failed, e.getMessage());
            }
            stateOut = null;
            if (err == null && (tmp == null || !tmp.exists() || !(file.delete() || !file.exists()) || !tmp.renameTo(file))) {
                err = getString(R.string.savestate_failed, stateWriteError != null ? stateWriteError : "file " + tmp);
            }
            if (err == null && thumbTmp.exists()) {
                thumbOf(file).delete();
                thumbTmp.renameTo(thumbOf(file));
            }
            if (tmp != null) tmp.delete();
            if (thumbTmp != null) thumbTmp.delete();
        }
        if (err != null) {
            toast(err);
            return;
        }
        stateInPage[slot] = true;
        toast(getString(save ? R.string.savestate_saved : R.string.savestate_loaded, slot));
        closePauseMenu();
    }

    /** null if the JS result says ok, else the message to show. */
    private String stateError(String result) {
        try {
            Object v = new org.json.JSONTokener(result).nextValue();
            JSONObject o = v instanceof JSONObject ? (JSONObject) v : new JSONObject(String.valueOf(v));
            if (o.optBoolean("ok")) return null;
            String e = o.optString("error");
            if ("busy".equals(e)) return getString(R.string.savestate_busy);
            if (e.startsWith("incompatible")) return getString(R.string.savestate_incompatible);
            return getString(R.string.savestate_failed, e);
        } catch (Exception ex) {
            return getString(R.string.savestate_failed, String.valueOf(result));
        }
    }

    private void useShotAsCover() {
        final android.graphics.Bitmap bm = pauseShot;
        if (bm == null) {
            Toast.makeText(this, getString(R.string.screenshot_failed), Toast.LENGTH_SHORT).show();
            return;
        }
        final String k = gameKey, path = gamePath;
        new Thread(() -> {
            boolean ok = storeScreenshot(bm, Library.chosenCover(this, k), 512, false);
            if (ok && path != null) Library.forgetCover(this, new File(path));
            ui.post(() -> Toast.makeText(this, getString(ok ? R.string.cover_updated : R.string.screen_empty),
                    Toast.LENGTH_SHORT).show());
        }).start();
    }

    // ---------------------------------------------------------------- open the .web

    private void showMessage(String text) {
        noticeText.setText(text);
        noticeButton.setVisibility(View.GONE);
        notice.setVisibility(View.VISIBLE);
        updatePad();
    }

    private void open(Intent i) {
        clearStates();
        stopPlayTimer();
        gameRunning = false;
        inputAnnounced = false;
        updatePad();
        final Uri uri = i != null ? i.getData() : null;
        String p = null;
        if (i != null) {
            p = i.getStringExtra("path");
            if (p == null) p = i.getStringExtra("ROM");
            fromLibrary = i.getBooleanExtra("fromLibrary", false);
        }
        if (uri == null && p == null) {
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        final String path = p != null ? p : ("file".equals(uri.getScheme()) ? uri.getPath() : null);
        showMessage(getString(R.string.loading));
        final Intent original = i;
        new Thread(() -> {
            try {
                File file = locate(uri, path);
                prepareGame(file);
                ui.post(this::loadPage);
            } catch (SecurityException | IOException e) {
                Log.w(TAG, "open failed", e);
                if (path != null && !Prefs.canReadFiles()) {
                    ui.post(() -> askPermission(original));
                } else {
                    ui.post(() -> showMessage(getString(R.string.open_failed, String.valueOf(e))));
                }
            } catch (Exception e) {
                Log.e(TAG, "open error", e);
                ui.post(() -> showMessage(getString(R.string.open_error, String.valueOf(e))));
            }
        }).start();
    }

    private void askPermission(Intent i) {
        pending = i;
        noticeText.setText(R.string.launcher_path_only);
        noticeButton.setText(R.string.allow_file_access);
        noticeButton.setVisibility(View.VISIBLE);
        noticeButton.setOnClickListener(v -> {
            Intent s = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            try {
                startActivity(s);
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
        });
        notice.setVisibility(View.VISIBLE);
        updatePad();
    }

    private static String nameFromPath(String s) {
        int k = s.lastIndexOf('/');
        return k >= 0 ? s.substring(k + 1) : s;
    }

    private void setGameName(String name, String path) {
        gameName = GameId.baseName(name);
        gamePath = path;
    }

    /**
     * Returns the file to open. If the real path is readable, uses it directly (no copy);
     * otherwise copies the content:// into the app cache (keeping only the current game).
     */
    private File locate(Uri uri, String path) throws IOException {
        if (path != null) {
            File f = new File(path);
            if (f.isFile() && f.canRead()) {
                setGameName(f.getName(), f.getAbsolutePath());
                return f;
            }
        }
        if (uri == null || "file".equals(uri.getScheme())) {
            throw new IOException(getString(R.string.no_access_to, path));
        }
        String name = null;
        long size = -1;
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int a = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int t = c.getColumnIndex(OpenableColumns.SIZE);
                if (a >= 0) name = c.getString(a);
                if (t >= 0 && !c.isNull(t)) size = c.getLong(t);
            }
        } catch (Exception ignored) {
        }
        InputStream in;
        try {
            in = getContentResolver().openInputStream(uri);
        } catch (SecurityException e) {
            throw new IOException(getString(R.string.no_access_to, String.valueOf(uri)), e);
        }
        if (in == null) throw new IOException(getString(R.string.no_access_to, String.valueOf(uri)));
        if (name == null) name = path != null ? nameFromPath(path) : uri.getLastPathSegment();
        if (name == null) name = "game.web";
        name = name.replace('/', '_');
        if (!Library.isGame(name)) name += ".web";
        setGameName(name, path);

        // the copy keeps the original name (the game identity uses the name to inherit data)
        File cacheRoot = new File(getCacheDir(), "jogos");
        File folder = new File(cacheRoot, Integer.toHexString(name.hashCode()));
        folder.mkdirs();
        File dest = new File(folder, name);
        File[] staleOnes = cacheRoot.listFiles();
        if (staleOnes != null) for (File v : staleOnes) if (!v.equals(folder)) deleteAll(v);

        if (dest.exists() && size > 0 && dest.length() == size) {
            in.close();
            return dest;
        }
        closeZip();
        File tmp = new File(folder, "copia.tmp");
        try (InputStream src = in; OutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = src.read(buf)) != -1) out.write(buf, 0, n);
        }
        if (!tmp.renameTo(dest)) throw new IOException("could not write the cache");
        return dest;
    }

    private static void deleteAll(File f) {
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) deleteAll(x);
        f.delete();
    }

    private boolean hasGame() {
        return zip != null || swfDir != null;
    }

    private void closeZip() {
        ZipFile z = zip;
        zip = null;
        if (z != null) try { z.close(); } catch (IOException ignored) { }
    }

    /** Opens the game (zip or .swf), finds the start page and resolves the identity and the configuration. */
    private void prepareGame(File file) throws IOException {
        closeZip();
        pack = null;
        synchronized (moduleCache) { moduleCache.clear(); }
        patchScene = "";
        patchMenu = false;
        swfDir = null;
        swfUrl = null;
        flashpoint = false;
        gameKey = GameId.keyFor(this, file);
        host = "g" + Integer.toHexString(gameKey.hashCode()) + DOMAIN;
        Log.d(TAG, "game: " + gameName + " key=" + gameKey);
        if (GameId.isSwf(file)) {
            root = "";
            pageName = FLASH;
            swfUrl = "/" + Uri.encode(file.getName());
            swfDir = file.getParentFile();
            saveFile = Prefs.saveFile(this, gamePath, gameName, gameKey);
            resolveConfig(null);
            registerSaveTarget();
            return;
        }
        ZipFile z = new ZipFile(file);
        String fp = Flashpoint.zipId(z);
        if (fp != null) {
            fpFile = file;
            fpId = fp;
            prepareFlashpoint(z, fp);
            return;
        }
        String best = null;
        int depth = Integer.MAX_VALUE;
        String anyHtml = null, swf = null;
        int swfDepth = Integer.MAX_VALUE;
        directorLaunch = null;
        Enumeration<? extends ZipEntry> en = z.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            if (e.isDirectory()) continue;
            String n = e.getName();
            if (n.startsWith("__MACOSX/")) continue;
            String base = nameFromPath(n).toLowerCase(Locale.ROOT);
            int d = n.length() - n.replace("/", "").length();
            if (base.equals("index.html") && d < depth) {
                depth = d;
                best = n;
            }
            if (anyHtml == null && (base.endsWith(".html") || base.endsWith(".htm"))) anyHtml = n;
            // the shallowest movie; at the same depth a Director movie wins (its sibling .swf would be a cast member)
            if ((base.endsWith(".swf") && d < swfDepth) || (isDirector(base) && (d < swfDepth || (d == swfDepth && !isDirector(swf))))) {
                swfDepth = d;
                swf = n;
            }
        }
        if (best == null) best = anyHtml;
        if (best == null && swf != null) {
            // .web with a Flash game inside: the page is generated by the app and the .swf runs in Ruffle (a Director
            // movie, in DirPlayer)
            int k = swf.lastIndexOf('/');
            root = k >= 0 ? swf.substring(0, k + 1) : "";
            pageName = FLASH;
            swfUrl = "/" + Uri.encode(swf.substring(k + 1));
            zip = z;
            saveFile = Prefs.saveFile(this, gamePath, gameName, gameKey);
            resolveConfig(z);
            registerSaveTarget();
            return;
        }
        if (best == null) {
            z.close();
            throw new IOException(getString(R.string.web_missing_index));
        }
        int k = best.lastIndexOf('/');
        root = k >= 0 ? best.substring(0, k + 1) : "";
        pageName = k >= 0 ? best.substring(k + 1) : best;
        zip = z;
        saveFile = Prefs.saveFile(this, gamePath, gameName, gameKey);
        resolveConfig(z);
        registerSaveTarget();
    }

    /** Flashpoint zip: start URL from the catalog (launchCommand), or the first .swf in the zip. */
    private volatile File fpFile;
    private volatile String fpId;

    private void prepareFlashpoint(ZipFile z, String id) throws IOException {
        Flashpoint.Entry e = Flashpoint.find(this, id);
        if (e == null) e = Flashpoint.findByContent(this, z);
        String launch = e != null ? e.url : null;
        if (launch == null || launch.isEmpty()) {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements() && launch == null) {
                String n = en.nextElement().getName();
                String low = n.toLowerCase(Locale.ROOT);
                if (n.startsWith("content/") && (low.endsWith(".swf") || isDirector(low))) launch = "http://" + n.substring(8);
            }
        }
        // Shockwave launch commands may carry projector flags: "http://host/game.dcr" --forceTheExitLock 0
        String full = launch;
        if (launch != null) launch = Flashpoint.launchUrl(launch);
        directorLaunch = launch != null && isDirector(launch) && !launch.equals(full) ? full : null;
        Uri u = launch == null ? null : Uri.parse(launch);
        if (u == null || u.getHost() == null) {
            z.close();
            throw new IOException(getString(R.string.web_missing_index));
        }
        flashpoint = true;
        if (e != null) gameName = e.title;   // the zip is named by id; title for the pause menu and the save file name
        zip = z;
        root = "content/";
        host = u.getHost();
        String path = u.getPath() == null ? "/" : u.getPath();
        if (path.toLowerCase(Locale.ROOT).endsWith(".swf") || isDirector(path)) {
            pageName = FLASH;
            swfUrl = launch;
        } else {
            // the game starts on an HTML page that embeds the .swf: Ruffle replaces the <object>/<embed> there
            if (path.endsWith("/")) path += "index.html";
            pageName = path.substring(1);
        }
        Log.d(TAG, "flashpoint: " + id + " → " + launch);
        moduleSettings = Controls.readConfig(this, gameKey).patches;
        pack = GamePatch.load(this, id, moduleSettings);
        if (pack != null) pack.inputMode = input.mode;   // files with "inputs" follow the mode at opening
        patchBase = "content/" + host + path.substring(0, path.lastIndexOf('/') + 1);
        saveFile = Prefs.saveFile(this, gamePath, gameName, gameKey);
        resolveConfig(null);
        registerSaveTarget();
    }

    /** Distinguishes games that share an origin (Flashpoint games on the same host) when a save arrives late. */
    private static String saveToken(String gameKey) {
        return Integer.toHexString(gameKey.hashCode());
    }

    private void registerSaveTarget() {
        if (host != null && saveFile != null) saveTargets.put(host + "#" + saveToken(gameKey), new String[]{saveFile.getPath(), gameKey});
    }

    /**
     * Default keys for Flash games (almost all use arrows, space and mouse). A stays free for the cursor click.
     * The miniweb.json and the chosen profile override these.
     */
    private static final String[][] FLASH_KEYS = {{"DPAD_UP", "ArrowUp"}, {"DPAD_DOWN", "ArrowDown"},
            {"DPAD_LEFT", "ArrowLeft"}, {"DPAD_RIGHT", "ArrowRight"}, {"B", "Space"}, {"X", "Z"}, {"Y", "X"},
            {"START", "Enter"}, {"L1", "Shift"}, {"R1", "Control"}};

    /** Order: (Flash: default keys) → game miniweb.json → game settings in the app → profile. */
    private void resolveConfig(ZipFile z) {
        boolean gp = true;
        String orient = "";
        boolean flash = swfUrl != null || flashpoint;
        Boolean cur = null;
        Map<Integer, Integer> map = new HashMap<>();
        if (flash) {
            JSONObject t = new JSONObject();
            try { for (String[] pair : FLASH_KEYS) t.put(pair[0], pair[1]); } catch (Exception ignored) { }
            mergeKeyboard(map, t);
        }
        ZipEntry e = z != null ? z.getEntry(root + "miniweb.json") : null;
        if (e != null) {
            try (InputStream in = z.getInputStream(e)) {
                JSONObject o = new JSONObject(new String(readAll(in), StandardCharsets.UTF_8));
                gp = o.optBoolean("gamepad", true);
                orient = Controls.normalizeOrientation(Controls.optString(o, "orientation", "orientacao"));
                if (o.has("cursor")) cur = o.optBoolean("cursor");
                mergeKeyboard(map, o.has("keyboard") ? o.optJSONObject("keyboard") : o.optJSONObject("teclado"));
            } catch (Exception ex) {
                Log.w(TAG, "invalid miniweb.json", ex);
            }
        }
        Controls.GameConfig cj = Controls.readConfig(this, gameKey);
        if (cj.gamepad != null) gp = cj.gamepad;
        if (cj.cursor != null) cur = cj.cursor;
        cursorEnabled = cur != null ? cur : flash;
        if (pack != null && InputDevices.KEYBOARD.equals(input.mode)) cursorEnabled = false;   // the real mouse points
        if (cj.orientation != null) orient = cj.orientation;
        String profile = cj.profile != null ? cj.profile : Controls.defaultProfile(this);
        GamePatch pk = pack;
        // the pack's profile wins over the app default profile; a profile chosen for this game wins over the pack
        if (pk != null && cj.profile != null) mergeKeyboard(map, pk.json.optJSONObject("keyboard"));
        if (!profile.isEmpty()) mergeKeyboard(map, Controls.readProfile(this, profile));
        if (pk != null && cj.profile == null) mergeKeyboard(map, pk.json.optJSONObject("keyboard"));
        Map<Integer, Integer> turbo = new HashMap<>();
        if (pk != null) {
            JSONObject t = pk.json.optJSONObject("turbo");
            if (t != null) for (Iterator<String> it = t.keys(); it.hasNext(); ) {
                String b = it.next();
                int from = buttonCode(b), to = keyCodeFor(t.optString(b));
                if (from != KeyEvent.KEYCODE_UNKNOWN && to != KeyEvent.KEYCODE_UNKNOWN && !map.containsKey(from)) turbo.put(from, to);
            }
        }
        stickKeys = pk != null && pk.json.optBoolean("stickKeys");
        l2Cursor = pk != null && pk.json.optBoolean("l2Cursor");
        cursorHidden = pk != null && pk.json.optBoolean("cursorHidden");
        String space = null;
        for (String b : Controls.BUTTONS) {
            Integer k = map.get(buttonCode(b));
            if (k != null && k == KeyEvent.KEYCODE_SPACE) { space = Controls.buttonLabel(this, b); break; }
        }
        spaceLabel = space;
        Map<String, String> kb = new HashMap<>();
        for (String b : Controls.BUTTONS) {
            Integer k = map.get(buttonCode(b));
            if (k == null) continue;
            String name = KeyEvent.keyCodeToString(k);
            if (!kb.containsKey(name)) kb.put(name, b);
        }
        keyToButton = kb;
        ui.post(this::notifyKeymap);
        Log.d(TAG, "config: gamepad=" + gp + " orientation=" + orient + " profile=" + profile + " keys=" + map.size()
                + " flash=" + flash + " cursor=" + cursorEnabled);

        synchronized (keyboard) {
            keyboard.clear();
            keyboard.putAll(map);
            turboKeys.clear();
            turboKeys.putAll(turbo);
        }
        useGamepad = gp;
        final String o = orient;
        ui.post(() -> {
            if (o.equals("paisagem")) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            else if (o.equals("retrato")) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
            else setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        });
    }

    private static void mergeKeyboard(Map<Integer, Integer> map, JSONObject t) {
        if (t == null) return;
        Iterator<String> it = t.keys();
        while (it.hasNext()) {
            String button = it.next();
            int origin = buttonCode(button);
            int dest = keyCodeFor(t.optString(button));
            if (origin == KeyEvent.KEYCODE_UNKNOWN) continue;
            if (dest == KeyEvent.KEYCODE_UNKNOWN) map.remove(origin);
            else map.put(origin, dest);
        }
    }

    private static int buttonCode(String name) {
        String n = name.toUpperCase(Locale.ROOT);
        if (n.startsWith("DPAD_")) return KeyEvent.keyCodeFromString("KEYCODE_" + n);
        return KeyEvent.keyCodeFromString("KEYCODE_BUTTON_" + n);   // A, B, X, Y, L1, R1, START...
    }

    private static int keyCodeFor(String name) {
        String n = name.trim();
        switch (n) {
            case "": return KeyEvent.KEYCODE_UNKNOWN;
            case "ArrowUp": return KeyEvent.KEYCODE_DPAD_UP;
            case "ArrowDown": return KeyEvent.KEYCODE_DPAD_DOWN;
            case "ArrowLeft": return KeyEvent.KEYCODE_DPAD_LEFT;
            case "ArrowRight": return KeyEvent.KEYCODE_DPAD_RIGHT;
            case " ": case "Space": return KeyEvent.KEYCODE_SPACE;
            case "Enter": return KeyEvent.KEYCODE_ENTER;
            case "Escape": return KeyEvent.KEYCODE_ESCAPE;
            case "Shift": return KeyEvent.KEYCODE_SHIFT_LEFT;
            case "Control": return KeyEvent.KEYCODE_CTRL_LEFT;
            case "Alt": return KeyEvent.KEYCODE_ALT_LEFT;
            case "Tab": return KeyEvent.KEYCODE_TAB;
            case "Backspace": return KeyEvent.KEYCODE_DEL;
            default: return KeyEvent.keyCodeFromString("KEYCODE_" + n.toUpperCase(Locale.ROOT));
        }
    }

    private void loadPage() {
        cursorPressed = false;
        cx = cy = -1;
        cursor.setVisibility(View.GONE);
        gamepadConnected = anyGamepad();
        connectionNotified = false;
        exiting = false;
        notice.setVisibility(View.GONE);
        updatePad();
        web.clearHistory();
        // the boot page restores the save (if any) and then opens the game
        web.loadUrl((flashpoint ? "http://" : "https://") + host + BOOT);
        web.requestFocus();
    }

    private String pageUrl() {
        return "/" + Uri.encode(pageName, "/");
    }

    private static boolean anyGamepad() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null || d.isVirtual()) continue;
            int s = d.getSources();
            if ((s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                    || (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- WebView

    private void setupWebView() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(100);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        // the app has internet (only for "Add by URL"); the game stays offline
        s.setBlockNetworkLoads(true);
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        // the stick cursor is a mouse for the page: without this, mouse moves fade in the WebView's scroll bars
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.addJavascriptInterface(new Bridge(), "MiniWebPad");
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                String msg = m.message();
                if (msg != null && msg.startsWith("MWDBG ")) {   // debug log: keys that reached the page, page errors
                    DebugLog.log("PAGE", msg.substring(6));
                    return true;
                }
                Log.d(TAG, "js: " + msg + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    DebugLog.log("JSERR", msg + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
                }
                return true;
            }

            @Override
            public void onPermissionRequest(PermissionRequest r) {
                r.deny();
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return serve(r.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !(host != null && host.equals(r.getUrl().getHost()));
            }

            @Override
            public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail d) {
                // the page's process crashed or was killed: close the player instead of taking the whole app down
                String what = "WebView render process gone (" + (d.didCrash() ? "crashed" : "killed for memory") + ")";
                Log.w(TAG, what);
                DebugLog.writeCrash(what + " playing " + gameName, null);
                Toast.makeText(PlayerActivity.this, getString(R.string.game_crashed), Toast.LENGTH_LONG).show();
                finish();
                return true;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                DebugLog.log("APP", "page loaded " + url);
                if (url != null && url.endsWith(BOOT)) return;
                gameRunning = true;
                pad.setGame(pack != null ? pack.json.optJSONObject("touchPad") : null, pack != null ? pack.id : null);   // the game's own layout
                updatePad();
                if (!inputAnnounced) announceInput();
                notifyInputMode();
                startPlayTimer();
                connectionNotified = false;
                ui.removeCallbacks(takeScreenshot);
                if (gameKey != null && !Library.screenshotFile(PlayerActivity.this, gameKey).isFile()) {
                    ui.postDelayed(takeScreenshot, 8000);
                }
                if (gamepadConnected) notifyGamepadConnected();
            }
        });
    }

    private static WebResourceResponse response(String type, int status, String reason, Map<String, String> headers, InputStream in) {
        String cs = type.startsWith("text/") || type.endsWith("javascript") || type.endsWith("json") ? "utf-8" : null;
        return new WebResourceResponse(type, cs, status, reason, headers, in);
    }

    private WebResourceResponse serve(Uri url) {
        if (flashpoint) return serveFlashpoint(url);
        ZipFile z = zip;
        File folder = swfDir;
        String h = host;
        if ((z == null && folder == null) || h == null || !h.equals(url.getHost())) return null;   // other addresses load normally
        Map<String, String> headers = new HashMap<>();
        headers.put("Access-Control-Allow-Origin", "*");
        headers.put("Cache-Control", "no-store");
        // origin isolation: enables SharedArrayBuffer (Godot 4, Emscripten with threads)
        headers.put("Cross-Origin-Opener-Policy", "same-origin");
        headers.put("Cross-Origin-Embedder-Policy", "require-corp");
        headers.put("Cross-Origin-Resource-Policy", "same-origin");
        String path = url.getPath();
        if (BOOT.equals(path)) {
            String html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>miniWEB</title></head>"
                    + "<body style=\"background:#000\"><script>" + JS_BOOT + "</script></body></html>";
            return response("text/html", 200, "OK", headers, new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
        }
        if (path != null && path.startsWith(RUFFLE)) return serveRuffle(path.substring(RUFFLE.length()), headers);
        if (path != null && path.startsWith(DIRPLAYER)) return serveDirPlayer(path.substring(DIRPLAYER.length()), headers);
        if (path == null || path.isEmpty() || path.equals("/")) path = "/" + pageName;
        if (swfUrl != null && path.equals("/" + FLASH)) {
            byte[] html = inject(moviePage()).getBytes(StandardCharsets.UTF_8);
            return response("text/html", 200, "OK", headers, new ByteArrayInputStream(html));
        }
        if (path.endsWith("/")) path += "index.html";
        if (z == null) return serveFromFolder(folder, path.substring(1), headers);
        String name = root + path.substring(1);
        try {
            ZipEntry e = z.getEntry(name);
            String compression = null;
            String typeName = name;
            String down = name.toLowerCase(Locale.ROOT);
            if (e != null && !e.isDirectory() && (down.endsWith(".gz") || down.endsWith(".br"))) {
                compression = down.substring(down.length() - 2);
                typeName = name.substring(0, name.length() - 3);
            } else if (e == null) {
                // x.js was requested but the zip only has x.js.gz / x.js.br
                ZipEntry gz = z.getEntry(name + ".gz");
                ZipEntry br = gz == null ? z.getEntry(name + ".br") : null;
                if (gz != null) { e = gz; compression = "gz"; }
                else if (br != null) { e = br; compression = "br"; }
            }
            if (e == null || e.isDirectory()) {
                return response("text/plain", 404, "Not Found", headers, new ByteArrayInputStream(new byte[0]));
            }
            InputStream in = z.getInputStream(e);
            if ("gz".equals(compression)) in = new GZIPInputStream(in, 1 << 16);
            else if ("br".equals(compression)) in = new BrotliInputStream(in);
            String type = mimeType(typeName);
            if (type.equals("text/html")) {
                byte[] html = readAll(in);
                byte[] renamed = inject(new String(html, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
                return response(type, 200, "OK", headers, new ByteArrayInputStream(renamed));
            }
            return response(type, 200, "OK", headers, in);
        } catch (IOException ex) {
            Log.w(TAG, "failed reading " + name, ex);
            return response("text/plain", 500, "Error", headers, new ByteArrayInputStream(new byte[0]));
        }
    }

    /**
     * Flashpoint game: any host with files under content/&lt;host&gt;/ in the zip is answered from there; the app pages
     * (boot, Flash page, Ruffle) live on the main host. Everything else gets 404 (games stay offline).
     */
    private WebResourceResponse serveFlashpoint(Uri url) {
        ZipFile z = zip;
        String main = host;
        String h = url.getHost();
        if (z == null || main == null || h == null) return null;
        Map<String, String> headers = new HashMap<>();
        headers.put("Access-Control-Allow-Origin", "*");
        headers.put("Cache-Control", "no-store");
        headers.put("Cross-Origin-Resource-Policy", "cross-origin");
        String path = url.getPath();
        if (path == null || path.isEmpty()) path = "/";
        if (main.equals(h)) {
            if (BOOT.equals(path)) {
                String html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>miniWEB</title></head>"
                        + "<body style=\"background:#000\"><script>" + JS_BOOT + "</script></body></html>";
                return response("text/html", 200, "OK", headers, new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
            }
            if (path.startsWith(RUFFLE)) return serveRuffle(path.substring(RUFFLE.length()), headers);
            if (path.startsWith(DIRPLAYER)) return serveDirPlayer(path.substring(DIRPLAYER.length()), headers);
            if (swfUrl != null && path.equals("/" + FLASH)) {
                byte[] html = inject(patchPage(moviePage())).getBytes(StandardCharsets.UTF_8);
                return response("text/html", 200, "OK", headers, new ByteArrayInputStream(html));
            }
        }
        if (path.endsWith("/")) path += "index.html";
        ZipEntry e = z.getEntry("content/" + h + path);
        if (e == null && url.getEncodedPath() != null) e = z.getEntry("content/" + h + url.getEncodedPath());
        if (e == null) e = z.getEntry("content/" + h.toLowerCase(Locale.ROOT) + path);
        if (e == null || e.isDirectory()) {
            // not in the zip: the Flashpoint game server takes these from the online Legacy archive; so do we (once,
            // then the file is added to the game file and it plays offline)
            String encoded = url.getEncodedPath() == null || url.getEncodedPath().isEmpty() ? "/" : url.getEncodedPath();
            if (encoded.endsWith("/")) encoded += "index.html";
            File extra = fpId == null || path.equals("/favicon.ico") ? null : Flashpoint.legacyFile(this, fpId, h, path, encoded);
            if (extra == null) {
                Log.d(TAG, "flashpoint: not found " + h + path);
                return response("text/plain", 404, "Not Found", headers, new ByteArrayInputStream(new byte[0]));
            }
            try {
                String type = path.toLowerCase(Locale.ROOT).endsWith(".swf") ? "application/x-shockwave-flash" : mimeType(path);
                return response(type, 200, "OK", headers, new java.io.FileInputStream(extra));
            } catch (IOException ex) {
                return response("text/plain", 500, "Error", headers, new ByteArrayInputStream(new byte[0]));
            }
        }
        try {
            GamePatch pk = pack;
            String base = patchBase;
            final ZipEntry fe = e;
            byte[] b = null;
            if (pk != null && base != null && e.getName().startsWith(base))
                b = pk.serve(e.getName().substring(base.length()), () -> readAll(z.getInputStream(fe)), spaceLabel, this::keyButtonLabel);
            if (b == null) b = moduleServe(e.getName(), () -> readAll(z.getInputStream(fe)));
            {
                if (b != null) {
                    String t = path.toLowerCase(Locale.ROOT).endsWith(".swf") ? "application/x-shockwave-flash" : mimeType(e.getName());
                    return response(t, 200, "OK", headers, new ByteArrayInputStream(b));
                }
            }
            InputStream in = z.getInputStream(e);
            String type = mimeType(e.getName());
            if (type.equals("text/html")) {
                String html = inject(new String(readAll(in), StandardCharsets.UTF_8));
                Matcher m = HEAD.matcher(html);   // the polyfill goes first, so its pause wins over the generic one
                html = m.find() ? html.substring(0, m.end()) + RUFFLE_POLYFILL + html.substring(m.end()) : RUFFLE_POLYFILL + html;
                return response(type, 200, "OK", headers, new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
            }
            if (path.toLowerCase(Locale.ROOT).endsWith(".swf")) type = "application/x-shockwave-flash";
            return response(type, 200, "OK", headers, in);
        } catch (IOException ex) {
            Log.w(TAG, "failed reading " + e.getName(), ex);
            return response("text/plain", 500, "Error", headers, new ByteArrayInputStream(new byte[0]));
        }
    }

    /**
     * For Flashpoint games that start on an HTML page: Ruffle replaces the page's Flash &lt;object&gt;/&lt;embed&gt;, and the
     * pause menu uses Ruffle's own pause (holding frames with live WebGL freezes the app drawing).
     */
    private static final String RUFFLE_POLYFILL = "<script>window.RufflePlayer=window.RufflePlayer||{};"
            + "window.RufflePlayer.config={publicPath:'" + RUFFLE + "',polyfills:true,autoplay:'on',unmuteOverlay:'hidden',"
            + "splashScreen:false,letterbox:'on',contextMenu:'off',showSwfDownload:false,warnOnUnsupportedContent:false,"
            + "openUrlMode:'deny',allowFullscreen:false,logLevel:'warn',quality:'high'};"
            + "function __mwRuffle(m){document.querySelectorAll('ruffle-object,ruffle-embed,ruffle-player').forEach(function(p){"
            + "try{var r=p.ruffle?p.ruffle():p;if(r[m])r[m]();else if(p[m])p[m]();}catch(e){}});}"
            + "window.__miniwebPause=function(){__mwRuffle('pause');};window.__miniwebResume=function(){__mwRuffle('play');};"
            // a page with a single Flash movie (a game page): the movie fills the screen (Ruffle keeps the aspect ratio)
            + "function __mwFit(){var l=document.querySelectorAll('ruffle-object,ruffle-embed');if(l.length!=1)return;"
            + "l[0].style.cssText+=';position:fixed!important;left:0!important;top:0!important;width:100vw!important;"
            + "height:100vh!important;z-index:2147483647;background:#000';document.documentElement.style.background='#000';}"
            + "[300,1000,2500].forEach(function(t){setTimeout(__mwFit,t);});"
            + "</script><script src=\"" + RUFFLE + "savestate.js\"></script><script src=\"" + RUFFLE + "ruffle.js\"></script>";

    /** Ruffle files (assets/ruffle in the APK). */
    private WebResourceResponse serveRuffle(String asset, Map<String, String> headers) {
        if (!asset.matches("[A-Za-z0-9._-]+")) return response("text/plain", 404, "Not Found", headers, new ByteArrayInputStream(new byte[0]));
        try {
            // state files of this game (savestate.js loads them)
            if (asset.matches("state[1-9]")) {
                File st = stateFile(asset.charAt(5) - '0');
                if (st == null || !st.exists()) return response("text/plain", 404, "Not Found", headers, new ByteArrayInputStream(new byte[0]));
                return response("application/octet-stream", 200, "OK", headers, new java.io.FileInputStream(st));
            }
            // savestate.js is ours (assets/miniweb), served next to Ruffle
            String file = asset.equals("savestate.js") ? "miniweb/savestate.js" : "ruffle/" + asset;
            return response(mimeType(asset), 200, "OK", headers, getAssets().open(file));
        } catch (IOException e) {
            Log.w(TAG, "ruffle: missing " + asset);
            return response("text/plain", 404, "Not Found", headers, new ByteArrayInputStream(new byte[0]));
        }
    }

    /** DirPlayer files (assets/dirplayer in the APK). */
    private WebResourceResponse serveDirPlayer(String asset, Map<String, String> headers) {
        if (!asset.matches("[A-Za-z0-9._-]+")) return response("text/plain", 404, "Not Found", headers, new ByteArrayInputStream(new byte[0]));
        try {
            return response(mimeType(asset), 200, "OK", headers, getAssets().open("dirplayer/" + asset));
        } catch (IOException e) {
            Log.w(TAG, "dirplayer: missing " + asset);
            return response("text/plain", 404, "Not Found", headers, new ByteArrayInputStream(new byte[0]));
        }
    }

    /** Shockwave (Director) movie: .dcr (compressed), .dir (editable), .dxr (protected). */
    static boolean isDirector(String path) {
        if (path == null) return false;
        String p = path.toLowerCase(Locale.ROOT);
        int q = p.indexOf('?');
        if (q >= 0) p = p.substring(0, q);
        return p.endsWith(".dcr") || p.endsWith(".dir") || p.endsWith(".dxr");
    }

    /** The generated page of a movie game: Ruffle for a .swf, DirPlayer for a Director movie. */
    private String moviePage() {
        String m = swfUrl;
        return isDirector(m) ? directorPage(m, directorLaunch) : flashPage(m);
    }

    /**
     * Page that opens a Director movie in DirPlayer (the polyfill replaces the &lt;embed&gt;). DirPlayer never scales
     * its stage, so the page scales itself: the viewport width becomes the width that fits the whole stage on the
     * screen, and the WebView zooms the page (pointer coordinates stay right, unlike a CSS transform).
     * Pause: the VM steps with setTimeout and paints with requestAnimationFrame; both are held while paused.
     */
    private static String directorPage(String movie, String launch) {
        String att = movie.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;");
        String la = launch == null ? "" : " data-launch-command=\"" + launch.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;") + "\"";
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">"
                + "<meta id=\"mwvp\" name=\"viewport\" content=\"width=device-width,initial-scale=1,user-scalable=no\">"
                + "<title>miniWEB</title><style>html,body{margin:0;width:100%;height:100%;background:#000;overflow:hidden;touch-action:none}"
                // the polyfill only creates the canvas once its container has a size
                + "[data-dirplayer-mount]{display:block;width:100vw;height:100vh}[data-dirplayer-mount]>div{width:100%;height:100%}"
                + "canvas{outline:none}</style><script>(function(){var held=false,q=[];"
                + "var st=window.setTimeout.bind(window);window.setTimeout=function(h,d){if(typeof h!=='function')return st.apply(window,arguments);"
                + "var a=Array.prototype.slice.call(arguments,2);return st(function(){if(held)q.push(function(){h.apply(window,a);});else h.apply(window,a);},d);};"
                + "var p=window.__miniwebPause,r=window.__miniwebResume;"
                + "window.__miniwebPause=function(){held=true;if(p)p();};"
                + "window.__miniwebResume=function(){held=false;if(r)r();var f=q;q=[];f.forEach(function(c){try{c();}catch(e){}});};})();</script>"
                + "</head><body><embed type=\"application/x-director\" src=\"" + att + "\"" + la + " width=\"100%\" height=\"100%\">"
                + "<script src=\"" + DIRPLAYER + "dirplayer-polyfill.js\" data-disable-flash></script><script>(function(){"
                + "var W=0,H=0;function fit(){var s=document.getElementById('stage_canvas_container');if(!s)return;"
                + "var w=parseFloat(s.style.width)||s.offsetWidth,h=parseFloat(s.style.height)||s.offsetHeight;if(!w||!h)return;"
                + "var sw=screen.width,sh=screen.height,iw=window.innerWidth,ih=window.innerHeight;var asp=(iw&&ih)?iw/ih:sw/sh;"
                + "var vw=Math.ceil(Math.max(w,h*asp));if(vw===W&&h===H)return;W=vw;H=h;"
                + "document.getElementById('mwvp').setAttribute('content','width='+vw+',user-scalable=no');}"
                + "function focus(){var c=document.querySelector('[data-dirplayer-mount] [tabindex]');if(c&&document.activeElement!==c)c.focus();}"
                + "setInterval(function(){fit();focus();},500);window.addEventListener('resize',function(){W=0;fit();});"
                + "document.addEventListener('pointerdown',function(){setTimeout(focus,0);},true);})();</script></body></html>";
    }

    /** Loose Flash game: the .swf and the files next to it (games that load other .swf, .xml, sounds). */
    private WebResourceResponse serveFromFolder(File folder, String rel, Map<String, String> headers) {
        try {
            File f = new File(folder, rel);
            String base = folder.getCanonicalPath() + File.separator;
            if (!f.getCanonicalPath().startsWith(base) || !f.isFile()) {
                Log.d(TAG, "flash: not found " + rel);
                return response("text/plain", 404, "Not Found", headers, new ByteArrayInputStream(new byte[0]));
            }
            return response(mimeType(f.getName()), 200, "OK", headers, new FileInputStream(f));
        } catch (IOException e) {
            return response("text/plain", 500, "Error", headers, new ByteArrayInputStream(new byte[0]));
        }
    }

    /**
     * Flash page of a game with a patch pack: the pack script (screen fitting, menu navigation, cheats) runs before
     * the movie, and Ruffle lets the movie call it (ExternalInterface).
     */
    private String patchPage(String html) {
        GamePatch pk = pack;
        String js = pk != null ? pk.script() : null;
        if (js == null) return html;
        html = html.replace("logLevel:'warn',", "logLevel:'warn',allowScriptAccess:true,");
        String tag = "<script>window.__mwPatchOpts=" + pk.optionsJson() + ";</script><script>" + js.replace("</", "<\\/") + "</script>";
        int k = html.indexOf("</head>");
        return k < 0 ? tag + html : html.substring(0, k) + tag + html.substring(k);
    }

    /** Page that opens the .swf in Ruffle, filling the screen. */
    private static String flashPage(String swf) {
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,user-scalable=no\">"
                + "<title>miniWEB</title><style>html,body{margin:0;width:100%;height:100%;background:#000;overflow:hidden}"
                + "ruffle-player,ruffle-object{display:block;width:100vw;height:100vh}</style>"
                + "<script>window.RufflePlayer=window.RufflePlayer||{};window.RufflePlayer.config={"
                + "publicPath:'" + RUFFLE + "',autoplay:'on',unmuteOverlay:'hidden',splashScreen:false,"
                + "letterbox:'on',contextMenu:'off',showSwfDownload:false,warnOnUnsupportedContent:false,"
                + "openUrlMode:'deny',allowFullscreen:false,polyfills:false,backgroundColor:'#000000',logLevel:'warn',"
                // Ruffle drops to low quality on phones; gaming handhelds can handle high
                + "quality:'high'};</script>"
                + "<script src=\"" + RUFFLE + "savestate.js\"></script>"
                + "<script src=\"" + RUFFLE + "ruffle.js\"></script></head><body><script>"
                + "(function(){var p=window.RufflePlayer.newest().createPlayer();document.body.appendChild(p);"
                // no "hardware acceleration" notice (shown with software GPU, and it links outside)
                + "try{var st=document.createElement('style');st.textContent='#hardware-acceleration-modal{display:none!important}';"
                + "p.shadowRoot.appendChild(st);}catch(e){}"
                // no Ruffle virtual keyboard: the cursor click (synthetic touch) opened the Android keyboard, which
                // then took Back and the D-pad from the game
                + "try{var vk=p.shadowRoot.getElementById('virtual-keyboard');if(vk){vk.setAttribute('inputmode','none');"
                + "vk.focus=function(){};vk.addEventListener('focus',function(){vk.blur();p.focus();});}}catch(e){}"
                + "var r=p.ruffle?p.ruffle():p;"
                // Ruffle's own pause (stops audio and frames internally); holding requestAnimationFrame with
                // live WebGL freezes the app drawing
                + "function ch(m){try{if(r[m])r[m]();else if(p[m])p[m]();}catch(e){console.log('miniweb: '+m+' '+e);}}"
                + "window.__miniwebPause=function(){ch('pause');};window.__miniwebResume=function(){ch('play');};"
                // base: relative addresses the movie loads (config.xml, other .swf) resolve against the .swf folder, as in
                // the standalone Flash Player, not against this page in /__miniweb/
                + "Promise.resolve(r.load({url:'" + swf + "',base:'" + swf.substring(0, swf.lastIndexOf('/') + 1) + "'})).then(function(){p.focus();})"
                + ".catch(function(e){console.log('miniweb: ruffle '+e);});"
                + "document.addEventListener('pointerdown',function(){p.focus();},true);})();"
                + "</script></body></html>";
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream src = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[1 << 15];
            int n;
            while ((n = src.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static final Map<String, String> MIME = new HashMap<>();
    static {
        String[][] t = {
                {"html", "text/html"}, {"htm", "text/html"}, {"js", "application/javascript"},
                {"mjs", "application/javascript"}, {"css", "text/css"}, {"json", "application/json"},
                {"wasm", "application/wasm"}, {"dcr", "application/x-director"}, {"dir", "application/x-director"}, {"dxr", "application/x-director"}, {"png", "image/png"}, {"jpg", "image/jpeg"},
                {"jpeg", "image/jpeg"}, {"gif", "image/gif"}, {"webp", "image/webp"},
                {"svg", "image/svg+xml"}, {"ico", "image/x-icon"}, {"ogg", "audio/ogg"},
                {"oga", "audio/ogg"}, {"mp3", "audio/mpeg"}, {"wav", "audio/wav"}, {"m4a", "audio/mp4"},
                {"aac", "audio/aac"}, {"flac", "audio/flac"}, {"mp4", "video/mp4"}, {"webm", "video/webm"},
                {"ttf", "font/ttf"}, {"otf", "font/otf"}, {"woff", "font/woff"}, {"woff2", "font/woff2"},
                {"txt", "text/plain"}, {"xml", "application/xml"}, {"fnt", "text/plain"},
                {"atlas", "text/plain"}, {"pck", "application/octet-stream"},
                {"data", "application/octet-stream"}, {"bin", "application/octet-stream"},
                {"unityweb", "application/octet-stream"},
        };
        for (String[] p : t) MIME.put(p[0], p[1]);
    }

    private static String mimeType(String name) {
        int k = name.lastIndexOf('.');
        String ext = k >= 0 ? name.substring(k + 1).toLowerCase(Locale.ROOT) : "";
        String m = MIME.get(ext);
        return m != null ? m : "application/octet-stream";
    }

    private static final Pattern HEAD = Pattern.compile("<head[^>]*>", Pattern.CASE_INSENSITIVE);

    private String inject(String html) {
        String k = gameKey;
        String tag = "<script>window.__mwId='" + (k != null ? saveToken(k) : "") + "';" + JS_COMMON + SHIM + JS_PAUSE + JS_EXPORT + (DebugLog.on() ? JS_DEBUG : "") + "</script>";
        Matcher m = HEAD.matcher(html);
        if (m.find()) return html.substring(0, m.end()) + tag + html.substring(m.end());
        return tag + html;
    }

    /** Replaces navigator.getGamepads with a gamepad fed by the app (handheld buttons). */
    /**
     * Real pause for the menu: suspends every AudioContext (WebAudio, used by almost every engine),
     * pauses &lt;audio&gt;/&lt;video&gt; (including those created with new Audio()) and holds requestAnimationFrame,
     * which drives the loop of most games. On resume, everything continues where it stopped.
     */
    private static final String JS_PAUSE =
            "(function(){if(window.__miniwebPause)return;var ctxs=[],media=new Set(),stopped=false,queue=[];"
            + "['AudioContext','webkitAudioContext'].forEach(function(n){var O=window[n];if(!O)return;"
            + "var W=function(a,b){var c=arguments.length?new O(a,b):new O();ctxs.push(c);"
            + "if(stopped&&c.suspend)c.suspend();return c;};W.prototype=O.prototype;"
            + "try{Object.setPrototypeOf(W,O);}catch(e){}window[n]=W;});"
            + "if(window.HTMLMediaElement){var play=HTMLMediaElement.prototype.play;"
            + "HTMLMediaElement.prototype.play=function(){media.add(this);if(stopped){this.__mw=1;return Promise.resolve();}"
            + "return play.apply(this,arguments);};}"
            + "var raf=window.requestAnimationFrame&&window.requestAnimationFrame.bind(window);"
            + "if(raf)window.requestAnimationFrame=function(cb){return raf(function(t){if(stopped)queue.push(cb);else cb(t);});};"
            + "window.__miniwebPause=function(){if(stopped)return;stopped=true;"
            + "ctxs.forEach(function(c){if(c.state==='running'){c.__mw=1;c.suspend();}});"
            + "document.querySelectorAll('audio,video').forEach(function(m){media.add(m);});"
            + "media.forEach(function(m){if(!m.paused){m.__mw=1;m.pause();}});};"
            + "window.__miniwebResume=function(){if(!stopped)return;stopped=false;"
            + "ctxs.forEach(function(c){if(c.__mw){c.__mw=0;c.resume();}});"
            + "media.forEach(function(m){if(m.__mw){m.__mw=0;var p=m.play();if(p&&p.catch)p.catch(function(){});}});"
            + "var f=queue;queue=[];f.forEach(function(cb){raf(cb);});};})();";

    /** Debug log: keys that reach the page (capture phase, before the game) and page errors. */
    private static final String JS_DEBUG = "(function(){if(window.__mwdbg)return;window.__mwdbg=1;"
            + "['keydown','keyup'].forEach(function(t){window.addEventListener(t,function(e){console.log('MWDBG '+t+' '+e.key+' code='+e.code"
            + "+(e.repeat?' repeat':'')+' t='+Math.round(performance.now())+' @'+location.host);},true);});"
            + "window.addEventListener('blur',function(){console.log('MWDBG window blur');});"
            + "window.addEventListener('error',function(e){console.log('MWDBG error '+e.message+' '+(e.filename||'')+':'+(e.lineno||''));});"
            + "window.addEventListener('unhandledrejection',function(e){console.log('MWDBG unhandled rejection '+(e.reason&&e.reason.message||e.reason));});})();";

    private static final String SHIM =
            "(function(){if(window.__miniweb)return;window.__miniweb=1;var N=window.MiniWebPad;if(!N)return;"
            + "var orig=navigator.getGamepads?navigator.getGamepads.bind(navigator):null;"
            + "var bt=[];for(var i=0;i<17;i++)bt.push({pressed:false,touched:false,value:0});"
            + "var pad={id:'Xbox 360 Controller (miniWEB STANDARD GAMEPAD Vendor: 045e Product: 028e)',index:0,"
            + "connected:true,mapping:'standard',timestamp:0,axes:[0,0,0,0],buttons:bt,vibrationActuator:null,hapticActuators:[]};"
            + "function upd(){var s=String(N.state()).split('|'),b=s[0].split(','),a=s[1].split(',');"
            + "for(var i=0;i<17;i++){var v=+b[i]||0;bt[i].value=v;bt[i].pressed=v>0.5;bt[i].touched=v>0;}"
            + "for(var j=0;j<4;j++)pad.axes[j]=+a[j]||0;pad.timestamp=performance.now();}"
            + "function gp(){if(!N.connected())return orig?orig():[null,null,null,null];upd();return [pad,null,null,null];}"
            + "try{Object.defineProperty(navigator,'getGamepads',{value:gp,configurable:true,writable:true});}catch(e){navigator.getGamepads=gp;}"
            + "window.__miniwebConnect=function(){if(!N.connected())return;upd();var ev=new Event('gamepadconnected');"
            + "try{Object.defineProperty(ev,'gamepad',{value:pad});}catch(e){}window.dispatchEvent(ev);};})();";

    /**
     * JSON encoding of IndexedDB values (structured clone): ArrayBuffer, TypedArray,
     * DataView, Date, undefined, NaN/Infinity and objects that already have the __mw key.
     */
    private static final String JS_COMMON =
            "window.__mwEnc=window.__mwEnc||(function(){"
            + "function b64(u){var s='',C=0x8000;for(var i=0;i<u.length;i+=C)s+=String.fromCharCode.apply(null,u.subarray(i,i+C));return btoa(s);}"
            + "function unb64(s){var t=atob(s),u=new Uint8Array(t.length);for(var i=0;i<t.length;i++)u[i]=t.charCodeAt(i);return u;}"
            + "function enc(v){if(v===undefined)return {__mw:'u'};if(v===null)return null;var t=typeof v;"
            + "if(t==='number'){return isFinite(v)?v:{__mw:'n',v:String(v)};}if(t!=='object')return v;"
            + "if(v instanceof Date)return {__mw:'d',v:v.getTime()};"
            + "if(v instanceof ArrayBuffer)return {__mw:'ab',d:b64(new Uint8Array(v))};"
            + "if(v instanceof DataView)return {__mw:'dv',d:b64(new Uint8Array(v.buffer,v.byteOffset,v.byteLength))};"
            + "if(ArrayBuffer.isView(v))return {__mw:'ta',t:v.constructor.name,d:b64(new Uint8Array(v.buffer,v.byteOffset,v.byteLength))};"
            + "if(Array.isArray(v))return v.map(enc);"
            + "if(typeof Blob!=='undefined'&&v instanceof Blob)return {__mw:'u'};"
            + "var o={};for(var k in v)if(Object.prototype.hasOwnProperty.call(v,k))o[k]=enc(v[k]);"
            + "return ('__mw' in o)?{__mw:'obj',v:o}:o;}"
            + "function dec(v){if(v===null||typeof v!=='object')return v;if(Array.isArray(v))return v.map(dec);"
            + "var m=v.__mw;if(m==='u')return undefined;if(m==='n')return Number(v.v);if(m==='d')return new Date(v.v);"
            + "if(m==='ab')return unb64(v.d).buffer;if(m==='dv')return new DataView(unb64(v.d).buffer);"
            + "if(m==='ta'){var u=unb64(v.d),C=window[v.t]||Uint8Array;return new C(u.buffer,0,u.byteLength/(C.BYTES_PER_ELEMENT||1));}"
            + "var src=m==='obj'?v.v:v,o={};for(var k in src)o[k]=dec(src[k]);return o;}"
            + "function req(r){return new Promise(function(ok,err){r.onsuccess=function(){ok(r.result)};r.onerror=function(){err(r.error)};});}"
            + "function dbNames(){return indexedDB.databases?indexedDB.databases().then(function(l){return l.map(function(d){return d.name}).filter(Boolean)}):Promise.resolve([]);}"
            + "return {enc:enc,dec:dec,req:req,dbNames:dbNames};})();";

    /** Exports localStorage + IndexedDB and hands it to the app (MiniWebPad.writeSave). */
    private static final String JS_EXPORT =
            "window.__miniwebExport=window.__miniwebExport||function(){var N=window.MiniWebPad,E=window.__mwEnc;if(!N)return;"
            + "function dump(dbName){return new Promise(function(ok,err){var r=indexedDB.open(dbName);"
            + "r.onupgradeneeded=function(){r.transaction.abort();};r.onerror=function(){err(r.error)};"
            + "r.onsuccess=function(){var db=r.result,out={name:dbName,version:db.version,stores:[]};"
            + "var ns=[].slice.call(db.objectStoreNames).sort();if(!ns.length){db.close();return ok(out);}"
            + "var tx=db.transaction(ns,'readonly');ns.forEach(function(n){var os=tx.objectStore(n);"
            + "var st={name:n,keyPath:os.keyPath,autoIncrement:os.autoIncrement,indexes:[],recs:[]};"
            + "[].slice.call(os.indexNames).sort().forEach(function(i){var ix=os.index(i);"
            + "st.indexes.push({name:i,keyPath:ix.keyPath,unique:ix.unique,multiEntry:ix.multiEntry});});"
            + "out.stores.push(st);var c=os.openCursor();c.onsuccess=function(){var k=c.result;"
            + "if(k){st.recs.push({k:E.enc(k.primaryKey),v:E.enc(k.value)});k.continue();}};});"
            + "tx.oncomplete=function(){db.close();ok(out)};tx.onerror=function(){db.close();err(tx.error)};};});}"
            + "var ls={};try{Object.keys(localStorage).sort().forEach(function(k){ls[k]=localStorage.getItem(k);});}catch(e){}"
            + "E.dbNames().then(function(l){l.sort();return Promise.all(l.map(function(n){return dump(n).catch(function(e){console.log('miniweb: idb '+n+' '+e);return null;});}));})"
            + ".then(function(dbs){dbs=dbs.filter(Boolean);"
            + "var realKeys=Object.keys(ls).filter(function(k){return !/^GDJS-internal-player-uuid$/.test(k);});"
            + "if(!realKeys.length&&!dbs.length){N.writeSave(location.host+'#'+window.__mwId,'');return;}"
            + "N.writeSave(location.host+'#'+window.__mwId,JSON.stringify({miniweb:1,ls:ls,idb:dbs}));})"
            + ".catch(function(e){console.log('miniweb: export '+e);N.writeSave(location.host+'#'+window.__mwId,'');});};";

    /** Boot page: clears (if requested), restores the save from the file (if newer) and opens the game. */
    private static final String JS_BOOT = JS_COMMON
            + "(function(){var N=window.MiniWebPad,E=window.__mwEnc;"
            + "function go(){location.replace(N.page());}"
            + "function deleteDb(n){return new Promise(function(ok){var r=indexedDB.deleteDatabase(n);r.onsuccess=r.onerror=r.onblocked=function(){ok()};});}"
            + "function clearAll(){try{localStorage.clear();}catch(e){}return E.dbNames().then(function(l){return Promise.all(l.map(deleteDb));});}"
            + "function createDb(d){return new Promise(function(ok,err){var r=indexedDB.open(d.name,d.version||1);"
            + "r.onupgradeneeded=function(){var db=r.result;d.stores.forEach(function(s){"
            + "var os=db.createObjectStore(s.name,s.keyPath===null?{autoIncrement:!!s.autoIncrement}:{keyPath:s.keyPath,autoIncrement:!!s.autoIncrement});"
            + "s.indexes.forEach(function(i){os.createIndex(i.name,i.keyPath,{unique:i.unique,multiEntry:i.multiEntry});});});};"
            + "r.onerror=function(){err(r.error)};r.onsuccess=function(){var db=r.result;var ns=d.stores.map(function(s){return s.name});"
            + "if(!ns.length){db.close();return ok();}var tx=db.transaction(ns,'readwrite');"
            + "d.stores.forEach(function(s){var os=tx.objectStore(s.name);s.recs.forEach(function(x){"
            + "if(s.keyPath===null)os.put(E.dec(x.v),E.dec(x.k));else os.put(E.dec(x.v));});});"
            + "tx.oncomplete=function(){db.close();ok()};tx.onerror=function(){db.close();err(tx.error)};};});}"
            + "var p=Promise.resolve();"
            + "try{if(N.clearFirst())p=p.then(clearAll);"
            // the WebView can lose storage this device already saved (app killed before Chromium wrote it to disk):
            // when the file has keys the page storage lacks, the file is restored even if this device wrote it
            + "var s=N.readSave();if(!s){var c=N.saveCopy();if(c){try{var oc=JSON.parse(c);"
            + "if(Object.keys(oc.ls||{}).some(function(k){return localStorage.getItem(k)===null;})){s=c;console.log('miniweb: page storage lost, restoring the save file');}}catch(e){}}}"
            + "if(s){var o=JSON.parse(s);p=p.then(clearAll).then(function(){"
            + "Object.keys(o.ls||{}).forEach(function(k){localStorage.setItem(k,o.ls[k]);});"
            + "return Promise.all((o.idb||[]).map(createDb));}).then(function(){N.restored();});}}"
            + "catch(e){console.log('miniweb: boot '+e);}"
            + "p.catch(function(e){console.log('miniweb: restore '+e);}).then(go);})();";

    // ---------------------------------------------------------------- screenshot (automatic cover)

    private final Runnable takeScreenshot = this::takeScreenshot;

    private void takeScreenshot() {
        if (Build.VERSION.SDK_INT < 26 || !gameRunning || exiting || !hasWindowFocus() || paused) return;
        boolean hasCursor = cursor.getVisibility() == View.VISIBLE, hasPad = pad.getVisibility() == View.VISIBLE;
        if (hasCursor || hasPad) {
            // the cursor and the on-screen gamepad must not show up on the cover: hide them for a moment
            if (hasCursor) cursor.setVisibility(View.GONE);
            if (hasPad) pad.setVisibility(View.INVISIBLE);
            ui.postDelayed(() -> {
                captureScreen();
                ui.postDelayed(() -> {
                    if (hasCursor) showCursor();
                    updatePad();
                }, 100);
            }, 80);
            return;
        }
        captureScreen();
    }

    private void captureScreen() {
        final String name = gameKey;
        View d = getWindow().getDecorView();
        if (d.getWidth() == 0 || d.getHeight() == 0) return;
        final android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(d.getWidth(), d.getHeight(),
                android.graphics.Bitmap.Config.ARGB_8888);
        try {
            android.view.PixelCopy.request(getWindow(), bm, r -> {
                if (r != android.view.PixelCopy.SUCCESS) {
                    Log.d(TAG, "screenshot: failed (" + r + ")");
                    return;
                }
                new Thread(() -> storeScreenshot(bm, Library.screenshotFile(this, name), 640, true)).start();
            }, ui);
        } catch (Exception e) {
            Log.w(TAG, "screenshot: error", e);
        }
    }

    /** Crops black borders (letterboxed game) and writes; with {@code requireDetail}, rejects a flat image. */
    private boolean storeScreenshot(android.graphics.Bitmap bm, File dest, int side, boolean requireDetail) {
        int w = bm.getWidth(), h = bm.getHeight();
        int[] px = new int[w * h];
        bm.getPixels(px, 0, w, 0, 0, w, h);
        int x0 = w, y0 = h, x1 = -1, y1 = -1;
        for (int y = 0; y < h; y += 2) {
            for (int x = 0; x < w; x += 2) {
                int c = px[y * w + x];
                int lum = ((c >> 16) & 0xff) + ((c >> 8) & 0xff) + (c & 0xff);
                if (lum > 48) {
                    if (x < x0) x0 = x;
                    if (x > x1) x1 = x;
                    if (y < y0) y0 = y;
                    if (y > y1) y1 = y;
                }
            }
        }
        if (x1 - x0 < w / 5 || y1 - y0 < h / 5) {
            Log.d(TAG, "screenshot: blank/black screen, skipped");
            return false;
        }
        // a flat image (single color) is no good as a cover
        int ref = px[((y0 + y1) / 2) * w + (x0 + x1) / 2], different = 0;
        for (int i = 0; i < px.length; i += 97) if (Math.abs((px[i] & 0xff) - (ref & 0xff)) > 24) different++;
        if (requireDetail && different < px.length / 97 / 20) {
            Log.d(TAG, "screenshot: flat screen, skipped");
            return false;
        }
        try {
            android.graphics.Bitmap cutIndex = android.graphics.Bitmap.createBitmap(bm, x0, y0, x1 - x0 + 1, y1 - y0 + 1);
            Library.writePng(cutIndex, dest, side);
            Log.d(TAG, "screenshot: saved " + dest);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "screenshot: write failed", e);
            return false;
        }
    }

    // ---------------------------------------------------------------- save

    private void exportSave() {
        if (!gameRunning || web == null) return;
        web.evaluateJavascript("window.__miniwebExport&&window.__miniwebExport()", null);
    }

    private static String sha1(byte[] b) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : d) sb.append(String.format(Locale.ROOT, "%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private String keyHash() {
        return "savehash:" + gameKey;
    }

    private class Bridge {
        /** savestate.js: a piece of the state file (Latin-1, one char per byte); first opens the .tmp file. */
        @JavascriptInterface
        public void stateChunk(int slot, String data, boolean first) {
            try {
                if (first) {
                    stateWriteError = null;
                    if (stateOut != null) stateOut.close();
                    File f = stateFile(slot);
                    stateTmp = new File(f.getPath() + ".tmp");
                    stateOut = new java.io.BufferedOutputStream(new java.io.FileOutputStream(stateTmp), 1 << 20);
                }
                if (stateOut != null) stateOut.write(data.getBytes(StandardCharsets.ISO_8859_1));
            } catch (Exception e) {
                Log.w(TAG, "state: write failed", e);
                if (stateWriteError == null) stateWriteError = e.toString();
                try { if (stateOut != null) stateOut.close(); } catch (IOException ignored) { }
                stateOut = null;
            }
        }

        /** savestate.js: a save or load finished (result = its JSON). */
        @JavascriptInterface
        public void stateDone(String op, int slot, String result) {
            ui.post(() -> PlayerActivity.this.stateDone(op, slot, result));
        }

        /** Pack script: state of the game's on-screen gamepad for this screen (touchPad "states"); "" = all. */
        @JavascriptInterface
        public void padState(String name) {
            ui.post(() -> { if (pad != null) pad.setState(name); });
        }

        /** Pack script: "gamepad", "keyboard" (keyboard and mouse) or "touch" (on-screen gamepad only). Changes
         *  arrive in window.__miniwebInput(mode, name, family). */
        @JavascriptInterface
        public String inputMode() {
            return input.mode;
        }

        /** Pack script: name of the connected gamepad ("Retroid Pocket Controller"), or "". */
        @JavascriptInterface
        public String inputName() {
            return input.gamepad;
        }

        /** Pack script: gamepad family from its vendor: "xbox", "playstation", "nintendo" or "". */
        @JavascriptInterface
        public String inputFamily() {
            return input.family;
        }

        /** Pack script: screen shown by the game; menu = the gamepad navigates it (no keys reach the game). */
        @JavascriptInterface
        public void scene(String name, boolean menu) {
            ui.post(() -> {
                Log.d(TAG, "patch: scene " + name + (menu ? " (menu)" : ""));
                DebugLog.log("PATCH", "scene " + name + (menu ? " (menu)" : ""));
                boolean was = patchMenu;
                patchScene = name == null ? "" : name;
                patchMenu = menu;
                cursorFree = false;
                if (menu && !was) releaseKeys();
                if (!menu && cursor != null && !cursorPressed) cursor.setVisibility(View.GONE);
                if (menu != was) updatePad();
            });
        }

        /** Pack script: touch in landscape (no on-screen gamepad on menus, no highlight). Changes arrive as the 4th
         *  argument of window.__miniwebInput(mode, name, family, touchUi). */
        @JavascriptInterface
        public boolean touchUi() {
            return PlayerActivity.this.touchUi();
        }

        /**
         * Pack script: the gamepad button that sends a key in the current mapping, for on-screen instructions.
         * code: DOM KeyboardEvent.code ("Space", "KeyZ", "ArrowUp"). Returns JSON {code, button ("A", "" if no
         * button sends it), label (translated, e.g. "Start"), family ("xbox", "playstation", "nintendo" or ""),
         * mode}. Changes (profile, gamepad family, input mode) fire window event "miniweb:keymap".
         */
        /**
         * Pack script: what an on-screen instruction should show for a key, in the current input mode, as JSON.
         * - touch (the on-screen gamepad): the pad button that sends it, as the pad draws it in gameplay (the "game"
         *   state, else the state showing the most controls): {kind: "icon", name, size: 24, stroke: 2, path} when
         *   that button has an icon there, else {kind: "text", text: its letter};
         * - gamepad: the physical button, by family: PlayStation face buttons as icons (ps-cross, ps-circle,
         *   ps-square, ps-triangle), Nintendo letters swapped by position (Android A = Nintendo B), others as text;
         * - keyboard, or no button sends the key: {kind: "original"} (keep the game's art).
         * path is the icon flattened to absolute "M x y L x y ..." commands in its 24-unit box (stroke 2, round caps
         * and joins), ready for Flash Graphics moveTo/lineTo. Every result also has code, button, family and mode.
         * Changes come with the window event "miniweb:keymap".
         */
        @JavascriptInterface
        public String keyGlyph(String code) {
            try {
                return PlayerActivity.this.keyGlyph(code).toString();
            } catch (Exception e) {
                return "{\"kind\":\"original\"}";
            }
        }

        @JavascriptInterface
        public String keyLabel(String code) {
            String b = keyToButton.get(KeyEvent.keyCodeToString(keyCodeForDom(code)));
            try {
                return new JSONObject().put("code", code).put("button", b == null ? "" : b)
                        .put("label", b == null ? "" : Controls.buttonLabel(PlayerActivity.this, b))
                        .put("family", input.family).put("mode", input.mode).toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        /** Pack script: taps a point of the page (CSS pixels) with a real touch, which Ruffle always accepts. */
        @JavascriptInterface
        public void tap(float x, float y) {
            ui.post(() -> tapPage(x, y));
        }

        /**
         * Pack script: puts the stick cursor on a page point (CSS pixels), the selected button of a menu, and moves
         * the game's pointer there (its buttons show their hover state). False when the game has no stick cursor.
         */
        @JavascriptInterface
        public boolean cursorAt(float x, float y) {
            if (!cursorEnabled) return false;
            ui.post(() -> {
                if (web == null || paused || !gameRunning || cursorPressed) return;
                if (x < 0) {   // no button to point at yet (e.g. the level is still loading)
                    cursorFree = false;
                    cursor.setVisibility(View.GONE);
                    return;
                }
                float d = getResources().getDisplayMetrics().density;
                cx = Math.max(0, Math.min(web.getWidth() - 1, x * d));
                cy = Math.max(0, Math.min(web.getHeight() - 1, y * d));
                cursorFree = false;
                placeCursor();
                if (!cursorHidden) cursor.setVisibility(View.VISIBLE);
                ui.removeCallbacks(hideCursor);
                // Chromium drops a move to the same point, and the game only checks what is under the mouse when it
                // moves: a 1 px step first, so a button that just appeared under the cursor lights up
                cx += cx >= 1 ? -1 : 1;
                sendMouse(MotionEvent.ACTION_HOVER_MOVE);
                cx = Math.max(0, Math.min(web.getWidth() - 1, x * d));
                sendMouse(MotionEvent.ACTION_HOVER_MOVE);
            });
            return true;
        }

        /** Pack script: the game shows a hand over its buttons (Ruffle's pointer cursor); the stick cursor follows. */
        @JavascriptInterface
        public float safeTop() { return safeTop; }

        @JavascriptInterface
        public void cursorHand(boolean hand) {
            ui.post(() -> {
                if (cursor instanceof CursorArrow) ((CursorArrow) cursor).setHand(hand);
                placeCursor();
            });
        }

        @JavascriptInterface
        public boolean connected() {
            return gamepadConnected && useGamepad;
        }

        @JavascriptInterface
        public String state() {
            StringBuilder sb = new StringBuilder(160);
            for (int i = 0; i < 17; i++) {
                if (i > 0) sb.append(',');
                float v = Math.max(keyButtons[i], axisButtons[i]);
                sb.append(v == 0f ? "0" : v == 1f ? "1" : String.valueOf(v));
            }
            sb.append('|');
            for (int j = 0; j < 4; j++) {
                if (j > 0) sb.append(',');
                sb.append(axes[j]);
            }
            return sb.toString();
        }

        @JavascriptInterface
        public String page() {
            return pageUrl();
        }

        /** "Delete save" request from the library: clears the game storage. */
        @JavascriptInterface
        public boolean clearFirst() {
            String k = "limpar:" + gameKey;
            boolean v = Prefs.sp(PlayerActivity.this).getBoolean(k, false);
            if (v) {
                Prefs.sp(PlayerActivity.this).edit().remove(k).remove(keyHash()).apply();
                Log.d(TAG, "save: storage cleared on request");
            }
            return v;
        }

        /**
         * Content of the save file, only if it differs from the last one this device wrote
         * (i.e. it came from elsewhere or from another version). Otherwise the WebView storage is already right.
         */
        @JavascriptInterface
        public String readSave() {
            File f = saveFile;
            if (f == null || !f.isFile()) return "";
            try {
                byte[] b = readAll(new FileInputStream(f));
                String h = sha1(b);
                if (h.equals(Prefs.sp(PlayerActivity.this).getString(keyHash(), ""))) {
                    Log.d(TAG, "save: file unchanged since last write, nothing to restore");
                    return "";
                }
                Log.d(TAG, "save: restoring " + f + " (" + b.length + " bytes)");
                return new String(b, StandardCharsets.UTF_8);
            } catch (Exception e) {
                Log.w(TAG, "save: failed reading " + f, e);
                return "";
            }
        }

        /** Content of the save file, always (the boot page checks it against the page storage). */
        @JavascriptInterface
        public String saveCopy() {
            File f = saveFile;
            if (f == null || !f.isFile()) return "";
            try {
                return new String(readAll(new FileInputStream(f)), StandardCharsets.UTF_8);
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public void restored() {
            File f = saveFile;
            try {
                if (f != null) Prefs.sp(PlayerActivity.this).edit()
                        .putString(keyHash(), sha1(readAll(new FileInputStream(f)))).apply();
            } catch (Exception ignored) { }
            ui.post(() -> Toast.makeText(PlayerActivity.this, R.string.save_restored, Toast.LENGTH_SHORT).show());
        }

        @JavascriptInterface
        public void writeSave(String origin, String json) {
            try {
                String[] d = origin != null ? saveTargets.get(origin) : null;
                File f = d != null ? new File(d[0]) : null;
                String mark = d != null ? "savehash:" + d[1] : null;
                if (d == null) Log.w(TAG, "save: unknown origin " + origin + ", ignored");
                if (json != null && !json.isEmpty() && f != null) {
                    byte[] b = json.getBytes(StandardCharsets.UTF_8);
                    String h = sha1(b);
                    if (!h.equals(Prefs.sp(PlayerActivity.this).getString(mark, "")) || !f.isFile()) {
                        Prefs.writeAtomic(f, json);
                        Prefs.sp(PlayerActivity.this).edit().putString(mark, h).apply();
                        Log.d(TAG, "save: written " + f + " (" + b.length + " bytes)");
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "save: write failed", e);
            } finally {
                if (exiting) {
                    ui.removeCallbacks(exitNow);
                    ui.post(exitNow);
                }
            }
        }
    }

    private void notifyGamepadConnected() {
        if (connectionNotified || !useGamepad || !gameRunning) return;
        connectionNotified = true;
        web.evaluateJavascript("window.__miniwebConnect&&window.__miniwebConnect()", null);
    }

    // ---------------------------------------------------------------- gamepad

    private static int buttonIndex(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_BUTTON_A: return 0;
            case KeyEvent.KEYCODE_BUTTON_B: return 1;
            case KeyEvent.KEYCODE_BUTTON_X: return 2;
            case KeyEvent.KEYCODE_BUTTON_Y: return 3;
            case KeyEvent.KEYCODE_BUTTON_L1: return 4;
            case KeyEvent.KEYCODE_BUTTON_R1: return 5;
            case KeyEvent.KEYCODE_BUTTON_L2: return 6;
            case KeyEvent.KEYCODE_BUTTON_R2: return 7;
            case KeyEvent.KEYCODE_BUTTON_SELECT: return 8;
            case KeyEvent.KEYCODE_BUTTON_START: return 9;
            case KeyEvent.KEYCODE_BUTTON_THUMBL: return 10;
            case KeyEvent.KEYCODE_BUTTON_THUMBR: return 11;
            case KeyEvent.KEYCODE_DPAD_UP: return 12;
            case KeyEvent.KEYCODE_DPAD_DOWN: return 13;
            case KeyEvent.KEYCODE_DPAD_LEFT: return 14;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return 15;
            case KeyEvent.KEYCODE_BUTTON_MODE: return 16;
            default: return -1;
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int c = e.getKeyCode();
        DebugLog.key(e, paused ? "(menu)" : "");
        if (paused) {
            // menu open: the gamepad navigates the menu; B and Back resume the game
            if (c == KeyEvent.KEYCODE_BACK || c == KeyEvent.KEYCODE_BUTTON_B || c == KeyEvent.KEYCODE_BUTTON_START) {
                if (e.getAction() == KeyEvent.ACTION_UP && !exiting) closePauseMenu();
                return true;
            }
            // after a screen touch Android is in "touch mode" and focus does not move to the menu (it stays on the
            // WebView, which would swallow the D-pad and A): the first gamepad key only brings focus to the menu
            View f = getCurrentFocus();
            if (!isInPauseMenu(f)) {
                if (e.getAction() == KeyEvent.ACTION_DOWN) pauseMenuFirst.requestFocusFromTouch();
                return true;
            }
            return super.dispatchKeyEvent(e);
        }
        if (c == KeyEvent.KEYCODE_BACK) {
            if (e.getAction() == KeyEvent.ACTION_UP) {
                if (gameRunning) openPauseMenu();
                else exitGame();
            }
            return true;
        }
        int idx = buttonIndex(c);
        if (idx >= 0 && hasGame()) {
            boolean pressed = e.getAction() == KeyEvent.ACTION_DOWN;
            if (e.getRepeatCount() == 0) Log.d(TAG, "button " + idx + (pressed ? " down" : " up"));
            if (e.getAction() != KeyEvent.ACTION_MULTIPLE) keyButtons[idx] = pressed ? 1f : 0f;
            if ((idx == 8 || idx == 9) && e.getRepeatCount() == 0) {
                ui.removeCallbacks(selectStart);
                // games whose patch gives Start and Select their own functions exit only from the pause menu
                if (keyButtons[8] > 0 && keyButtons[9] > 0 && !(pack != null && patchNav())) ui.postDelayed(selectStart, 1000);
            }
            if (!gamepadConnected) {
                gamepadConnected = true;
                notifyGamepadConnected();
            }
            if (patchKey(c, idx, pressed, e.getRepeatCount())) {
                updateHud();
                return true;
            }
            Integer key;
            synchronized (keyboard) {
                key = keyboard.get(c);
            }
            // cursor: A clicks (if the profile does not use A), R2 always clicks
            if (cursorEnabled && !cursorHidden && e.getRepeatCount() == 0 && e.getAction() != KeyEvent.ACTION_MULTIPLE
                    && ((c == KeyEvent.KEYCODE_BUTTON_A && key == null) || c == KeyEvent.KEYCODE_BUTTON_R2)) {
                click(pressed);
                return true;
            }
            if (key != null && e.getAction() != KeyEvent.ACTION_MULTIPLE) {
                if (e.getRepeatCount() == 0) webKey(key, pressed, c);
            }
            updateHud();
            return true;
        }
        // a gamepad key the app does not know (KEYCODE_UNKNOWN, extra buttons) does not reach the game: it would arrive
        // as an "Unidentified" key with no release guarantees. Volume keys still work.
        if (hasGame() && (e.isFromSource(InputDevice.SOURCE_GAMEPAD) || e.isFromSource(InputDevice.SOURCE_JOYSTICK))
                && c != KeyEvent.KEYCODE_VOLUME_UP && c != KeyEvent.KEYCODE_VOLUME_DOWN && c != KeyEvent.KEYCODE_VOLUME_MUTE) {
            DebugLog.log("DROP", KeyEvent.keyCodeToString(c) + " scan=" + e.getScanCode());
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private static float deadzone(float v) {
        return Math.abs(v) < 0.12f ? 0f : v;
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        int s = e.getSource();
        if ((s & InputDevice.SOURCE_CLASS_JOYSTICK) != 0) DebugLog.motion(e);
        if (paused) return super.dispatchGenericMotionEvent(e);   // Android turns stick/HAT into arrows for the menu
        if (hasGame() && ((s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                || (s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD)
                && e.getAction() == MotionEvent.ACTION_MOVE) {
            axes[0] = deadzone(e.getAxisValue(MotionEvent.AXIS_X));
            axes[1] = deadzone(e.getAxisValue(MotionEvent.AXIS_Y));
            axes[2] = deadzone(e.getAxisValue(MotionEvent.AXIS_Z));
            axes[3] = deadzone(e.getAxisValue(MotionEvent.AXIS_RZ));
            axisButtons[6] = Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE));
            axisButtons[7] = Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS));
            // Android batches the samples of one frame: older ones are in the history. A quick D-pad tap can be
            // entirely inside it, so each sample is applied in order (not only the last one)
            for (int h = 0; h < e.getHistorySize(); h++) {
                applyHat(e.getHistoricalAxisValue(MotionEvent.AXIS_HAT_X, h), e.getHistoricalAxisValue(MotionEvent.AXIS_HAT_Y, h));
            }
            applyHat(e.getAxisValue(MotionEvent.AXIS_HAT_X), e.getAxisValue(MotionEvent.AXIS_HAT_Y));
            if (stickKeys || patchNav()) applyStick();
            if (l2Cursor && l2Held()) kickCursor();
            if (cursorEnabled && !cursorHidden) {
                boolean g = axisButtons[7] > 0.5f;   // analog R2
                if (g != triggerClick) { triggerClick = g; click(g); }
                if (cursorAxisX() != 0 || cursorAxisY() != 0) {
                    showCursor();
                    if (!cursorMoving) { cursorMoving = true; lastFrame = 0; ui.post(cursorMover); }
                }
            }
            if (!gamepadConnected) {
                gamepadConnected = true;
                notifyGamepadConnected();
            }
            updateHud();
            return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    // ---------------------------------------------------------------- play time

    private void startPlayTimer() {
        if (!gameRunning || paused || exiting || playTimerStart != 0 || gameKey == null) return;
        playTimerStart = android.os.SystemClock.elapsedRealtime();
        timedKey = gameKey;
    }

    private void stopPlayTimer() {
        if (playTimerStart == 0) return;
        Prefs.addPlayTime(this, timedKey, android.os.SystemClock.elapsedRealtime() - playTimerStart);
        playTimerStart = 0;
    }

    // ---------------------------------------------------------------- D-pad (HAT) → key

    /** A D-pad that arrives as an axis (HAT): gamepad buttons 12-15 and, through the profile, keys. */
    private void applyHat(float hx, float hy) {
        axisButtons[12] = hy < -0.5f ? 1f : 0f;
        axisButtons[13] = hy > 0.5f ? 1f : 0f;
        axisButtons[14] = hx < -0.5f ? 1f : 0f;
        axisButtons[15] = hx > 0.5f ? 1f : 0f;
        // releases first, so a direct flip (left → right) never has both keys held for an instant
        if (!(axisButtons[12] > 0)) hatUp = hatKey(KeyEvent.KEYCODE_DPAD_UP, false, hatUp);
        if (!(axisButtons[13] > 0)) hatDown = hatKey(KeyEvent.KEYCODE_DPAD_DOWN, false, hatDown);
        if (!(axisButtons[14] > 0)) hatLeft = hatKey(KeyEvent.KEYCODE_DPAD_LEFT, false, hatLeft);
        if (!(axisButtons[15] > 0)) hatRight = hatKey(KeyEvent.KEYCODE_DPAD_RIGHT, false, hatRight);
        hatUp = hatKey(KeyEvent.KEYCODE_DPAD_UP, axisButtons[12] > 0, hatUp);
        hatDown = hatKey(KeyEvent.KEYCODE_DPAD_DOWN, axisButtons[13] > 0, hatDown);
        hatLeft = hatKey(KeyEvent.KEYCODE_DPAD_LEFT, axisButtons[14] > 0, hatLeft);
        hatRight = hatKey(KeyEvent.KEYCODE_DPAD_RIGHT, axisButtons[15] > 0, hatRight);
    }

    private boolean hatKey(int dpad, boolean now, boolean before) {
        if (now == before) return before;
        if (patchMenu && patchNav() && !(l2Cursor && l2Held())) {
            if (now) nav(dpadAction(dpad));
            return now;
        }
        if (now && l2Cursor && l2Held()) {   // L2 held: the D-pad moves the cursor
            kickCursor();
            return before;
        }
        Integer key;
        synchronized (keyboard) {
            key = keyboard.get(dpad);
        }
        if (key != null) webKey(key, now, 10000 + dpad);   // own source: not confused with the button
        return now;
    }

    /**
     * Sends a key to the game merging all sources: down when the first source presses it, up only when the last
     * one releases it. So a D-pad that arrives as a button and as an axis at the same time (or two buttons on the
     * same key) never leaves a key stuck or releases it early. No repeat: the game sees the key held.
     */
    private void webKey(int key, boolean pressed, int source) {
        java.util.Set<Integer> f = heldKeys.get(key);
        if (DebugLog.on()) DebugLog.log("MAP", KeyEvent.keyCodeToString(key) + (pressed ? " press" : " release") + " from="
                + (source >= 10000 ? "HAT:" + KeyEvent.keyCodeToString(source - 10000) : KeyEvent.keyCodeToString(source))
                + " sources-before=" + (f == null ? "[]" : f.toString()));
        if (pressed) {
            if (f == null) heldKeys.put(key, f = new java.util.HashSet<>());
            boolean first = f.isEmpty();
            f.add(source);
            if (first) sendWebKey(key, true);
        } else if (f != null && f.remove(source) && f.isEmpty()) {
            heldKeys.remove(key);
            sendWebKey(key, false);
        }
    }

    private final Map<Integer, Long> keyDownTimes = new HashMap<>();

    /**
     * Injects a key into the page. It carries the physical key (Linux scan code, which Chromium turns into the DOM
     * KeyboardEvent.code): Ruffle ignores a keyup whose physical key is not held, so keys without one all looked like
     * the same "unknown" key and, after two overlapping presses, the second release was dropped and the key stayed
     * held ("walks by itself").
     */
    private void sendWebKey(int key, boolean pressed) {
        int scan = scanCode(key);
        DebugLog.log("WEB", KeyEvent.keyCodeToString(key) + (pressed ? " down" : " up") + " scan=" + scan);
        long t = android.os.SystemClock.uptimeMillis();
        Long down = pressed ? null : keyDownTimes.remove(key);
        if (pressed) keyDownTimes.put(key, t);
        web.dispatchKeyEvent(new KeyEvent(down != null ? down : t, t, pressed ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, key, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, scan, 0, InputDevice.SOURCE_KEYBOARD));
    }

    /** Linux evdev scan code of a key (US layout), for the keys a profile can send; 0 if unknown. */
    static int scanCode(int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_A && keyCode <= KeyEvent.KEYCODE_Z) {
            int[] letters = {30, 48, 46, 32, 18, 33, 34, 35, 23, 36, 37, 38, 50, 49, 24, 25, 16, 19, 31, 20, 22, 47, 17, 45, 21, 44};
            return letters[keyCode - KeyEvent.KEYCODE_A];
        }
        if (keyCode >= KeyEvent.KEYCODE_1 && keyCode <= KeyEvent.KEYCODE_9) return 2 + keyCode - KeyEvent.KEYCODE_1;
        if (keyCode >= KeyEvent.KEYCODE_F1 && keyCode <= KeyEvent.KEYCODE_F10) return 59 + keyCode - KeyEvent.KEYCODE_F1;
        switch (keyCode) {
            case KeyEvent.KEYCODE_0: return 11;
            case KeyEvent.KEYCODE_DPAD_UP: return 103;
            case KeyEvent.KEYCODE_DPAD_DOWN: return 108;
            case KeyEvent.KEYCODE_DPAD_LEFT: return 105;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return 106;
            case KeyEvent.KEYCODE_SPACE: return 57;
            case KeyEvent.KEYCODE_ENTER: return 28;
            case KeyEvent.KEYCODE_ESCAPE: return 1;
            case KeyEvent.KEYCODE_TAB: return 15;
            case KeyEvent.KEYCODE_DEL: return 14;
            case KeyEvent.KEYCODE_FORWARD_DEL: return 111;
            case KeyEvent.KEYCODE_SHIFT_LEFT: return 42;
            case KeyEvent.KEYCODE_SHIFT_RIGHT: return 54;
            case KeyEvent.KEYCODE_CTRL_LEFT: return 29;
            case KeyEvent.KEYCODE_CTRL_RIGHT: return 97;
            case KeyEvent.KEYCODE_ALT_LEFT: return 56;
            case KeyEvent.KEYCODE_ALT_RIGHT: return 100;
            case KeyEvent.KEYCODE_F11: return 87;
            case KeyEvent.KEYCODE_F12: return 88;
            case KeyEvent.KEYCODE_MINUS: return 12;
            case KeyEvent.KEYCODE_EQUALS: return 13;
            case KeyEvent.KEYCODE_LEFT_BRACKET: return 26;
            case KeyEvent.KEYCODE_RIGHT_BRACKET: return 27;
            case KeyEvent.KEYCODE_SEMICOLON: return 39;
            case KeyEvent.KEYCODE_APOSTROPHE: return 40;
            case KeyEvent.KEYCODE_GRAVE: return 41;
            case KeyEvent.KEYCODE_BACKSLASH: return 43;
            case KeyEvent.KEYCODE_COMMA: return 51;
            case KeyEvent.KEYCODE_PERIOD: return 52;
            case KeyEvent.KEYCODE_SLASH: return 53;
            case KeyEvent.KEYCODE_PAGE_UP: return 104;
            case KeyEvent.KEYCODE_PAGE_DOWN: return 109;
            case KeyEvent.KEYCODE_MOVE_HOME: return 102;
            case KeyEvent.KEYCODE_MOVE_END: return 107;
            case KeyEvent.KEYCODE_INSERT: return 110;
            default: return 0;
        }
    }

    /** Releases every held key (pause, focus loss): nothing keeps "walking by itself" afterwards. */
    private void releaseKeys() {
        if (pad != null) pad.releaseAll();   // lifts on-screen fingers first (their key-ups go through the normal path)
        if (!heldKeys.isEmpty()) DebugLog.log("REL", "release all " + heldKeys.keySet());
        for (Integer key : new java.util.ArrayList<>(heldKeys.keySet())) sendWebKey(key, false);
        heldKeys.clear();
        keyDownTimes.clear();
        hatUp = hatDown = hatLeft = hatRight = false;
        for (Runnable r : turboRunners.values()) ui.removeCallbacks(r);
        turboRunners.clear();
        java.util.Arrays.fill(stickDir, false);
        updateHud();
    }

    private static final String[] BUTTON_NAMES = {"A", "B", "X", "Y", "L1", "R1", "L2", "R2", "SEL", "START", "L3", "R3",
            "UP", "DOWN", "LEFT", "RIGHT", "MODE"};

    /** Debug log on: shows what the app sees pressed and which keys the game has held, live. */
    private void updateHud() {
        if (hud == null) return;
        StringBuilder s = new StringBuilder("pad:");
        for (int i = 0; i < 17; i++) if (keyButtons[i] > 0.5f || axisButtons[i] > 0.5f) s.append(' ').append(BUTTON_NAMES[i]);
        s.append(String.format(java.util.Locale.ROOT, "  L(%.1f,%.1f) R(%.1f,%.1f)", axes[0], axes[1], axes[2], axes[3]));
        s.append("\ngame keys:");
        for (Integer k : heldKeys.keySet()) s.append(' ').append(KeyEvent.keyCodeToString(k).replace("KEYCODE_", ""));
        hud.setText(s);
    }

    // ---------------------------------------------------------------- stick cursor

    private float cursorAxisX() {
        if (l2Cursor && l2Held()) {
            float d = pad(15) - pad(14);
            if (d != 0) return d;
        }
        if (stickKeys) return axes[2];   // the left stick walks: only the right one moves the cursor
        return Math.abs(axes[0]) >= Math.abs(axes[2]) ? axes[0] : axes[2];
    }

    private float cursorAxisY() {
        if (l2Cursor && l2Held()) {
            float d = pad(13) - pad(12);
            if (d != 0) return d;
        }
        if (stickKeys) return axes[3];
        return Math.abs(axes[1]) >= Math.abs(axes[3]) ? axes[1] : axes[3];
    }

    private float pad(int i) { return Math.max(keyButtons[i], axisButtons[i]) > 0.5f ? 1f : 0f; }

    private boolean l2Held() { return pad(6) > 0; }

    /** Starts the cursor movement if a cursor axis is tilted (also the D-pad while L2 is held). */
    private void kickCursor() {
        if (!cursorEnabled || cursorHidden || paused || !gameRunning || (cursorAxisX() == 0 && cursorAxisY() == 0)) return;
        showCursor();
        if (!cursorMoving) { cursorMoving = true; lastFrame = 0; ui.post(cursorMover); }
    }

    // ---------------------------------------------------------------- game patch pack: navigation, turbo, cheats

    private boolean patchNav() {
        GamePatch pk = pack;
        return pk != null && pk.opt("navigation");
    }

    private void nav(String action) {
        if (action == null || web == null) return;
        if (cursorFree && patchMenu) {
            if ("ok".equals(action)) {   // A clicks where the free cursor is
                float d = getResources().getDisplayMetrics().density;
                tapPage(cx / d, cy / d);
                return;
            }
            if (action.matches("up|down|left|right")) {
                action = "home";   // the D-pad brings the cursor back to the screen's first button
                cursorFree = false;
            }
        }
        Log.d(TAG, "patch: nav " + action + " on " + patchScene);
        DebugLog.log("PATCH", "nav " + action + " on " + patchScene);
        web.evaluateJavascript("window.__mwNav&&window.__mwNav('" + action + "')", null);
    }

    private static String dpadAction(int dpad) {
        switch (dpad) {
            case KeyEvent.KEYCODE_DPAD_UP: return "up";
            case KeyEvent.KEYCODE_DPAD_DOWN: return "down";
            case KeyEvent.KEYCODE_DPAD_LEFT: return "left";
            case KeyEvent.KEYCODE_DPAD_RIGHT: return "right";
            default: return null;
        }
    }

    /**
     * Pack rules for a gamepad button, before the profile keys. On a game menu screen the buttons navigate it
     * (D-pad, A ok, B back, Start, Select; R2 still clicks with the cursor); during play Start opens the game's own
     * menu and Select switches the sound. L2 held turns the D-pad into the cursor; turbo buttons repeat their key.
     */
    private boolean patchKey(int c, int idx, boolean pressed, int repeat) {
        if (pack == null) return false;
        boolean first = pressed && repeat == 0;
        if (l2Cursor && dpadAction(c) != null && l2Held()) {   // L2 held: the D-pad is the cursor (menus too)
            kickCursor();
            return true;
        }
        if (patchNav()) {
            if (patchMenu) {
                if (c == KeyEvent.KEYCODE_BUTTON_R2 && cursorEnabled && !cursorHidden) return false;
                String a = dpadAction(c);
                if (c == KeyEvent.KEYCODE_BUTTON_A) a = "ok";
                else if (c == KeyEvent.KEYCODE_BUTTON_B) a = "back";
                if (startOrSelect(c, pressed, repeat)) return true;
                if (first) nav(a);
                return true;
            }
            if (startOrSelect(c, pressed, repeat)) return true;
        }
        if (l2Cursor && c == KeyEvent.KEYCODE_BUTTON_L2 && first) releaseKeys();
        Integer t;
        synchronized (keyboard) {
            t = turboKeys.get(c);
        }
        if (t != null) {
            if (repeat == 0) turbo(c, t, pressed);
            return true;
        }
        return false;
    }

    private boolean startDown, selectDown, startSelectCombo;

    /** Start and Select act on release, and not at all when pressed together (Select+Start is the exit combo). */
    private boolean startOrSelect(int c, boolean pressed, int repeat) {
        boolean start = c == KeyEvent.KEYCODE_BUTTON_START;
        if (!start && c != KeyEvent.KEYCODE_BUTTON_SELECT) return false;
        if (pressed) {
            if (repeat == 0) {
                if (start) startDown = true; else selectDown = true;
                if (startDown && selectDown) startSelectCombo = true;
            }
            return true;
        }
        if (start) startDown = false; else selectDown = false;
        if (!startSelectCombo) nav(start ? "start" : "select");
        if (!startDown && !selectDown) startSelectCombo = false;
        return true;
    }

    /** A short touch at a page point (CSS pixels); the stick cursor stays where it is. */
    private void tapPage(float x, float y) {
        if (web == null || paused || !gameRunning) return;
        float d = getResources().getDisplayMetrics().density;
        final float px = x * d, py = y * d;
        final long t0 = android.os.SystemClock.uptimeMillis();
        web.requestFocus();
        touchAt(t0, t0, MotionEvent.ACTION_DOWN, px, py);
        ui.postDelayed(() -> touchAt(t0, android.os.SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, px, py), 60);
    }

    private void touchAt(long down, long t, int action, float x, float y) {
        if (web == null) return;
        MotionEvent.PointerProperties[] pp = {new MotionEvent.PointerProperties()};
        pp[0].id = 0;
        pp[0].toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords[] pc = {new MotionEvent.PointerCoords()};
        pc[0].x = x;
        pc[0].y = y;
        pc[0].pressure = 1f;
        pc[0].size = 0.05f;
        MotionEvent ev = MotionEvent.obtain(down, t, action, 1, pp, pc, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        injectTouch(ev);
        ev.recycle();
    }

    /** Turbo: the key goes down and up about 8 times a second while the button is held. */
    private void turbo(int button, final int key, boolean on) {
        Runnable old = turboRunners.remove(button);
        if (old != null) ui.removeCallbacks(old);
        final int src = 30000 + button;
        webKey(key, false, src);
        if (!on || paused) return;
        Runnable r = new Runnable() {
            boolean down;
            @Override
            public void run() {
                if (turboRunners.get(button) != this) return;
                down = !down;
                webKey(key, down, src);
                ui.postDelayed(this, down ? 55 : 70);
            }
        };
        turboRunners.put(button, r);
        r.run();
    }

    /** Left stick as a D-pad (arrow keys) during play, or menu navigation on a game menu screen. */
    private void applyStick() {
        float x = axes[0], y = axes[1];
        boolean[] now = new boolean[4];
        for (int i = 0; i < 4; i++) {
            float v = i == 0 ? -y : i == 1 ? y : i == 2 ? -x : x;
            now[i] = stickDir[i] ? v > 0.35f : v > 0.55f;   // hysteresis: no flicker at the edge
        }
        int[] dpads = {KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT};
        boolean menuNav = patchMenu && patchNav();
        for (int pass = 0; pass < 2; pass++) {       // releases first, then presses
            for (int i = 0; i < 4; i++) {
                if (now[i] == stickDir[i] || now[i] != (pass == 1)) continue;
                stickDir[i] = now[i];
                if (menuNav) {
                    if (now[i]) nav(dpadAction(dpads[i]));
                } else if (stickKeys) {
                    Integer key;
                    synchronized (keyboard) {
                        key = keyboard.get(dpads[i]);
                    }
                    if (key != null) webKey(key, now[i], 20000 + i);
                }
            }
        }
    }

    /** Cheats of the pack in the pause menu (toggles stay on across levels; actions resume the game first). */
    private void fillCheats() {
        if (cheatBox == null) return;
        cheatBox.removeAllViews();
        GamePatch pk = pack;
        org.json.JSONArray a = pk != null && pk.opt("cheats") ? pk.json.optJSONArray("cheats") : null;
        if (a == null || a.length() == 0) return;
        TextView h = Ui.textView(this, getString(R.string.cheats), 12, Ui.ACCENT);
        h.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        cheatBox.addView(h);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            final String call = o.optString("call");
            if (!call.matches("mw[A-Za-z]+")) continue;
            String label = GamePatch.label(o.opt("label"));
            String scene = o.optString("scene", "");
            if ("toggle".equals(o.optString("type"))) {
                final Button[] b = new Button[1];
                b[0] = item(cheatBox, label + ": " + getString(cheatInvul ? R.string.on : R.string.off), false, () -> {
                    cheatInvul = !cheatInvul;
                    b[0].setText(label + ": " + getString(cheatInvul ? R.string.on : R.string.off));
                });
            } else {
                Button b = item(cheatBox, label, false, () -> {
                    closePauseMenu();
                    ui.postDelayed(() -> { if (web != null) web.evaluateJavascript("window.__mwCheat&&__mwCheat('" + call + "')", null); }, 250);
                });
                if (!scene.isEmpty() && !scene.equals(patchScene)) {
                    b.setEnabled(false);
                    b.setAlpha(0.45f);
                }
            }
        }
    }

    private void showCursor() {
        if (!cursorEnabled || cursorHidden || paused || !gameRunning) return;
        if (cx < 0) { cx = web.getWidth() / 2f; cy = web.getHeight() / 2f; placeCursor(); }
        cursor.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideCursor);
        ui.postDelayed(hideCursor, 6000);
    }

    private void placeCursor() {
        // the view's hotspot (arrow tip, or the hand's fingertip) on the cursor point
        CursorArrow a = cursor instanceof CursorArrow ? (CursorArrow) cursor : null;
        cursor.setTranslationX(cx - (a != null ? a.hotX() : 0));
        cursor.setTranslationY(cy - (a != null ? a.hotY() : 0));
    }

    /** The pack script gets the cursor position too: it moves the game's pointer itself (hover, hand cursor). */
    private void pointerToPack() {
        if (pack == null || web == null || cx < 0) return;
        float d = getResources().getDisplayMetrics().density;
        web.evaluateJavascript(String.format(java.util.Locale.ROOT, "window.__mwPointer&&__mwPointer(%.1f,%.1f)", cx / d, cy / d), null);
    }

    /** One movement frame: speed grows with the square of the tilt (precision near the center). */
    private void cursorMover() {
        float ax = cursorAxisX(), ay = cursorAxisY();
        if (!cursorEnabled || paused || (ax == 0 && ay == 0)) { cursorMoving = false; return; }
        long t = android.os.SystemClock.uptimeMillis();
        float dt = lastFrame == 0 ? 0.016f : Math.min(0.05f, (t - lastFrame) / 1000f);
        lastFrame = t;
        float v = Math.max(web.getWidth(), web.getHeight()) * 0.8f;   // full tilt: crosses the screen in ~1.2 s
        cx = Math.max(0, Math.min(web.getWidth() - 1, cx + Math.signum(ax) * ax * ax * v * dt));
        cy = Math.max(0, Math.min(web.getHeight() - 1, cy + Math.signum(ay) * ay * ay * v * dt));
        placeCursor();
        showCursor();
        if (patchMenu) cursorFree = true;
        if (!cursorPressed) pointerToPack();   // first: after a touch the page puts the mouse back on the stage
        sendMouse(cursorPressed ? MotionEvent.ACTION_MOVE : MotionEvent.ACTION_HOVER_MOVE);
        ui.postDelayed(cursorMover, 16);
    }

    private void click(boolean pressed) {
        if (!gameRunning || paused) return;
        showCursor();
        if (pressed == cursorPressed) return;
        cursorPressed = pressed;
        if (pressed) {
            cursorDownAt = android.os.SystemClock.uptimeMillis();
            web.requestFocus();
            sendMouse(MotionEvent.ACTION_DOWN);
        } else {
            sendMouse(MotionEvent.ACTION_UP);
        }
    }

    /** Releases the button if it is pressed (before pausing or switching games). */
    private void releaseCursor() {
        if (cursorPressed) {
            cursorPressed = false;
            sendMouse(MotionEvent.ACTION_UP);
        }
    }

    /**
     * Move: mouse event (the game sees the pointer hover over buttons). Click and drag: touch event,
     * because the WebView ignores the button of a synthetic mouse (it expects ACTION_BUTTON_PRESS, which an app cannot build).
     */
    private boolean hoverIn;   // the WebView got a HOVER_ENTER: Chromium sends mouse moves only after it

    private void sendMouse(int action) {
        if (cx < 0) return;
        if (action == MotionEvent.ACTION_HOVER_MOVE && !hoverIn) {
            hoverIn = true;
            sendMouse(MotionEvent.ACTION_HOVER_ENTER);
        }
        long t = android.os.SystemClock.uptimeMillis();
        boolean hover = action == MotionEvent.ACTION_HOVER_MOVE || action == MotionEvent.ACTION_HOVER_ENTER;
        MotionEvent.PointerProperties[] pp = {new MotionEvent.PointerProperties()};
        pp[0].id = 0;
        pp[0].toolType = hover ? MotionEvent.TOOL_TYPE_MOUSE : MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords[] pc = {new MotionEvent.PointerCoords()};
        pc[0].x = cx;
        pc[0].y = cy;
        pc[0].pressure = hover ? 0f : 1f;
        pc[0].size = hover ? 0f : 0.05f;
        long since = hover ? t : cursorDownAt;
        MotionEvent ev = MotionEvent.obtain(since, t, action, 1, pp, pc, 0, 0, 1f, 1f, 0, 0,
                hover ? InputDevice.SOURCE_MOUSE : InputDevice.SOURCE_TOUCHSCREEN, 0);
        if (hover) web.dispatchGenericMotionEvent(ev);
        else injectTouch(ev);
        if (action == MotionEvent.ACTION_UP) hoverIn = false;   // after a touch the mouse enters again
        ev.recycle();
    }

    private boolean injecting;   // a touch the app itself sends to the page (navigation tap, cursor click)

    private void injectTouch(MotionEvent ev) {
        injecting = true;
        try { web.dispatchTouchEvent(ev); } finally { injecting = false; }
    }

    /**
     * Whether a real finger on the game reaches it: the patch's "gameTouch" per input mode. The mouse and the
     * app's own touches always pass; the on-screen gamepad is its own view and is not affected.
     */
    private boolean blockFinger(MotionEvent e) {
        GamePatch pk = pack;
        if (injecting || pk == null || !gameRunning) return false;
        if (e.isFromSource(InputDevice.SOURCE_MOUSE) || e.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE) return false;
        return !pk.gameTouch(input.mode);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        // real touch on the screen: the cursor goes away
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && e.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER
                && cursor != null) cursor.setVisibility(View.GONE);
        return super.dispatchTouchEvent(e);
    }

    /**
     * White mouse cursor with a dark outline: an arrow (tip at the top-left corner of the view) or, over a game's
     * button, a pointing hand (fingertip near the top).
     */
    private static final class CursorArrow extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path arrow = new android.graphics.Path();
        private final android.graphics.Path handPath = new android.graphics.Path();
        private final android.graphics.Path handLines = new android.graphics.Path();
        private boolean hand;

        void setHand(boolean h) {
            if (h == hand) return;
            hand = h;
            invalidate();
        }

        float hotX() { return (hand ? 9f : 1f) * getWidth() / 24f; }

        float hotY() { return (hand ? 1.2f : 1f) * getWidth() / 24f; }

        CursorArrow(android.content.Context c) {
            super(c);
            setClickable(false);
            setFocusable(false);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            float k = w / 24f;
            arrow.reset();
            arrow.moveTo(1 * k, 1 * k);
            arrow.lineTo(1 * k, 19 * k);
            arrow.lineTo(6 * k, 14.5f * k);
            arrow.lineTo(9.5f * k, 22 * k);
            arrow.lineTo(12.5f * k, 20.5f * k);
            arrow.lineTo(9 * k, 13.5f * k);
            arrow.lineTo(15.5f * k, 13.5f * k);
            arrow.close();
            // pointing hand: the index finger up, three folded fingers, the thumb on the left
            android.graphics.Path hp = handPath;
            hp.reset();
            hp.moveTo(7.5f * k, 3f * k);
            hp.quadTo(9f * k, 0.6f * k, 10.5f * k, 3f * k);
            hp.lineTo(10.5f * k, 10.2f * k);
            hp.quadTo(12f * k, 8.6f * k, 13.5f * k, 10.4f * k);
            hp.quadTo(15f * k, 9f * k, 16.5f * k, 11f * k);
            hp.quadTo(18f * k, 9.8f * k, 19.5f * k, 12f * k);
            hp.lineTo(19.5f * k, 17f * k);
            hp.quadTo(19.5f * k, 22.5f * k, 15f * k, 22.8f * k);
            hp.lineTo(10.8f * k, 22.8f * k);
            hp.quadTo(8.2f * k, 22.8f * k, 6.6f * k, 20.2f * k);
            hp.lineTo(3f * k, 14.6f * k);
            hp.quadTo(2f * k, 12.6f * k, 4f * k, 12.3f * k);
            hp.quadTo(5.6f * k, 12.3f * k, 7.5f * k, 14.6f * k);
            hp.close();
            handLines.reset();
            for (float x : new float[]{13.5f, 16.5f}) {
                handLines.moveTo(x * k, 11.2f * k);
                handLines.lineTo(x * k, 14.5f * k);
            }
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            android.graphics.Path shape = hand ? handPath : arrow;
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            c.drawPath(shape, paint);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(getWidth() / 16f);
            paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setColor(Color.rgb(20, 16, 28));
            c.drawPath(shape, paint);
            if (hand) {
                paint.setStrokeWidth(getWidth() / 24f);
                c.drawPath(handLines, paint);
            }
        }
    }
}
