package br.minilab.miniweb;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Game page: cover, Play, favorite, settings, cover, trash, compatibility, "About" and details. */
public class GameActivity extends BaseActivity {
    private Library.Game game;
    private LinearLayout col;
    private Button play, starButton;
    private ImageView coverBackdrop, coverFront;
    private Library.Info info;
    private Flashpoint.Entry entry;   // Flashpoint catalog entry (store game), or null
    private org.json.JSONObject dbEntry;   // miniWEB-db entry (remaster, controls, engine), or null
    private boolean aboutExpanded = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String path = getIntent().getStringExtra("path");
        entry = Flashpoint.find(this, getIntent().getStringExtra("fpId"));
        File f = entry != null ? Flashpoint.file(this, entry.id) : path == null ? null : new File(path);
        if (f == null || (entry == null && !f.isFile())) {
            Toast.makeText(this, getString(R.string.game_file_not_found), Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        game = entry != null ? new Library.Game(f, entry) : new Library.Game(this, f, getIntent().getBooleanExtra("loose", false));
        dbEntry = GameDb.find(this, entry != null ? entry.id : GameDb.idOf(game.gameKey));
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(Ui.BACKGROUND);
        s.setFillViewport(true);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        s.addView(col);
        setContentView(s);
        render();
        play.requestFocus();
        new Thread(() -> {
            final Library.Info i = f.isFile() ? Library.readInfo(f) : Library.emptyInfo("Flash");
            final Bitmap bm = Library.cover(this, game, 512);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                info = i;
                if (bm != null) {
                    coverBackdrop.setImageBitmap(bm);
                    coverFront.setImageBitmap(bm);
                }
                renderDetails();
            });
        }).start();
    }

    @Override
    View defaultFocus() { return play; }

    @Override
    protected void onResume() {
        super.onResume();
        if (col != null && info != null) renderDetails();   // play time, settings and save may have changed
    }

    private LinearLayout details;

    private void render() {
        // banner: the cover enlarged and darkened behind; the sharp cover and the title in front
        FrameLayout banner = new FrameLayout(this);
        banner.setBackgroundColor(Ui.SURFACE2);
        coverBackdrop = new ImageView(this);
        coverBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        coverBackdrop.setAlpha(0.3f);
        banner.addView(coverBackdrop, new FrameLayout.LayoutParams(-1, -1));
        View gradient = new View(this);
        gradient.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.TRANSPARENT, Ui.BACKGROUND}));
        banner.addView(gradient, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout front = new LinearLayout(this);
        front.setGravity(Gravity.BOTTOM);
        int p = Ui.dp(this, 16);
        front.setPadding(p, Ui.dp(this, 40), p, p);
        FrameLayout frame = new FrameLayout(this);
        TextView initialLetter = Ui.textView(this, game.title.isEmpty() ? "?" : game.title.substring(0, 1).toUpperCase(), 40, Ui.ACCENT);
        initialLetter.setTypeface(Typeface.DEFAULT_BOLD);
        initialLetter.setGravity(Gravity.CENTER);
        frame.addView(initialLetter, new FrameLayout.LayoutParams(-1, -1));
        coverFront = new ImageView(this);
        coverFront.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(coverFront, new FrameLayout.LayoutParams(-1, -1));
        GradientDrawable fq = new GradientDrawable();
        fq.setColor(Ui.SURFACE);
        fq.setCornerRadius(Ui.dp(this, 16));
        frame.setBackground(fq);
        frame.setClipToOutline(true);
        front.addView(frame, new LinearLayout.LayoutParams(Ui.dp(this, 120), Ui.dp(this, 120)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(Ui.dp(this, 16), 0, 0, Ui.dp(this, 4));
        TextView titleView = Ui.titleView(this, game.title);
        titleView.setTextSize(24);
        titleView.setMaxLines(3);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(titleView);
        if (!game.tags.isEmpty()) texts.addView(Ui.textView(this, game.tags, 14, Ui.TEXT2));
        front.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        banner.addView(front, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        col.addView(banner, new LinearLayout.LayoutParams(-1, Ui.dp(this, 230)));

        // actions: Play (primary), favorite, settings, cover, trash
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setPadding(p, Ui.dp(this, 4), p, 0);
        play = Ui.button(this, getString(R.string.play_button), true);
        play.setTextSize(18);
        play.setOnClickListener(v -> { if (installed()) play(); else install(); });
        updatePlayButton();
        actions.addView(play, new LinearLayout.LayoutParams(0, Ui.dp(this, 56), 1));
        starButton = Ui.iconButton(this, "", getString(R.string.favorite));
        starButton.setOnClickListener(v -> {
            Prefs.setFavorite(this, game.gameKey, !Prefs.isFavorite(this, game.gameKey));
            updateStar();
        });
        updateStar();
        Button gearButton = Ui.iconButton(this, "⚙", getString(R.string.game_settings));
        gearButton.setOnClickListener(v -> openScreen(GameSettingsActivity.class));
        Button cap = Ui.iconButton(this, "🖼", getString(R.string.cover_choose));
        cap.setOnClickListener(v -> openScreen(CoverActivity.class));
        if (!installed()) cap.setVisibility(View.GONE);
        Button trashButton = Ui.iconButton(this, "🗑", getString(R.string.delete));
        trashButton.setOnClickListener(v -> showTrashMenu());
        for (Button bt : new Button[]{starButton, gearButton, cap, trashButton}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56));
            lp.leftMargin = Ui.dp(this, 8);
            actions.addView(bt, lp);
        }
        col.addView(actions);

        details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        details.setPadding(p, 0, p, p * 2);
        col.addView(details);
    }

    private boolean installed() { return game.file.isFile(); }

    private static String join(org.json.JSONArray a) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; a != null && i < a.length(); i++) b.append(i > 0 ? "; " : "").append(a.optString(i));
        return b.toString();
    }

    /** Text of a miniWEB-db controls status, or 0. */
    private static int controlsStatus(String s) {
        switch (s) {
            case "not-analyzed": return R.string.db_controls_not_analyzed;
            case "documented": return R.string.db_controls_documented;
            case "remapped": return R.string.db_controls_remapped;
            case "tested": return R.string.db_controls_tested;
            case "hard": return R.string.db_controls_hard;
            default: return 0;
        }
    }

    private void updatePlayButton() {
        play.setText(installed() ? getString(R.string.play_button)
                : getString(R.string.fp_install, formatSize(entry != null ? entry.size : 0)));
    }

    /** Store game: downloads the zip (progress on the button) and reopens the page installed. */
    private void install() {
        if (entry == null) return;
        if (Flashpoint.downloading()) {
            Toast.makeText(this, R.string.fp_one_at_a_time, Toast.LENGTH_LONG).show();
            return;
        }
        play.setEnabled(false);
        play.setText(getString(R.string.fp_downloading, 0));
        final Flashpoint.Entry e = entry;
        new Thread(() -> {
            String error = null;
            try {
                Flashpoint.install(this, e, (done, total) -> runOnUiThread(() ->
                        play.setText(getString(R.string.fp_downloading, (int) (done * 100 / Math.max(1, total))))));
            } catch (Exception ex) {
                error = ex.getMessage();
            }
            final String er = error;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                play.setEnabled(true);
                if (er == null) {
                    Toast.makeText(this, R.string.fp_installed, Toast.LENGTH_SHORT).show();
                    recreate();
                } else {
                    updatePlayButton();
                    Toast.makeText(this, getString(R.string.error_generic, er), Toast.LENGTH_LONG).show();
                }
            });
        }).start();
    }

    private void updateStar() {
        boolean isFav = Prefs.isFavorite(this, game.gameKey);
        starButton.setText(isFav ? "★" : "☆");
        starButton.setTextColor(isFav ? Ui.ACCENT : Ui.TEXT);
        starButton.setContentDescription(getString(isFav ? R.string.unfavorite : R.string.add_favorite));
    }

    /** Compatibility, "About" and details (they depend on the file read in the background). */
    private void renderDetails() {
        View focused = getCurrentFocus();
        boolean focusInDetails = focused != null && isInside(focused, details);
        details.removeAllViews();
        Controls.GameConfig cfg = Controls.readConfig(this, game.gameKey);

        details.addView(Ui.sectionView(this, getString(R.string.compatibility)));
        LinearLayout chips = new LinearLayout(this);
        boolean shockwave = entry != null ? "Shockwave".equals(entry.platform) : "Shockwave".equals(info.engine);
        String type = shockwave ? "Shockwave (DirPlayer)" : game.flash() || "Flash".equals(info.engine) ? "Flash (Ruffle)"
                : "HTML5" + (info.engine != null ? " · " + info.engine : "");
        chips.addView(chip(type));
        if (dbEntry != null && dbEntry.has("remaster")) chips.addView(chip(getString(R.string.db_remaster_chip)));
        boolean cursor = cfg.cursor != null ? cfg.cursor : info.cfg.has("cursor") ? info.cfg.optBoolean("cursor")
                : game.flash() || "Flash".equals(info.engine) || shockwave;
        boolean gamepad = cfg.gamepad != null ? cfg.gamepad : info.cfg.optBoolean("gamepad", true);
        if (cursor) chips.addView(chip(getString(R.string.stick_cursor)));
        String profile = cfg.profile == null ? Controls.defaultProfile(this) : cfg.profile;
        if (profile != null && !profile.isEmpty()) chips.addView(chip(getString(R.string.keyboard_profile, profile)));
        else if (info.cfg.has("teclado") || game.flash() || shockwave) chips.addView(chip(getString(R.string.keyboard_from_gamepad)));
        if (!game.flash() && !shockwave && gamepad) chips.addView(chip(getString(R.string.gamepad_api)));
        String or = cfg.orientation != null ? cfg.orientation : Controls.normalizeOrientation(Controls.optString(info.cfg, "orientation", "orientacao"));
        if (!or.isEmpty() && !or.equals(Controls.ORIENT_FREE) && !or.equals("free")) chips.addView(chip(getString(or.equals(Controls.ORIENT_PORTRAIT) || or.equals("portrait") ? R.string.portrait : R.string.landscape)));
        HorizontalScrollView scroller = new HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setFocusable(false);
        scroller.addView(chips);
        details.addView(scroller);

        String about = entry != null ? entry.description.trim() : Controls.optString(info.cfg, "description", "descricao").trim();
        if (!about.isEmpty()) {
            details.addView(Ui.sectionView(this, getString(R.string.about)));
            final TextView t = Ui.textView(this, about, 15, Ui.TEXT);
            t.setLineSpacing(0, 1.15f);
            LinearLayout box = Ui.row(this, getString(aboutExpanded ? R.string.collapse : R.string.expand), null, null, null);
            box.setOrientation(LinearLayout.VERTICAL);
            box.addView(t, 0);
            t.setPadding(0, 0, 0, Ui.dp(this, 6));
            t.setMaxLines(aboutExpanded ? Integer.MAX_VALUE : 4);
            t.setEllipsize(aboutExpanded ? null : TextUtils.TruncateAt.END);
            box.setFocusable(true);
            box.setClickable(true);
            box.setOnClickListener(v -> {
                aboutExpanded = !aboutExpanded;
                renderDetails();
            });
            details.addView(box);
        }

        details.addView(Ui.sectionView(this, getString(R.string.details)));
        List<String[]> l = new ArrayList<>();
        String author = entry != null ? entry.developer
                : info.cfg.has("developer") ? info.cfg.optString("developer") : Controls.optString(info.cfg, "author", "autor");
        if (!author.isEmpty()) l.add(new String[]{getString(R.string.developer), author});
        if (entry != null) {
            if (!entry.publisher.isEmpty()) l.add(new String[]{getString(R.string.publisher), entry.publisher});
            if (!entry.date.isEmpty()) l.add(new String[]{getString(R.string.release_date), entry.date});
            if (!entry.series.isEmpty()) l.add(new String[]{getString(R.string.series), entry.series});
            String fr = dbEntry != null && dbEntry.has("franchises") ? join(dbEntry.optJSONArray("franchises")) : entry.franchises;
            if (!fr.isEmpty()) l.add(new String[]{getString(R.string.franchises), fr});
            if (!entry.alternateTitles.isEmpty()) l.add(new String[]{getString(R.string.alternate_titles), entry.alternateTitles});
            if (!entry.playMode.isEmpty()) l.add(new String[]{getString(R.string.play_mode), entry.playMode});
            if (!entry.notes.isEmpty()) l.add(new String[]{getString(R.string.fp_notes), entry.notes.trim()});
            if (!entry.language.isEmpty()) l.add(new String[]{getString(R.string.language), entry.language});
            if (!entry.status.isEmpty() && !entry.status.equals("Playable")) l.add(new String[]{getString(R.string.status), entry.status});
            l.add(new String[]{getString(R.string.source), getString(R.string.fp_source)});
        }
        if (dbEntry != null) {
            org.json.JSONObject r = dbEntry.optJSONObject("remaster");
            if (r != null) l.add(new String[]{getString(R.string.db_remaster), getString(R.string.db_remaster_since, r.optString("since"))});
            org.json.JSONObject ctl = dbEntry.optJSONObject("controls");
            if (ctl != null) {
                int st = controlsStatus(ctl.optString("status"));
                if (st != 0) l.add(new String[]{getString(R.string.db_controls), getString(st)});
            }
            org.json.JSONObject en = dbEntry.optJSONObject("engine");
            if (en != null) l.add(new String[]{getString(R.string.db_engine), en.optString("name") + (en.has("language") ? " · " + en.optString("language") : "")});
        }
        long time = Prefs.playTime(this, game.gameKey);
        l.add(new String[]{getString(R.string.play_time), time < 60_000 ? getString(time == 0 ? R.string.never_played : R.string.under_a_minute) : formatDuration(this, time)});
        long lastPlayedAt = Prefs.lastPlayed(this, game.gameKey);
        DateFormat df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault());
        if (lastPlayedAt > 0) l.add(new String[]{getString(R.string.last_played), df.format(new Date(lastPlayedAt))});
        if (installed()) {
            l.add(new String[]{getString(R.string.size), formatSize(game.file.length()) + (info.fileCount > 1 ? " · " + getString(R.string.n_files, info.fileCount) : "")});
            l.add(new String[]{getString(R.string.modified), df.format(new Date(game.file.lastModified()))});
        } else if (entry != null) {
            l.add(new String[]{getString(R.string.download_size), formatSize(entry.size)});
        }
        File sv = Prefs.saveFile(this, game.file.getPath(), game.name, game.gameKey);
        l.add(new String[]{getString(R.string.save_heading), sv.isFile() ? formatSize(sv.length()) + " · " + sv.getPath() : getString(R.string.save_not_created)});
        if (installed()) l.add(new String[]{getString(R.string.file), game.file.getPath()});
        l.add(new String[]{getString(R.string.identity), game.gameKey});
        LinearLayout table = new LinearLayout(this);
        table.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable ft = new GradientDrawable();
        ft.setColor(Ui.SURFACE);
        ft.setCornerRadius(Ui.dp(this, 12));
        table.setBackground(ft);
        int p = Ui.dp(this, 14);
        table.setPadding(p, Ui.dp(this, 6), p, Ui.dp(this, 6));
        for (String[] pair : l) {
            LinearLayout row = new LinearLayout(this);
            row.setPadding(0, Ui.dp(this, 7), 0, Ui.dp(this, 7));
            TextView k = Ui.textView(this, pair[0], 14, Ui.TEXT2);
            row.addView(k, new LinearLayout.LayoutParams(Ui.dp(this, 130), -2));
            TextView v = Ui.textView(this, pair[1], 14, Ui.TEXT);
            row.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
            table.addView(row);
        }
        details.addView(table);
        if (focusInDetails) {
            View target = details.findFocus();
            if (target == null) play.requestFocus();
        }
    }

    private static boolean isInside(View v, View parent) {
        for (View x = v; x != null; x = x.getParent() instanceof View ? (View) x.getParent() : null) if (x == parent) return true;
        return false;
    }

    private TextView chip(String s) {
        TextView t = Ui.textView(this, s, 13, Ui.TEXT);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Ui.SURFACE2);
        g.setCornerRadius(Ui.dp(this, 16));
        t.setBackground(g);
        t.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = Ui.dp(this, 8);
        t.setLayoutParams(lp);
        return t;
    }

    static String formatDuration(android.content.Context c, long ms) {
        int min = (int) (ms / 60_000);
        if (min < 60) return c.getString(R.string.duration_min, min);
        return min % 60 == 0 ? c.getString(R.string.duration_h, min / 60) : c.getString(R.string.duration_h_min, min / 60, min % 60);
    }

    static String formatSize(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return Math.round(b / 1024.0) + " KB";
        return String.format(Locale.getDefault(), "%.1f MB", b / (1024.0 * 1024));
    }

    private void play() {
        Prefs.markPlayed(this, game.gameKey);
        Intent i = new Intent(this, PlayerActivity.class);
        i.putExtra("path", game.file.getPath());
        i.putExtra("fromLibrary", true);
        startActivity(i);
    }

    private void openScreen(Class<?> screen) {
        Intent i = new Intent(this, screen);
        i.putExtra("name", game.name);
        i.putExtra("key", game.gameKey);
        i.putExtra("path", game.file.getPath());
        startActivity(i);
    }

    private void showTrashMenu() {
        List<String> op = new ArrayList<>();
        op.add(getString(R.string.delete_save));
        if (game.loose) op.add(getString(R.string.remove_from_library));
        if (entry != null && installed()) op.add(getString(R.string.uninstall));
        Ui.dialog(this).setTitle(game.title).setItems(op.toArray(new String[0]), (d, w) -> {
            if (w == 0) deleteSave(this, game, () -> { if (info != null) renderDetails(); });
            else if (entry != null) {
                Ui.dialog(this).setTitle(R.string.uninstall_q).setMessage(getString(R.string.uninstall_msg, formatSize(game.file.length())))
                        .setPositiveButton(R.string.uninstall, (x, y) -> {
                            Flashpoint.uninstall(this, entry.id);
                            Toast.makeText(this, R.string.uninstalled, Toast.LENGTH_SHORT).show();
                            recreate();
                        })
                        .setNegativeButton(R.string.cancel, null).show();
            }
            else {
                List<String> looseList = Prefs.looseGames(this);
                looseList.remove(game.file.getPath());
                Prefs.setLooseGames(this, looseList);
                Toast.makeText(this, getString(R.string.removed_from_library), Toast.LENGTH_LONG).show();
                finish();
            }
        }).show();
    }

    /** Confirms and deletes the save file and the game data kept in the app (also used by the library). */
    static void deleteSave(BaseActivity a, Library.Game j, Runnable then) {
        final File f = Prefs.saveFile(a, j.file.getPath(), j.name, j.gameKey);
        Ui.dialog(a).setTitle(R.string.delete_save_q)
                .setMessage(a.getString(R.string.delete_save_msg, f.getPath()))
                .setPositiveButton(R.string.delete, (d, w) -> {
                    f.delete();
                    Prefs.sp(a).edit().putBoolean("limpar:" + j.gameKey, true).apply();
                    Toast.makeText(a, a.getString(R.string.save_deleted), Toast.LENGTH_SHORT).show();
                    if (then != null) then.run();
                })
                .setNegativeButton(R.string.cancel, null).show();
    }
}
