package br.minilab.miniweb;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/** Settings in pages: categories → Game folders, Controls, Saves, Advanced (language, paths, backup) and About. */
public class SettingsActivity extends BaseActivity {
    private LinearLayout list;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(Ui.BACKGROUND);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        s.setFocusable(false);
        list.setFocusable(false);
        list.setDescendantFocusability(LinearLayout.FOCUS_AFTER_DESCENDANTS);
        int p = Ui.dp(this, 16);
        list.setPadding(p, p, p, p * 2);
        s.addView(list);
        setContentView(s);
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private void add(View v) { list.addView(v); }

    private Button trashButton(View.OnClickListener l) {
        Button b = Ui.iconButton(this, "🗑", getString(R.string.remove));
        b.setOnClickListener(l);
        return b;
    }

    /** Which page to show: "" (categories), "folders", "controls", "saves", "advanced" or "about". */
    private String pageName() {
        String p = getIntent().getStringExtra("page");
        return p == null ? "" : p;
    }

    private void open(String pageName) {
        startActivity(new Intent(this, SettingsActivity.class).putExtra("page", pageName));
    }

    private void render() {
        list.removeAllViews();
        switch (pageName()) {
            case "folders": folders(); break;
            case "controls": controls(); break;
            case "saves": saves(); break;
            case "advanced": advanced(); break;
            case "about": aboutPage(); break;
            default: categories();
        }
        // the D-pad starts on the first clickable item
        list.post(() -> {
            for (int i = 0; i < list.getChildCount(); i++) {
                if (list.getChildAt(i).isFocusable()) { list.getChildAt(i).requestFocus(); break; }
            }
        });
    }

    private void categories() {
        add(Ui.titleView(this, getString(R.string.settings)));
        add(space());
        if (!Prefs.canReadFiles()) {
            add(Ui.categoryRow(this, R.drawable.ic_warning, getString(R.string.cat_access_denied), getString(R.string.tap_to_allow), v -> requestFileAccess()));
        }
        add(Ui.categoryRow(this, R.drawable.ic_folder, getString(R.string.game_folders), getString(R.string.cat_folders_desc), v -> open("folders")));
        add(Ui.categoryRow(this, R.drawable.ic_gamepad, getString(R.string.controls), getString(R.string.cat_controls_desc), v -> open("controls")));
        add(Ui.categoryRow(this, R.drawable.ic_save, getString(R.string.saves), getString(R.string.cat_saves_desc), v -> open("saves")));
        add(Ui.categoryRow(this, R.drawable.ic_settings, getString(R.string.advanced_settings), getString(R.string.cat_advanced_desc), v -> open("advanced")));
        add(Ui.categoryRow(this, R.drawable.ic_info, getString(R.string.about), getString(R.string.cat_about_desc), v -> open("about")));
    }

    private View space() {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, Ui.dp(this, 12)));
        return v;
    }

    private void folders() {
        add(Ui.titleView(this, getString(R.string.game_folders)));
        add(Ui.textView(this, getString(R.string.folders_desc), 13, Ui.TEXT2));
        add(Ui.sectionView(this, getString(R.string.folders)));
        final List<Prefs.Folder> ps = Prefs.folders(this);
        for (int i = 0; i < ps.size(); i++) {
            final int k = i;
            final Prefs.Folder folder = ps.get(i);
            add(Ui.row(this, folder.path, getString(folder.recursive ? R.string.searches_subfolders_tap : R.string.this_folder_only_tap),
                    trashButton(v -> confirm(getString(R.string.remove_folder_q), getString(R.string.remove_folder_msg, folder.path), () -> {
                        ps.remove(k);
                        Prefs.setFolders(this, ps);
                        render();
                    })),
                    v -> {
                        ps.set(k, new Prefs.Folder(folder.path, !folder.recursive));
                        Prefs.setFolders(this, ps);
                        render();
                    }));
        }
        add(Ui.row(this, getString(R.string.add_game_folder), null, null, v -> pickFolder(c ->
                Ui.dialog(this).setTitle(R.string.search_subfolders_q).setMessage(c)
                        .setPositiveButton(R.string.yes, (x, y) -> { Prefs.addFolder(this, c, true); render(); })
                        .setNegativeButton(R.string.no, (x, y) -> { Prefs.addFolder(this, c, false); render(); }).show())));

        add(Ui.sectionView(this, getString(R.string.loose_games)));
        final List<String> js = Prefs.looseGames(this);
        for (int i = 0; i < js.size(); i++) {
            final int k = i;
            final String j = js.get(i);
            add(Ui.row(this, new java.io.File(j).getName(), j, trashButton(v -> confirm(getString(R.string.remove_game_q),
                    getString(R.string.remove_game_msg, j), () -> { js.remove(k); Prefs.setLooseGames(this, js); render(); })), null));
        }
        add(Ui.row(this, getString(R.string.add_game_plus), null, null, v -> pickGameFile(c -> {
            if (!js.contains(c)) js.add(c);
            Prefs.setLooseGames(this, js);
            render();
        })));
    }

    private void controls() {
        add(Ui.titleView(this, getString(R.string.controls)));
        add(Ui.textView(this, getString(R.string.controls_desc), 13, Ui.TEXT2));
        add(space());
        String pp = Controls.defaultProfile(this);
        add(Ui.row(this, getString(R.string.default_profile), pp.isEmpty() ? getString(R.string.profile_none_game_only) : pp, null, v -> chooseDefaultProfile()));
        add(Ui.sectionView(this, getString(R.string.pad_mode)));
        final android.widget.TextView ph = Ui.textView(this, getString(Prefs.padHide(this) ? R.string.on : R.string.off), 15, Ui.ACCENT);
        add(Ui.row(this, getString(R.string.pad_hide), getString(R.string.pad_hide_desc), ph, v -> {
            Prefs.setPadHide(this, !Prefs.padHide(this));
            ph.setText(Prefs.padHide(this) ? R.string.on : R.string.off);
        }));
        add(Ui.sectionView(this, getString(R.string.profiles)));
        for (final String n : Controls.profiles(this)) {
            add(Ui.row(this, n, getString(R.string.tap_to_edit), trashButton(v -> confirm(getString(R.string.delete_profile_q), n, () -> {
                Controls.deleteProfile(this, n);
                if (n.equals(Controls.defaultProfile(this))) Controls.setDefaultProfile(this, "");
                render();
            })), v -> editProfile(n)));
        }
        add(Ui.row(this, getString(R.string.new_profile_plus), null, null, v -> editProfile(null)));
    }

    private void saves() {
        add(Ui.titleView(this, getString(R.string.saves)));
        add(Ui.textView(this, getString(R.string.saves_desc), 13, Ui.TEXT2));
        add(space());
        add(Ui.row(this, getString(R.string.where_saves), Prefs.saveDescription(this), null, v -> chooseSaveMode()));
    }

    private void advanced() {
        add(Ui.titleView(this, getString(R.string.advanced_settings)));
        add(Ui.sectionView(this, getString(R.string.general)));
        add(Ui.row(this, getString(R.string.language), languageName(Prefs.language(this)), null, v -> chooseLanguage()));
        final android.widget.TextView ce = Ui.textView(this, getString(Prefs.confirmExit(this) ? R.string.on : R.string.off), 15, Ui.ACCENT);
        add(Ui.row(this, getString(R.string.confirm_exit), getString(R.string.confirm_exit_desc), ce, v -> {
            Prefs.setConfirmExit(this, !Prefs.confirmExit(this));
            ce.setText(Prefs.confirmExit(this) ? R.string.on : R.string.off);
        }));
        add(Ui.sectionView(this, getString(R.string.updates)));
        final android.widget.TextView ua = Ui.textView(this, getString(Updater.auto(this) ? R.string.on : R.string.off), 15, Ui.ACCENT);
        add(Ui.row(this, getString(R.string.update_auto), getString(R.string.update_auto_desc), ua, v -> {
            Updater.setAuto(this, !Updater.auto(this));
            ua.setText(Updater.auto(this) ? R.string.on : R.string.off);
        }));
        final android.widget.TextView uc = Ui.textView(this, Updater.channelName(this, Updater.channel(this)), 15, Ui.ACCENT);
        add(Ui.row(this, getString(R.string.update_channel), getString(R.string.update_channel_desc), uc, v -> {
            final String[] ids = {Updater.NIGHTLY, Updater.STABLE};
            String[] names = {Updater.channelName(this, ids[0]), Updater.channelName(this, ids[1])};
            Ui.dialog(this).setTitle(R.string.update_channel).setSingleChoiceItems(names,
                    Updater.STABLE.equals(Updater.channel(this)) ? 1 : 0, (d, w) -> {
                        Updater.setChannel(this, ids[w]);
                        Prefs.sp(this).edit().remove("updateSkip").apply();
                        uc.setText(names[w]);
                        d.dismiss();
                    }).show();
        }));
        add(Ui.row(this, getString(R.string.update_check_now), getString(R.string.update_installed, Updater.installedVersion(this)), null,
                v -> Updater.checkNow(this)));
        add(Ui.sectionView(this, getString(R.string.custom_paths)));
        String dataFolder = Prefs.chosenDataDir(this);
        String path = Prefs.dataDir(this).getPath();
        add(Ui.row(this, getString(R.string.data_folder), (dataFolder.isEmpty() ? getString(R.string.data_default_path, path)
                : getString(R.string.save_custom, path)) + "\n" + getString(R.string.data_folder_desc), null, v -> chooseDataFolder()));
        add(Ui.row(this, getString(R.string.saves), Prefs.saveDescription(this), null, v -> chooseSaveMode()));
        add(Ui.sectionView(this, getString(R.string.covers)));
        add(Ui.row(this, getString(R.string.clear_cover_cache), getString(R.string.clear_cover_cache_desc), null, v -> {
            java.io.File[] fs = Prefs.coversDir(this).listFiles();
            if (fs != null) for (java.io.File f : fs) if (f.getName().matches("[0-9a-f]+_.*")) f.delete();
            android.widget.Toast.makeText(this, R.string.cache_cleared, android.widget.Toast.LENGTH_SHORT).show();
        }));
        add(Ui.sectionView(this, getString(R.string.backup)));
        add(Ui.row(this, getString(R.string.export_data), getString(R.string.export_data_desc, Backup.folder().getPath()), null, v -> exportData()));
        add(Ui.row(this, getString(R.string.import_data), getString(R.string.import_data_desc), null, v -> importData()));
        add(Ui.row(this, getString(R.string.rerun_setup), getString(R.string.rerun_setup_desc), null, v -> {
            startActivity(new Intent(this, SetupActivity.class));
            finishAffinity();
        }));
        add(Ui.sectionView(this, getString(R.string.debug_log)));
        DebugLog.init(this);
        final android.widget.TextView state = Ui.textView(this, getString(DebugLog.on() ? R.string.on : R.string.off), 15, Ui.ACCENT);
        add(Ui.row(this, getString(R.string.debug_log), getString(R.string.debug_log_desc), state, v -> {
            DebugLog.setOn(this, !DebugLog.on());
            state.setText(DebugLog.on() ? R.string.on : R.string.off);
        }));
        add(Ui.row(this, getString(R.string.debug_export), getString(R.string.debug_export_desc), null, v -> {
            try {
                java.io.File f = DebugLog.export(this);
                Ui.dialog(this).setTitle(R.string.debug_log).setMessage(getString(R.string.debug_exported, f.getPath()))
                        .setPositiveButton("OK", null).show();
            } catch (Exception ex) {
                android.widget.Toast.makeText(this, getString(R.string.error_generic, ex.getMessage()), android.widget.Toast.LENGTH_LONG).show();
            }
        }));
        add(Ui.row(this, getString(R.string.debug_clear), null, null, v -> {
            DebugLog.clear();
            android.widget.Toast.makeText(this, R.string.debug_cleared, android.widget.Toast.LENGTH_SHORT).show();
        }));
    }

    private void aboutPage() {
        add(Ui.titleView(this, getString(R.string.about)));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        logo.setAdjustViewBounds(true);
        logo.setFocusable(false);
        logo.setContentDescription("miniWEB");
        int pad = Ui.dp(this, 20);
        logo.setPadding(0, pad, 0, pad);
        add(logo, new LinearLayout.LayoutParams(Ui.dp(this, 260), -2));
        String date = "";
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                    .format(new Date(pi.lastUpdateTime));
        } catch (Exception ignored) { }
        add(Ui.row(this, getString(R.string.version), version() + "\n" + getString(R.string.installed_on, date), null, null));
        add(Ui.row(this, getString(R.string.source_code), getString(R.string.source_code_desc), null, v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/victoriemini/miniWEB")));
            } catch (Exception ignored) { }
        }));
        add(Ui.row(this, getString(R.string.credits), getString(R.string.credits_text) + "\n" + getString(R.string.credits_flashpoint), null, null));
        add(Ui.row(this, getString(R.string.how_it_works), getString(R.string.how_it_works_text), null, null));
    }

    private void add(View v, LinearLayout.LayoutParams lp) { list.addView(v, lp); }

    private void exportData() {
        new Thread(() -> {
            String msg;
            try {
                msg = getString(R.string.exported_to, Backup.exportData(this).getPath());
            } catch (Exception e) {
                msg = getString(R.string.export_failed, e.getMessage());
            }
            final String m = msg;
            runOnUiThread(() -> Ui.dialog(this).setTitle(R.string.backup).setMessage(m).setPositiveButton("OK", null).show());
        }).start();
    }

    private void importData() {
        if (!Backup.alreadyExists()) {
            Ui.dialog(this).setTitle(R.string.backup).setMessage(getString(R.string.no_backup_in, Backup.folder().getPath()))
                    .setPositiveButton("OK", null).show();
            return;
        }
        confirm(getString(R.string.import_q), getString(R.string.import_msg, Backup.folder().getPath()), () -> new Thread(() -> {
            String msg;
            try {
                Backup.importData(this);
                msg = getString(R.string.backup_imported);
            } catch (Exception e) {
                msg = getString(R.string.import_failed, e.getMessage());
            }
            final String m = msg;
            runOnUiThread(() -> Ui.dialog(this).setTitle(R.string.backup).setMessage(m)
                    .setPositiveButton("OK", (d, w) -> render()).show());
        }).start());
    }

    private String version() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return getString(R.string.version_build, pi.versionName, pi.versionCode);
        } catch (Exception e) {
            return "";
        }
    }

    // ---------------------------------------------------------------- actions

    private void confirm(String title, String msg, Runnable yes) {
        Ui.dialog(this).setTitle(title).setMessage(msg).setPositiveButton(R.string.yes, (d, w) -> yes.run())
                .setNegativeButton(R.string.cancel, null).show();
    }

    /** Language names are shown in their own language, as other apps do. */
    private String languageName(String code) {
        switch (code) {
            case "en": return "English";
            case "pt": return "Português";
            default: return getString(R.string.language_system);
        }
    }

    private void chooseLanguage() {
        final String[] codes = {"", "en", "pt"};
        String[] names = new String[codes.length];
        for (int i = 0; i < codes.length; i++) names[i] = languageName(codes[i]);
        int current = java.util.Arrays.asList(codes).indexOf(Prefs.language(this));
        Ui.dialog(this).setTitle(R.string.language).setSingleChoiceItems(names, Math.max(0, current), (d, w) -> {
            d.dismiss();
            if (codes[w].equals(Prefs.language(this))) return;
            Prefs.setLanguage(this, codes[w]);
            // restart the task so every screen picks up the new language
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        }).show();
    }

    private void chooseDataFolder() {
        String[] op = {getString(R.string.data_default_short), getString(R.string.custom_ellipsis)};
        Ui.dialog(this).setTitle(R.string.data_folder).setItems(op, (d, w) -> {
            if (w == 0) { Prefs.setDataDir(this, ""); render(); }
            else pickFolder(c -> { Prefs.setDataDir(this, c); render(); });
        }).show();
    }

    private void chooseSaveMode() {
        String[] op = {getString(R.string.save_mode_data), getString(R.string.save_next_to_game), getString(R.string.custom_folder_ellipsis)};
        Ui.dialog(this).setTitle(R.string.where_saves).setItems(op, (d, w) -> {
            if (w == 0) { Prefs.setSaveMode(this, Prefs.SAVE_DATA_FOLDER); render(); }
            else if (w == 1) { Prefs.setSaveMode(this, Prefs.SAVE_NEXT_TO_GAME); render(); }
            else pickFolder(c -> {
                Prefs.setCustomSaveDir(this, c);
                Prefs.setSaveMode(this, Prefs.SAVE_CUSTOM);
                render();
            });
        }).show();
    }

    private void chooseDefaultProfile() {
        final List<String> names = new ArrayList<>();
        names.add(getString(R.string.profile_none_game_only));
        names.addAll(Controls.profiles(this));
        Ui.dialog(this).setTitle(R.string.default_profile).setItems(names.toArray(new String[0]), (d, w) -> {
            Controls.setDefaultProfile(this, w == 0 ? "" : names.get(w));
            render();
        }).show();
    }

    private void editProfile(String name) {
        Intent i = new Intent(this, ProfileActivity.class);
        if (name != null) i.putExtra("name", name);
        startActivity(i);
    }
}
