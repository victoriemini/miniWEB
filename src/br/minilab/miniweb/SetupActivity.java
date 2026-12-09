package br.minilab.miniweb;

import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.List;

/** First-launch setup: file access, data folder, game folders and saves. */
public class SetupActivity extends BaseActivity {
    private static final int STEPS = 6;
    private int step = 0;
    private LinearLayout body;
    private Button goBack, nextItem;
    private TextView indicator;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BACKGROUND);
        int p = Ui.dp(this, 24);
        root.setPadding(p, p, p, p);

        indicator = Ui.textView(this, "", 13, Ui.TEXT2);
        root.addView(indicator);

        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.END);
        goBack = Ui.button(this, getString(R.string.back), false);
        nextItem = Ui.button(this, getString(R.string.next), true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = Ui.dp(this, 12);
        bar.addView(goBack);
        bar.addView(nextItem, lp);
        root.addView(bar);
        setContentView(root);

        goBack.setOnClickListener(v -> { if (step > 0) { step--; showStep(); } });
        nextItem.setOnClickListener(v -> {
            if (step < STEPS - 1) { step++; showStep(); }
            else finishSetup();
        });
        if (b != null) step = b.getInt("passo", 0);
        showStep();
    }

    @Override
    protected void onSaveInstanceState(Bundle o) {
        super.onSaveInstanceState(o);
        o.putInt("passo", step);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (body != null) showStep();   // refresh the permission state when coming back from settings
    }

    private void finishSetup() {
        Prefs.setSetupDone(this, true);
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
        finish();
    }

    private void showStep() {
        body.removeAllViews();
        primary = null;
        indicator.setText(getString(R.string.setup_step, step + 1, STEPS));
        goBack.setVisibility(step == 0 ? View.INVISIBLE : View.VISIBLE);
        nextItem.setText(getString(step == STEPS - 1 ? R.string.setup_start : R.string.next));
        switch (step) {
            case 0: welcome(); break;
            case 1: permission(); break;
            case 2: dataDir(); break;
            case 3: gameFolders(); break;
            case 4: saves(); break;
            default: ready(); break;
        }
        nextItem.requestFocus();
    }

    private View primary;

    @Override View defaultFocus() { return primary != null ? primary : nextItem; }

    private void add(View v) { body.addView(v); }

    private TextView paragraph(String s) {
        TextView t = Ui.textView(this, s, 16, Ui.TEXT2);
        t.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private void welcome() {
        add(Ui.titleView(this, getString(R.string.setup_welcome_title)));
        add(paragraph(getString(R.string.setup_welcome_1)));
        add(paragraph(getString(R.string.setup_welcome_2)));
    }

    private void permission() {
        add(Ui.titleView(this, getString(R.string.setup_access_title)));
        add(paragraph(getString(R.string.setup_access_1)));
        add(paragraph(getString(R.string.setup_access_2)));
        boolean ok = Prefs.canReadFiles();
        TextView st = Ui.textView(this, getString(ok ? R.string.setup_access_ok : R.string.setup_access_missing), 16,
                ok ? Ui.ACCENT : Ui.TEXT);
        st.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        add(st);
        if (!ok) {
            Button b = Ui.button(this, getString(R.string.setup_allow_access), true);
            b.setOnClickListener(v -> requestFileAccess());
            add(b);
        } else if (Backup.alreadyExists()) {
            // reinstall (e.g. signing key change): restores everything as it was and skips the rest
            add(paragraph(getString(R.string.setup_backup_found, Backup.folder().getPath())));
            Button r = Ui.button(this, getString(R.string.setup_restore_finish), true);
            r.setOnClickListener(v -> new Thread(() -> {
                String error = null;
                try {
                    Backup.importData(this);
                } catch (Exception e) {
                    error = e.getMessage();
                }
                final String er = error;
                runOnUiThread(() -> {
                    if (er == null) finishSetup();
                    else Ui.dialog(this).setTitle(R.string.backup).setMessage(getString(R.string.restore_failed, er))
                            .setPositiveButton("OK", null).show();
                });
            }).start());
            add(r);
            primary = r;
            r.post(r::requestFocus);
        }
    }

    private void dataDir() {
        add(Ui.titleView(this, getString(R.string.data_folder)));
        add(paragraph(getString(R.string.setup_data_desc)));
        final String current = Prefs.chosenDataDir(this);
        RadioGroup g = new RadioGroup(this);
        RadioButton defaultValue = radio(getString(R.string.data_default));
        RadioButton custom = radio(getString(R.string.data_custom_recommended) + (current.isEmpty() ? "" : "\n" + current));
        g.addView(defaultValue);
        g.addView(custom);
        (current.isEmpty() ? defaultValue : custom).setChecked(true);
        add(g);
        defaultValue.setOnClickListener(v -> { Prefs.setDataDir(this, ""); showStep(); });
        custom.setOnClickListener(v -> pickFolder(c -> { Prefs.setDataDir(this, c); showStep(); }));
        if (current.isEmpty() && Prefs.canReadFiles()) {
            File suggestion = new File(Environment.getExternalStorageDirectory(), "Games/emulators/miniWEB");
            if (suggestion.getParentFile() != null && suggestion.getParentFile().isDirectory()) {
                Button b = Ui.button(this, getString(R.string.use_path, suggestion.getPath()), false);
                b.setOnClickListener(v -> { suggestion.mkdirs(); Prefs.setDataDir(this, suggestion.getPath()); showStep(); });
                add(space());
                add(b);
            }
        }
    }

    private void gameFolders() {
        add(Ui.titleView(this, getString(R.string.game_folders)));
        add(paragraph(getString(R.string.setup_folders_desc)));
        final CheckBox sub = new CheckBox(this);
        sub.setText(R.string.search_subfolders);
        sub.setTextColor(Ui.TEXT);
        sub.setChecked(Prefs.sp(this).getBoolean("assistSub", true));
        sub.setOnCheckedChangeListener((v, c) -> Prefs.sp(this).edit().putBoolean("assistSub", c).apply());
        List<Prefs.Folder> ps = Prefs.folders(this);
        for (Prefs.Folder p : ps) {
            add(Ui.row(this, p.path, getString(p.recursive ? R.string.with_subfolders : R.string.this_folder_only), null, null));
        }
        if (ps.isEmpty()) add(paragraph(getString(R.string.no_folders)));
        add(sub);
        Button addFolderButton = Ui.button(this, getString(R.string.add_game_folder), true);
        addFolderButton.setOnClickListener(v -> pickFolder(c -> { Prefs.addFolder(this, c, sub.isChecked()); showStep(); }));
        add(addFolderButton);
        if (Prefs.canReadFiles()) {
            File suggestion = new File(Environment.getExternalStorageDirectory(), "Games/roms/web");
            boolean found = false;
            for (Prefs.Folder p : ps) if (p.path.equals(suggestion.getPath())) found = true;
            if (suggestion.isDirectory() && !found) {
                Button b = Ui.button(this, getString(R.string.use_path, suggestion.getPath()), false);
                b.setOnClickListener(v -> { Prefs.addFolder(this, suggestion.getPath(), sub.isChecked()); showStep(); });
                add(space());
                add(b);
            }
        }
    }

    private void saves() {
        add(Ui.titleView(this, getString(R.string.saves)));
        add(paragraph(getString(R.string.setup_saves_desc)));
        String m = Prefs.saveMode(this);
        RadioGroup g = new RadioGroup(this);
        RadioButton a = radio(getString(R.string.save_mode_data));
        RadioButton b = radio(getString(R.string.save_next_to_game));
        String pp = Prefs.customSaveDir(this);
        RadioButton c = radio(getString(R.string.custom) + (pp.isEmpty() ? "" : "\n" + pp));
        g.addView(a);
        g.addView(b);
        g.addView(c);
        (Prefs.SAVE_NEXT_TO_GAME.equals(m) ? b : Prefs.SAVE_CUSTOM.equals(m) ? c : a).setChecked(true);
        add(g);
        a.setOnClickListener(v -> { Prefs.setSaveMode(this, Prefs.SAVE_DATA_FOLDER); showStep(); });
        b.setOnClickListener(v -> { Prefs.setSaveMode(this, Prefs.SAVE_NEXT_TO_GAME); showStep(); });
        c.setOnClickListener(v -> pickFolder(chosenPath -> {
            Prefs.setCustomSaveDir(this, chosenPath);
            Prefs.setSaveMode(this, Prefs.SAVE_CUSTOM);
            showStep();
        }));
    }

    private void ready() {
        add(Ui.titleView(this, getString(R.string.setup_done)));
        add(paragraph(getString(R.string.setup_data_line, Prefs.dataDir(this).getPath())));
        add(paragraph(getString(R.string.setup_folders_line, Prefs.folders(this).size())));
        add(paragraph(getString(R.string.setup_saves_line, Prefs.saveDescription(this))));
        add(paragraph(getString(R.string.setup_tips)));
    }

    private RadioButton radio(String s) {
        RadioButton r = new RadioButton(this);
        r.setText(s);
        r.setTextColor(Ui.TEXT);
        r.setTextSize(16);
        r.setPadding(Ui.dp(this, 8), Ui.dp(this, 10), 0, Ui.dp(this, 10));
        return r;
    }

    private View space() {
        View v = new View(this);
        v.setLayoutParams(new ViewGroup.LayoutParams(1, Ui.dp(this, 8)));
        return v;
    }
}
