package br.minilab.miniweb;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Library: top bar (sort/filter sheet on the left, store bar, search, menu sheet on the right),
 * game grid and each game's page.
 */
public class MainActivity extends BaseActivity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final LruCache<String, Bitmap> covers = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private static boolean introShown = false;

    /** Store bar: keys and labels. Stores (itch.io...) join here when they exist. */
    private static final String[] TABS = {"discover", "library", "flashpoint"};
    private static final String[] SORT_KEYS = {"az", "za", "recentes", "novos"};
    private static final String[] VIEW_KEYS = {"grande", "pequena", "lista"};
    private String tabLabel(String key) {
        switch (key) {
            case "discover": return getString(R.string.tab_discover);
            case "flashpoint": return "Flashpoint";
            default: return getString(R.string.tab_library);
        }
    }

    /** Filters of the sort/filter sheet: show (all, favorites, installed) and format (all, flash, html5). */
    private String showFilter() { return Prefs.sp(this).getString("mostrar", "all"); }
    private String formatFilter() { return Prefs.sp(this).getString("formato", "all"); }

    private List<Library.Game> allGames = new ArrayList<>();
    private List<Library.Game> storeGames = new ArrayList<>();   // Flashpoint tab: the whole catalog (installed or not)
    private final List<Library.Game> visibleGames = new ArrayList<>();
    private GridView grid;
    private ScrollView discoverView;
    private LinearLayout discoverRows;
    private TextView emptyView;
    private View title;
    private LinearLayout notice, tabBar;
    private EditText search;
    private Button searchButton, closeSearchButton;
    private final List<TextView> tabButtons = new ArrayList<>();
    private String tab;
    private GameAdapter adapter;
    private int loadGen = 0;
    private boolean firstLoad = true;
    private TextView hints;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Prefs.setupDone(this)) {
            startActivity(new Intent(this, SetupActivity.class));
            finish();
            return;
        }
        tab = Prefs.sp(this).getString("tab", "discover");
        if (!java.util.Arrays.asList(TABS).contains(tab)) {
            // 0.12.0 had All/Favorites/Flash/HTML5 tabs: they are filters of the library now
            String show = tab.equals("favorites") ? "favorites" : "all";
            String format = tab.equals("flash") || tab.equals("html5") ? tab : "all";
            if (tab.equals("all") || tab.equals("favorites") || tab.equals("flash") || tab.equals("html5")) {
                Prefs.sp(this).edit().putString("mostrar", show).putString("formato", format).apply();
                tab = "library";
            } else tab = "discover";
        }
        FrameLayout screen = new FrameLayout(this);
        screen.setBackgroundColor(Ui.BACKGROUND);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 12);
        col.setPadding(p, p, p, 0);

        // top bar: sort/filter (left sheet), store bar (scrolls when it does not fit) or search, search, menu (right sheet)
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        Button filterButton = Ui.iconButton(this, "⇅", getString(R.string.sort_and_filter));
        bar.addView(filterButton, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        HorizontalScrollView tabScroller = new HorizontalScrollView(this);
        tabScroller.setHorizontalScrollBarEnabled(false);
        tabScroller.setFocusable(false);
        tabScroller.setFadingEdgeLength(Ui.dp(this, 16));
        tabScroller.setHorizontalFadingEdgeEnabled(true);
        tabBar = new LinearLayout(this);
        tabBar.setGravity(Gravity.CENTER_VERTICAL);
        for (String a : TABS) {
            TextView t = Ui.textView(this, tabLabel(a), 15, Ui.TEXT2);
            t.setTag(a);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
            t.setBackground(Ui.focusableBg(this, Ui.BACKGROUND, 18));
            t.setFocusable(true);
            t.setClickable(true);
            t.setOnClickListener(v -> selectTab((String) v.getTag()));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.leftMargin = Ui.dp(this, 6);
            tabBar.addView(t, lp);
            tabButtons.add(t);
        }
        tabScroller.addView(tabBar);
        title = tabScroller;
        LinearLayout.LayoutParams lpt = new LinearLayout.LayoutParams(0, -2, 1);
        lpt.leftMargin = Ui.dp(this, 2);
        bar.addView(title, lpt);
        search = new EditText(this);
        search.setHint(R.string.search_games);
        search.setSingleLine(true);
        search.setTextColor(Ui.TEXT);
        search.setHintTextColor(Ui.TEXT2);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setBackground(Ui.focusableBg(this, Ui.SURFACE, 12));
        search.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        search.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpb = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1);
        lpb.leftMargin = Ui.dp(this, 8);
        bar.addView(search, lpb);
        closeSearchButton = Ui.iconButton(this, "✕", getString(R.string.close_search));
        searchButton = Ui.iconButton(this, "🔍", getString(R.string.search));
        Button menu = Ui.iconButton(this, "☰", getString(R.string.menu));
        closeSearchButton.setVisibility(View.GONE);
        for (Button bt : new Button[]{closeSearchButton, searchButton, menu}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
            lp.leftMargin = Ui.dp(this, 8);
            bar.addView(bt, lp);
        }
        col.addView(bar);

        // permission notice
        notice = new LinearLayout(this);
        notice.setOrientation(LinearLayout.VERTICAL);
        notice.setPadding(0, Ui.dp(this, 10), 0, 0);
        Button allowButton = Ui.button(this, getString(R.string.allow_file_access_list), true);
        allowButton.setOnClickListener(v -> requestFileAccess());
        notice.addView(allowButton);
        col.addView(notice);

        FrameLayout contentFrame = new FrameLayout(this);
        grid = new GridView(this);
        grid.setVerticalSpacing(Ui.dp(this, 10));
        grid.setHorizontalSpacing(Ui.dp(this, 10));
        grid.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 80));
        grid.setClipToPadding(false);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grid.setDrawSelectorOnTop(false);
        grid.setFocusable(true);
        adapter = new GameAdapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, v, pos, id) -> openGamePage(visibleGames.get(pos)));
        grid.setOnItemLongClickListener((parent, v, pos, id) -> { showGameMenu(visibleGames.get(pos)); return true; });
        contentFrame.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        discoverView = new ScrollView(this);
        discoverView.setFocusable(false);
        discoverView.setClipToPadding(false);
        discoverView.setPadding(0, 0, 0, Ui.dp(this, 80));
        discoverRows = new LinearLayout(this);
        discoverRows.setOrientation(LinearLayout.VERTICAL);
        discoverView.addView(discoverRows);
        contentFrame.addView(discoverView, new FrameLayout.LayoutParams(-1, -1));
        emptyView = Ui.textView(this, "", 16, Ui.TEXT2);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(Ui.dp(this, 32), 0, Ui.dp(this, 32), 0);
        contentFrame.addView(emptyView, new FrameLayout.LayoutParams(-1, -1));
        col.addView(contentFrame, new LinearLayout.LayoutParams(-1, 0, 1));
        screen.addView(col, new FrameLayout.LayoutParams(-1, -1));

        hints = Ui.textView(this, "", 13, Ui.TEXT2);
        hints.setText(controllerHints());
        hints.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8));
        android.graphics.drawable.GradientDrawable fd = new android.graphics.drawable.GradientDrawable();
        fd.setColor(Ui.SURFACE);
        fd.setCornerRadius(Ui.dp(this, 20));
        hints.setBackground(fd);
        FrameLayout.LayoutParams lpd = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lpd.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 20));
        screen.addView(hints, lpd);

        setContentView(screen);
        if (!introShown) playIntro(screen);
        introShown = true;

        menu.setOnClickListener(v -> openDrawer());
        searchButton.setOnClickListener(v -> openSearch());
        closeSearchButton.setOnClickListener(v -> closeSearch());
        filterButton.setOnClickListener(v -> openFilterSheet());
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { applyFilter(); }
            public void afterTextChanged(Editable e) { }
        });
        applyViewMode();
        highlightTab();
    }

    // ---------------------------------------------------------------- tabs and search

    private void selectTab(String a) {
        if (a.equals("discover") && search.getVisibility() == View.VISIBLE) closeSearch();
        tab = a;
        Prefs.sp(this).edit().putString("tab", a).apply();
        highlightTab();
        applyFilter();
        for (TextView t : tabButtons) if (t.getTag().equals(a)) t.post(() -> t.requestRectangleOnScreen(
                new android.graphics.Rect(0, 0, t.getWidth(), t.getHeight())));   // keep the selected store visible
    }

    private void highlightTab() {
        for (TextView t : tabButtons) {
            boolean selected = t.getTag().equals(tab);
            t.setTextColor(selected ? Color.BLACK : Ui.TEXT2);
            t.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            t.setBackground(Ui.focusableBg(this, selected ? Ui.ACCENT : Ui.BACKGROUND, 18));
        }
    }

    private void updateTabCounts() {
        for (TextView t : tabButtons) {
            String k = (String) t.getTag();
            String name = tabLabel(k);
            if (k.equals("discover")) { t.setText(name); continue; }
            t.setText(name + " (" + (k.equals("flashpoint") ? storeGames.size() : allGames.size()) + ")");
        }
    }

    /** Does the game pass the filters of the sort/filter sheet? */
    private boolean matches(Library.Game j) {
        String show = showFilter(), format = formatFilter();
        if (show.equals("favorites") && !Prefs.isFavorite(this, j.gameKey)) return false;
        if (show.equals("installed") && !j.file.isFile()) return false;
        if (format.equals("flash") && !j.flash()) return false;
        return !format.equals("html5") || !j.flash();
    }

    private void openSearch() {
        title.setVisibility(View.GONE);
        searchButton.setVisibility(View.GONE);
        search.setVisibility(View.VISIBLE);
        closeSearchButton.setVisibility(View.VISIBLE);
        // search covers the whole library (or the whole store, in a store tab)
        if (tab.equals("discover")) { tab = "library"; highlightTab(); }
        search.requestFocus();
        ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(search, 0);
        applyFilter();
    }

    private void closeSearch() {
        search.setText("");
        ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.setVisibility(View.GONE);
        closeSearchButton.setVisibility(View.GONE);
        title.setVisibility(View.VISIBLE);
        searchButton.setVisibility(View.VISIBLE);
        searchButton.requestFocus();
    }

    @Override
    public void onBackPressed() {
        if (search != null && search.getVisibility() == View.VISIBLE) closeSearch();
        else super.onBackPressed();
    }

    // ---------------------------------------------------------------- drawer

    /** Side sheet (drawer) sliding in from the left or the right. */
    private android.app.Dialog sideSheet(View content, boolean left) {
        final android.app.Dialog d = new android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
        ScrollView s = new ScrollView(this);
        s.setFocusable(false);
        s.addView(content);
        s.setBackgroundColor(Ui.SURFACE);
        d.setContentView(s);
        int width = Math.min(Ui.dp(this, 320), getResources().getDisplayMetrics().widthPixels * 85 / 100);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setLayout(width, -1);
            w.setGravity(left ? Gravity.START : Gravity.END);
            w.setDimAmount(0.6f);
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        s.setTranslationX(left ? -width : width);
        s.animate().translationX(0).setDuration(180).start();
        d.setCanceledOnTouchOutside(true);
        d.show();
        return d;
    }

    interface Pick { void on(String key); }

    /**
     * A single-choice section of the sort/filter sheet: a ✓ marks the current option; choosing applies at once
     * (the sheet stays open). Returns the row of the current option.
     */
    private View choiceSection(LinearLayout parent, String name, String[] labels, String[] keys, String current, Pick pick) {
        parent.addView(Ui.sectionView(this, name));
        final List<TextView> checks = new ArrayList<>();
        View selected = null;
        for (int i = 0; i < keys.length; i++) {
            final int index = i;
            TextView check = Ui.textView(this, "✓", 18, Ui.ACCENT);
            check.setVisibility(keys[i].equals(current) ? View.VISIBLE : View.INVISIBLE);
            checks.add(check);
            LinearLayout row = Ui.row(this, labels[i], null, check, v -> {
                for (int k = 0; k < checks.size(); k++) checks.get(k).setVisibility(k == index ? View.VISIBLE : View.INVISIBLE);
                pick.on(keys[index]);
            });
            parent.addView(row);
            if (keys[i].equals(current) || selected == null && i == keys.length - 1) selected = row;
        }
        return selected;
    }

    /** Left sheet: sort, show (all, favorites, installed), format (Flash, HTML5) and view mode. */
    private void openFilterSheet() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 16);
        l.setPadding(p, Ui.dp(this, 20), p, p);
        l.addView(Ui.titleView(this, getString(R.string.sort_and_filter)));
        View first = choiceSection(l, getString(R.string.sort_by), sortNames(), SORT_KEYS, Prefs.sortOrder(this), k -> {
            Prefs.setSortOrder(this, k);
            Library.sortGames(this, allGames);
            Library.sortGames(this, storeGames);
            applyFilter();
        });
        choiceSection(l, getString(R.string.filter_show),
                new String[]{getString(R.string.tab_all), getString(R.string.tab_favorites), getString(R.string.filter_installed)},
                new String[]{"all", "favorites", "installed"}, showFilter(), k -> setFilter("mostrar", k));
        choiceSection(l, getString(R.string.filter_format), new String[]{getString(R.string.tab_all), "Flash", "HTML5"},
                new String[]{"all", "flash", "html5"}, formatFilter(), k -> setFilter("formato", k));
        choiceSection(l, getString(R.string.view_mode), viewNames(), VIEW_KEYS, Prefs.gridMode(this), k -> {
            Prefs.setGridMode(this, k);
            applyViewMode();
        });
        sideSheet(l, true);
        if (first != null) first.post(first::requestFocus);
    }

    private void setFilter(String pref, String value) {
        Prefs.sp(this).edit().putString(pref, value).apply();
        if (tab.equals("discover")) selectTab("library");   // Discover is not filtered: show the filtered library
        else applyFilter();
    }

    /** Right sheet: add games, settings, help, about. */
    private void openDrawer() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(Ui.SURFACE);
        int p = Ui.dp(this, 16);
        l.setPadding(p, Ui.dp(this, 24), p, p);
        LinearLayout headers = new LinearLayout(this);
        headers.setGravity(Gravity.CENTER_VERTICAL);
        headers.setPadding(Ui.dp(this, 4), 0, 0, Ui.dp(this, 16));
        ImageView ic = new ImageView(this);
        ic.setImageResource(R.mipmap.miniweb_coral);
        headers.addView(ic, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(Ui.dp(this, 12), 0, 0, 0);
        names.addView(logoView(), new LinearLayout.LayoutParams(-2, Ui.dp(this, 28)));
        String version = "";
        try { version = getString(R.string.version_n, getPackageManager().getPackageInfo(getPackageName(), 0).versionName); }
        catch (Exception ignored) { }
        names.addView(Ui.textView(this, version, 13, Ui.TEXT2));
        headers.addView(names);
        l.addView(headers);
        android.app.Dialog[] sheet = new android.app.Dialog[1];
        String[][] items = {{getString(R.string.add_games), "add"}, {getString(R.string.settings), ""},
                {getString(R.string.game_folders), "folders"},
                {getString(R.string.controls), "controls"}, {getString(R.string.saves_storage), "saves"},
                {getString(R.string.download_by_url), "url"}, {getString(R.string.help), "help"}, {getString(R.string.about), "about"}};
        View firstItem = null;
        for (String[] it : items) {
            LinearLayout row = Ui.row(this, it[0], null, null, v -> {
                sheet[0].dismiss();
                if (it[1].equals("add")) showAddDialog();
                else if (it[1].equals("url")) startActivity(new Intent(this, DownloadActivity.class));
                else if (it[1].equals("help")) showHelp();
                else {
                    Intent i = new Intent(this, SettingsActivity.class);
                    if (!it[1].isEmpty()) i.putExtra("page", it[1]);
                    startActivity(i);
                }
            });
            l.addView(row);
            if (firstItem == null) firstItem = row;
        }
        sheet[0] = sideSheet(l, false);
        final View f = firstItem;
        if (f != null) f.post(f::requestFocus);
    }

    /** The miniWEB logo (vector), left-aligned and scaled to the given height. */
    private ImageView logoView() {
        ImageView v = new ImageView(this);
        v.setImageResource(R.drawable.logo);
        v.setAdjustViewBounds(true);
        v.setContentDescription("miniWEB");
        v.setFocusable(false);
        return v;
    }

    private void showHelp() {
        Ui.dialog(this).setTitle(R.string.help)
                .setMessage(R.string.help_text)
                .setPositiveButton("OK", null).show();
    }

    /** Short opening animation (logo growing and fading out). */
    private void playIntro(FrameLayout screen) {
        final FrameLayout cover = new FrameLayout(this);
        cover.setBackgroundColor(Ui.BACKGROUND);
        cover.setClickable(true);
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.miniweb_coral);
        center.addView(logo, new LinearLayout.LayoutParams(Ui.dp(this, 120), Ui.dp(this, 120)));
        TextView name = Ui.textView(this, "miniWEB", 28, Ui.TEXT);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setGravity(Gravity.CENTER);
        center.addView(name);
        cover.addView(center, new FrameLayout.LayoutParams(-1, -1));
        screen.addView(cover, new FrameLayout.LayoutParams(-1, -1));
        logo.setScaleX(0.6f);
        logo.setScaleY(0.6f);
        logo.setAlpha(0f);
        name.setAlpha(0f);
        logo.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(450).start();
        name.animate().alpha(1f).setStartDelay(200).setDuration(350).start();
        cover.animate().alpha(0f).setStartDelay(1000).setDuration(300)
                .withEndAction(() -> screen.removeView(cover)).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (grid == null) return;
        notice.setVisibility(Prefs.canReadFiles() ? View.GONE : View.VISIBLE);
        hints.setVisibility(hasGamepad() ? View.VISIBLE : View.GONE);
        covers.evictAll();   // the cover may have changed (Choose cover, screenshot)
        load();
        Updater.autoCheck(this);
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    private void load() {
        final int thisLoad = ++loadGen;
        new Thread(() -> {
            List<Library.Game> l = Library.scan(this);
            Library.sortGames(this, l);
            java.util.Map<String, Library.Game> installed = new java.util.HashMap<>();
            for (Library.Game g : l) if (g.fpId != null) installed.put(g.fpId, g);
            List<Library.Game> store = new ArrayList<>();
            for (Flashpoint.Entry e : Flashpoint.catalog(this)) {
                Library.Game g = installed.get(e.id);
                store.add(g != null ? g : new Library.Game(Flashpoint.file(this, e.id), e));
            }
            Library.sortGames(this, store);
            ui.post(() -> {
                if (thisLoad != loadGen) return;
                allGames = l;
                storeGames = store;
                updateTabCounts();
                applyFilter();
                View f = getCurrentFocus();
                if (f == null || firstLoad) focusContent();   // start on a game, not on the menu
                firstLoad = false;
            });
        }).start();
    }

    private void focusContent() {
        if (tab.equals("discover") && discoverRows.getChildCount() > 0) {
            View v = discoverRows.findViewWithTag("card");
            if (v != null && v.requestFocus()) return;
        }
        if (!visibleGames.isEmpty() && grid.getVisibility() == View.VISIBLE && grid.requestFocus()) return;
        for (TextView t : tabButtons) if (t.getTag().equals(tab)) t.requestFocus();
    }

    private void applyFilter() {
        boolean desc = tab.equals("discover") && search.getVisibility() != View.VISIBLE;
        String q = Library.normalize(search.getText().toString().trim());
        visibleGames.clear();
        boolean store = tab.equals("flashpoint");
        for (Library.Game j : store ? storeGames : allGames) {
            if (matches(j) && (q.isEmpty() || j.searchKey.contains(q))) visibleGames.add(j);
        }
        adapter.notifyDataSetChanged();
        grid.setVisibility(desc ? View.GONE : View.VISIBLE);
        discoverView.setVisibility(desc ? View.VISIBLE : View.GONE);
        if (desc) renderDiscover();
        if (allGames.isEmpty() && !store) {
            emptyView.setText(Prefs.folders(this).isEmpty() && Prefs.looseGames(this).isEmpty()
                    ? getString(R.string.empty_no_games) : getString(R.string.empty_no_files));
            emptyView.setVisibility(View.VISIBLE);
        } else if (!desc && visibleGames.isEmpty()) {
            emptyView.setText(getString(!q.isEmpty() ? R.string.nothing_found : showFilter().equals("favorites")
                    ? R.string.empty_no_favorites : R.string.empty_tab));
            emptyView.setVisibility(View.VISIBLE);
        } else {
            emptyView.setVisibility(View.GONE);
        }
    }

    // ---------------------------------------------------------------- Discover

    /** Shelves: continue playing, favorites, most played, recently added, Flash. */
    private void renderDiscover() {
        View f = getCurrentFocus();
        Object focused = f != null && "card".equals(f.getTag()) ? f.getTag(R.id.miniweb_game) : null;
        discoverRows.removeAllViews();
        if (allGames.isEmpty()) return;
        List<Library.Game> recent = new ArrayList<>(), favorites = new ArrayList<>(), playedMap = new ArrayList<>(),
                newest = new ArrayList<>(allGames), flash = new ArrayList<>();
        for (Library.Game j : allGames) {
            if (Prefs.lastPlayed(this, j.gameKey) > 0) recent.add(j);
            if (Prefs.isFavorite(this, j.gameKey)) favorites.add(j);
            if (Prefs.playTime(this, j.gameKey) >= 60_000) playedMap.add(j);
            if (j.flash()) flash.add(j);
        }
        java.util.Collections.sort(recent, (x, y) -> Long.compare(Prefs.lastPlayed(this, y.gameKey), Prefs.lastPlayed(this, x.gameKey)));
        java.util.Collections.sort(playedMap, (x, y) -> Long.compare(Prefs.playTime(this, y.gameKey), Prefs.playTime(this, x.gameKey)));
        java.util.Collections.sort(newest, (x, y) -> Long.compare(y.file.lastModified(), x.file.lastModified()));
        addShelf(getString(R.string.shelf_continue), recent, focused);
        addShelf(getString(R.string.tab_favorites), favorites, focused);
        addShelf(getString(R.string.shelf_most_played), playedMap, focused);
        addShelf(getString(R.string.shelf_recently_added), newest, focused);
        if (flash.size() < allGames.size()) addShelf(getString(R.string.shelf_flash), flash, focused);
    }

    private void addShelf(String name, List<Library.Game> l, Object focused) {
        if (l.isEmpty()) return;
        discoverRows.addView(Ui.sectionView(this, name));
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        h.setFocusable(false);
        h.setClipToPadding(false);
        LinearLayout strip = new LinearLayout(this);
        int max = Math.min(l.size(), 15);
        for (int i = 0; i < max; i++) {
            final Library.Game j = l.get(i);
            Cell c = new Cell(false);
            c.title.setText(j.title);
            c.showCover(j);
            c.root.setTag("card");
            c.root.setTag(R.id.miniweb_game, j);
            c.root.setFocusable(true);
            c.root.setClickable(true);
            c.root.setOnClickListener(v -> openGamePage(j));
            c.root.setOnLongClickListener(v -> { showGameMenu(j); return true; });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 140), -2);
            lp.rightMargin = Ui.dp(this, 10);
            strip.addView(c.root, lp);
            if (focused != null && focused instanceof Library.Game && ((Library.Game) focused).gameKey.equals(j.gameKey)
                    && discoverRows.findFocus() == null) c.root.post(c.root::requestFocus);
        }
        h.addView(strip);
        discoverRows.addView(h);
    }

    private void openGamePage(Library.Game j) {
        Intent i = new Intent(this, GameActivity.class);
        i.putExtra("path", j.file.getPath());
        i.putExtra("loose", j.loose);
        if (j.fpId != null) i.putExtra("fpId", j.fpId);
        startActivity(i);
    }

    private void play(Library.Game j) {
        if (!j.file.isFile()) { openGamePage(j); return; }   // store game not installed yet: the page offers Install
        Prefs.markPlayed(this, j.gameKey);
        Intent i = new Intent(this, PlayerActivity.class);
        i.putExtra("path", j.file.getPath());
        i.putExtra("fromLibrary", true);
        startActivity(i);
    }

    // ---------------------------------------------------------------- gamepad

    /** Is a gamepad (or a handheld's built-in buttons) connected? */
    private static boolean hasGamepad() {
        for (int id : android.view.InputDevice.getDeviceIds()) {
            android.view.InputDevice d = android.view.InputDevice.getDevice(id);
            if (d == null || d.isVirtual()) continue;
            int s = d.getSources();
            if ((s & android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD
                    || (s & android.view.InputDevice.SOURCE_JOYSTICK) == android.view.InputDevice.SOURCE_JOYSTICK) return true;
        }
        return false;
    }

    private CharSequence controllerHints() {
        String[][] d = {{"A", getString(R.string.hint_open)}, {"Y", getString(R.string.hint_options)}, {"X", getString(R.string.search)},
                {"L/R", getString(R.string.hint_tabs)}, {"Start", getString(R.string.settings)}};
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        for (String[] pair : d) {
            if (sb.length() > 0) sb.append("    ");
            int i = sb.length();
            sb.append(pair[0]);
            sb.setSpan(new android.text.style.ForegroundColorSpan(Ui.ACCENT), i, sb.length(), 0);
            sb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), i, sb.length(), 0);
            sb.append(" ").append(pair[1]);
        }
        return sb;
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        int k = e.getKeyCode();
        boolean shortcut = k == android.view.KeyEvent.KEYCODE_BUTTON_Y || k == android.view.KeyEvent.KEYCODE_BUTTON_X
                || k == android.view.KeyEvent.KEYCODE_BUTTON_START || k == android.view.KeyEvent.KEYCODE_BUTTON_SELECT
                || k == android.view.KeyEvent.KEYCODE_BUTTON_L1 || k == android.view.KeyEvent.KEYCODE_BUTTON_R1;
        if (!shortcut || grid == null) return super.dispatchKeyEvent(e);
        if (e.getAction() != android.view.KeyEvent.ACTION_UP) return true;
        switch (k) {
            case android.view.KeyEvent.KEYCODE_BUTTON_Y: {
                Library.Game j = focusedGame();
                if (j != null) showGameMenu(j);
                break;
            }
            case android.view.KeyEvent.KEYCODE_BUTTON_X:
                openSearch();
                break;
            case android.view.KeyEvent.KEYCODE_BUTTON_START:
                startActivity(new Intent(this, SettingsActivity.class));
                break;
            case android.view.KeyEvent.KEYCODE_BUTTON_SELECT:
                openFilterSheet();
                break;
            default: {
                // L1/R1: previous/next tab
                int current = 0;
                for (int i = 0; i < TABS.length; i++) if (TABS[i].equals(tab)) current = i;
                int target = (current + (k == android.view.KeyEvent.KEYCODE_BUTTON_L1 ? TABS.length - 1 : 1)) % TABS.length;
                selectTab(TABS[target]);
                focusContent();
            }
        }
        return true;
    }

    /** The game under focus: Discover card or grid item. */
    private Library.Game focusedGame() {
        View f = getCurrentFocus();
        if (f != null && f.getTag(R.id.miniweb_game) instanceof Library.Game) return (Library.Game) f.getTag(R.id.miniweb_game);
        if (f == grid) {
            int pos = grid.getSelectedItemPosition();
            if (pos >= 0 && pos < visibleGames.size()) return visibleGames.get(pos);
        }
        return null;
    }

    // ---------------------------------------------------------------- menus

    private String[] sortNames() {
        return new String[]{getString(R.string.sort_name_az), getString(R.string.sort_name_za), getString(R.string.sort_recent),
                getString(R.string.shelf_recently_added)};
    }

    private String[] viewNames() {
        return new String[]{getString(R.string.view_large), getString(R.string.view_small), getString(R.string.view_list)};
    }

    private void showAddDialog() {
        String[] op = {getString(R.string.add_folder), getString(R.string.add_file), getString(R.string.add_by_url)};
        Ui.dialog(this).setTitle(R.string.add).setItems(op, (d, w) -> {
            if (w == 0) {
                pickFolder(c -> Ui.dialog(this).setTitle(R.string.search_subfolders_q)
                        .setMessage(c)
                        .setPositiveButton(R.string.yes, (x, y) -> { Prefs.addFolder(this, c, true); load(); })
                        .setNegativeButton(R.string.no, (x, y) -> { Prefs.addFolder(this, c, false); load(); })
                        .show());
            } else if (w == 2) {
                startActivity(new Intent(this, DownloadActivity.class));
            } else {
                pickGameFile(c -> {
                    List<String> l = Prefs.looseGames(this);
                    if (!l.contains(c)) l.add(c);
                    Prefs.setLooseGames(this, l);
                    load();
                });
            }
        }).show();
    }

    private void showGameMenu(final Library.Game j) {
        final boolean fav = Prefs.isFavorite(this, j.gameKey);
        final List<Integer> ids = new ArrayList<>(java.util.Arrays.asList(R.string.play, R.string.game_page,
                fav ? R.string.unfavorite : R.string.add_favorite, R.string.game_settings, R.string.cover_choose, R.string.delete_save));
        if (j.loose) ids.add(R.string.remove_from_library);
        String[] op = new String[ids.size()];
        for (int i = 0; i < op.length; i++) op[i] = getString(ids.get(i));
        Ui.dialog(this).setTitle(j.title).setItems(op, (d, w) -> {
            int id = ids.get(w);
            if (id == R.string.play) play(j);
            else if (id == R.string.game_page) openGamePage(j);
            else if (id == R.string.add_favorite || id == R.string.unfavorite) {
                Prefs.setFavorite(this, j.gameKey, !fav);
                updateTabCounts();
                applyFilter();
            } else if (id == R.string.game_settings || id == R.string.cover_choose) {
                Intent i = new Intent(this, id == R.string.game_settings ? GameSettingsActivity.class : CoverActivity.class);
                i.putExtra("name", j.name);
                i.putExtra("key", j.gameKey);
                i.putExtra("path", j.file.getPath());
                startActivity(i);
            } else if (id == R.string.delete_save) GameActivity.deleteSave(this, j, null);
            else if (id == R.string.remove_from_library) {
                List<String> l = Prefs.looseGames(this);
                l.remove(j.file.getPath());
                Prefs.setLooseGames(this, l);
                load();
            }
        }).show();
    }

    // ---------------------------------------------------------------- grid

    private void applyViewMode() {
        String m = Prefs.gridMode(this);
        if (m.equals("lista")) {
            grid.setNumColumns(1);
        } else {
            grid.setNumColumns(GridView.AUTO_FIT);
            grid.setColumnWidth(Ui.dp(this, m.equals("pequena") ? 104 : 150));
        }
        adapter.notifyDataSetChanged();
    }

    private class GameAdapter extends BaseAdapter {
        public int getCount() { return visibleGames.size(); }
        public Object getItem(int i) { return visibleGames.get(i); }
        public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View recycled, ViewGroup parent) {
            boolean list = Prefs.gridMode(MainActivity.this).equals("lista");
            Cell c = recycled != null && recycled.getTag() instanceof Cell && ((Cell) recycled.getTag()).list == list
                    ? (Cell) recycled.getTag() : new Cell(list);
            Library.Game j = visibleGames.get(pos);
            if (!j.title.contentEquals(c.title.getText())) c.title.setText(j.title);
            c.showCover(j);
            return c.root;
        }
    }

    private class Cell {
        final boolean list;
        final LinearLayout root;
        final ImageView img;
        final TextView initialLetter, title;
        String gameKey;

        Cell(boolean list) {
            this.list = list;
            root = new LinearLayout(MainActivity.this);
            root.setOrientation(list ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            root.setGravity(list ? Gravity.CENTER_VERTICAL : Gravity.CENTER_HORIZONTAL);
            int p = Ui.dp(MainActivity.this, 8);
            root.setPadding(p, p, p, p);
            root.setBackground(Ui.focusableBg(MainActivity.this, Ui.SURFACE, 14));
            FrameLayout frame = new FrameLayout(MainActivity.this);
            img = new ImageView(MainActivity.this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setClipToOutline(true);
            initialLetter = Ui.textView(MainActivity.this, "", list ? 22 : 34, Ui.ACCENT);
            initialLetter.setGravity(Gravity.CENTER);
            initialLetter.setTypeface(Typeface.DEFAULT_BOLD);
            initialLetter.setBackgroundColor(Ui.SURFACE2);
            frame.addView(initialLetter, new FrameLayout.LayoutParams(-1, -1));
            frame.addView(img, new FrameLayout.LayoutParams(-1, -1));
            LinearLayout texts = new LinearLayout(MainActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            // single line; a long title scrolls left and back (marquee)
            title = new MarqueeText(MainActivity.this);
            title.setTextSize(list ? 16 : 14);
            title.setTextColor(Ui.TEXT);
            if (!list) title.setGravity(Gravity.CENTER_HORIZONTAL);
            texts.addView(title, new LinearLayout.LayoutParams(-1, -2));
            if (list) {
                int t = Ui.dp(MainActivity.this, 64);
                root.addView(frame, new LinearLayout.LayoutParams(t, t));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                lp.leftMargin = Ui.dp(MainActivity.this, 12);
                root.addView(texts, lp);
            } else {
                root.addView(new SquareFrame(frame), new LinearLayout.LayoutParams(-1, -2));
                texts.setPadding(0, Ui.dp(MainActivity.this, 6), 0, 0);
                root.addView(texts, new LinearLayout.LayoutParams(-1, -2));
            }
            root.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
            root.setTag(this);
        }

        void showCover(final Library.Game j) {
            final String k = j.file.getPath();
            gameKey = k;
            initialLetter.setText(j.title.isEmpty() ? "?" : j.title.substring(0, 1).toUpperCase());
            // Flashpoint logos are wide: whole logo on a plain background instead of a crop
            img.setScaleType(j.fpId != null ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
            Bitmap b = covers.get(k);
            img.setImageBitmap(b);
            initialLetter.setTextColor(b != null ? 0 : Ui.ACCENT);
            if (b != null) return;
            executor.execute(() -> {
                Bitmap bm = Library.cover(MainActivity.this, j, 320);
                if (bm == null) return;
                covers.put(k, bm);
                ui.post(() -> { if (k.equals(gameKey)) { img.setImageBitmap(bm); initialLetter.setTextColor(0); } });
            });
        }
    }

    /** Single-line text that scrolls by itself when it does not fit (no focus needed). */
    private static class MarqueeText extends TextView {
        MarqueeText(android.content.Context c) {
            super(c);
            setSingleLine(true);
            setHorizontallyScrolling(true);
            setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
            setMarqueeRepeatLimit(-1);
            setHorizontalFadingEdgeEnabled(true);
            setFocusable(false);
        }

        // Android's marquee only runs on focused or selected text; this one pretends to be always focused
        @Override public boolean isFocused() { return true; }
        @Override protected void onFocusChanged(boolean f, int d, android.graphics.Rect r) { if (f) super.onFocusChanged(f, d, r); }
        @Override public void onWindowFocusChanged(boolean f) { if (f) super.onWindowFocusChanged(f); }
    }

    /** Square frame (width = height) for the grid covers. */
    private static class SquareFrame extends FrameLayout {
        SquareFrame(View child) {
            super(child.getContext());
            addView(child, new LayoutParams(-1, -1));
        }

        @Override
        protected void onMeasure(int w, int h) {
            super.onMeasure(w, w);
        }
    }
}
