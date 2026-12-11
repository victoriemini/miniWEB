package br.minilab.miniweb;

import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Settings of one game: controller profile, virtual gamepad and orientation. */
public class GameSettingsActivity extends BaseActivity {
    private String gameName, path, gameKey;
    private Controls.GameConfig cfg;
    private LinearLayout col;
    private org.json.JSONObject pack;   // the game's patch pack (GamePatch), if any

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        gameName = getIntent().getStringExtra("name");
        path = getIntent().getStringExtra("path");
        gameKey = getIntent().getStringExtra("key");
        cfg = Controls.readConfig(this, gameKey);
        pack = GamePatch.read(this, flashpointId(path));
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(Ui.BACKGROUND);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 16);
        col.setPadding(p, p, p, p * 2);
        s.addView(col);
        setContentView(s);
        render();
    }

    private void render() {
        col.removeAllViews();
        col.addView(Ui.titleView(this, getString(R.string.game_settings)));
        col.addView(Ui.textView(this, gameName, 14, Ui.TEXT2));
        col.addView(Ui.sectionView(this, getString(R.string.controls)));
        String def = Controls.defaultProfile(this);
        String profile = cfg.profile == null ? (def.isEmpty() ? getString(R.string.app_default) : getString(R.string.app_default_named, def))
                : cfg.profile.isEmpty() ? getString(R.string.profile_none_game_only) : cfg.profile;
        col.addView(Ui.row(this, getString(R.string.controller_profile), profile, null, v -> chooseProfile()));
        String gp = getString(cfg.gamepad == null ? R.string.from_game_default_on : cfg.gamepad ? R.string.on : R.string.off);
        col.addView(Ui.row(this, getString(R.string.virtual_gamepad), gp, null, v -> chooseGamepad()));
        String cur = getString(cfg.cursor == null ? R.string.auto_on_flash : cfg.cursor ? R.string.on : R.string.off);
        col.addView(Ui.row(this, getString(R.string.stick_cursor), cur + "\n" + getString(R.string.stick_cursor_hint), null, v -> chooseCursor()));
        if (pack != null) renderPatches();
        renderModules();
        col.addView(Ui.sectionView(this, getString(R.string.screen)));
        String or = getString(cfg.orientation == null ? R.string.from_game : Controls.ORIENT_LANDSCAPE.equals(cfg.orientation)
                ? R.string.landscape : Controls.ORIENT_PORTRAIT.equals(cfg.orientation) ? R.string.portrait : R.string.free);
        col.addView(Ui.row(this, getString(R.string.orientation), or, null, v -> chooseOrientation()));
        col.addView(Ui.sectionView(this, getString(R.string.save_heading)));
        File sv = Prefs.saveFile(this, path, gameName, gameKey);
        col.addView(Ui.row(this, getString(R.string.save_file), sv.getPath() + (sv.exists() ? "" : "\n" + getString(R.string.not_created_yet)), null, null));
        col.addView(Ui.row(this, getString(R.string.reset_defaults), getString(R.string.reset_defaults_desc), null, v -> {
            cfg = new Controls.GameConfig();
            save();
        }));
    }

    /** Patch pack: on/off and its options (each one a switch). */
    private void renderPatches() {
        col.addView(Ui.sectionView(this, getString(R.string.game_patches)));
        final boolean on = cfg.patches == null || cfg.patches.optBoolean(GamePatch.ON, true);
        col.addView(Ui.row(this, GamePatch.label(pack.opt("name")), getString(on ? R.string.patches_on : R.string.patches_off)
                + "\n" + getString(R.string.game_patches_hint), null, v -> setPatch(GamePatch.ON, !on)));
        if (!on) return;
        for (GamePatch.Option o : GamePatch.options(pack)) {
            final boolean v = cfg.patches != null && cfg.patches.has(o.id) ? cfg.patches.optBoolean(o.id) : o.def;
            int cat = GamePatch.categoryLabel(o.category);
            col.addView(Ui.row(this, o.label, (cat != 0 ? getString(cat) + " · " : "") + getString(v ? R.string.on : R.string.off),
                    null, x -> setPatch(o.id, !v)));
        }
    }

    /** Shared modules that applied to this game (GamePatch modules): one switch each. */
    private void renderModules() {
        List<String> seen = GamePatch.modulesSeen(this, gameKey);
        if (seen.isEmpty()) return;
        col.addView(Ui.sectionView(this, getString(R.string.game_modules)));
        boolean first = true;
        for (String id : seen) {
            GamePatch.Module m = GamePatch.module(this, id);
            if (m == null) continue;
            final boolean v = GamePatch.moduleOn(m, cfg.patches);
            int cat = GamePatch.categoryLabel(m.category);
            col.addView(Ui.row(this, m.name(), (cat != 0 ? getString(cat) + " · " : "") + getString(v ? R.string.on : R.string.off)
                    + (first ? "\n" + getString(R.string.game_modules_hint) : ""), null, x -> setPatch("module:" + id, !v)));
            first = false;
        }
    }

    private void setPatch(String id, boolean v) {
        try {
            if (cfg.patches == null) cfg.patches = new org.json.JSONObject();
            cfg.patches.put(id, v);
        } catch (org.json.JSONException ignored) { }
        save();
    }

    /** Flashpoint id of a game file (zips are named after it; otherwise its content.json). */
    static String flashpointId(String path) {
        if (path == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
                .matcher(new File(path).getName().toLowerCase(java.util.Locale.ROOT));
        if (m.find()) return m.group();
        if (!path.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) return null;
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(path)) {
            return Flashpoint.zipId(z);
        } catch (Exception e) {
            return null;
        }
    }

    private void save() {
        try {
            Controls.writeConfig(this, gameKey, cfg);
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.error_saving, String.valueOf(e)), Toast.LENGTH_LONG).show();
        }
        render();
    }

    private void chooseProfile() {
        final List<String> names = new ArrayList<>();
        names.add(getString(R.string.app_default));
        names.add(getString(R.string.profile_none_game_only));
        names.addAll(Controls.profiles(this));
        Ui.dialog(this).setTitle(R.string.controller_profile).setItems(names.toArray(new String[0]), (d, w) -> {
            cfg.profile = w == 0 ? null : w == 1 ? "" : names.get(w);
            save();
        }).show();
    }

    private void chooseGamepad() {
        String[] op = {getString(R.string.from_game_default_on), getString(R.string.on), getString(R.string.off)};
        Ui.dialog(this).setTitle(R.string.virtual_gamepad).setItems(op, (d, w) -> {
            cfg.gamepad = w == 0 ? null : w == 1;
            save();
        }).show();
    }

    private void chooseCursor() {
        String[] op = {getString(R.string.auto_on_flash), getString(R.string.on), getString(R.string.off)};
        Ui.dialog(this).setTitle(R.string.stick_cursor).setItems(op, (d, w) -> {
            cfg.cursor = w == 0 ? null : w == 1;
            save();
        }).show();
    }

    private void chooseOrientation() {
        String[] op = {getString(R.string.from_game), getString(R.string.free), getString(R.string.landscape), getString(R.string.portrait)};
        final String[] val = {null, Controls.ORIENT_FREE, Controls.ORIENT_LANDSCAPE, Controls.ORIENT_PORTRAIT};
        Ui.dialog(this).setTitle(R.string.orientation).setItems(op, (d, w) -> {
            cfg.orientation = val[w];
            save();
        }).show();
    }
}
