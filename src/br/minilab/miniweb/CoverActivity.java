package br.minilab.miniweb;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridView;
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
 * Choose a game's cover: the screenshot (taken by the player) or one of the images inside the .web.
 * The chosen one is written to <data>/capas/<game key>.png.
 */
public class CoverActivity extends BaseActivity {
    private static final String PHOTO = "\u0000foto";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final List<String> items = new ArrayList<>();
    private File file;
    private String name, gameKey;
    private BaseAdapter adapter;
    private TextView statusText;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        name = getIntent().getStringExtra("name");
        gameKey = getIntent().getStringExtra("key");
        file = new File(getIntent().getStringExtra("path"));
        int p = Ui.dp(this, 16);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(Ui.BACKGROUND);
        col.setPadding(p, p, p, 0);
        col.addView(Ui.titleView(this, getString(R.string.cover_choose)));
        col.addView(Ui.textView(this, name, 14, Ui.TEXT2));

        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(0, p / 2, 0, p / 2);
        Button removeButton = Ui.button(this, getString(R.string.cover_use_automatic), false);
        Button newShot = Ui.button(this, getString(R.string.cover_new_screenshot), false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = p / 2;
        bar.addView(removeButton);
        bar.addView(newShot, lp);
        col.addView(bar);
        statusText = Ui.textView(this, getString(R.string.cover_searching), 13, Ui.TEXT2);
        col.addView(statusText);

        GridView grid = new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(Ui.dp(this, 120));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(Ui.dp(this, 8));
        grid.setVerticalSpacing(Ui.dp(this, 8));
        grid.setPadding(0, p / 2, 0, p);
        grid.setClipToPadding(false);
        grid.setSelector(android.R.color.transparent);
        grid.setDrawSelectorOnTop(false);
        adapter = new GameAdapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, v, pos, id) -> choose(items.get(pos)));
        col.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(col);

        removeButton.setOnClickListener(v -> {
            Library.chosenCover(this, gameKey).delete();
            Library.forgetCover(this, file);
            Toast.makeText(this, getString(R.string.cover_back_to_auto), Toast.LENGTH_SHORT).show();
            finish();
        });
        newShot.setOnClickListener(v -> {
            Library.screenshotFile(this, gameKey).delete();
            Library.forgetCover(this, file);
            Toast.makeText(this, getString(R.string.cover_new_shot_info), Toast.LENGTH_LONG).show();
            finish();
        });

        new Thread(() -> {
            final List<String> l = new ArrayList<>();
            if (Library.screenshotFile(this, gameKey).isFile()) l.add(PHOTO);
            l.addAll(Library.imagesInZip(file, 48, 120));
            ui.post(() -> {
                items.clear();
                items.addAll(l);
                adapter.notifyDataSetChanged();
                statusText.setText(getString(l.isEmpty() ? R.string.cover_no_images : R.string.cover_pick_hint));
            });
        }).start();
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    private byte[] bytes(String item) {
        if (PHOTO.equals(item)) {
            try {
                return Library.readBytes(new java.io.FileInputStream(Library.screenshotFile(this, gameKey)));
            } catch (Exception e) {
                return null;
            }
        }
        return Library.readFromZip(file, item);
    }

    private void choose(final String item) {
        new Thread(() -> {
            String error = null;
            try {
                Bitmap b = Library.thumbnail(bytes(item), 1024);
                if (b == null) throw new Exception("invalid image");
                Library.writePng(b, Library.chosenCover(this, gameKey), 512);
                Library.forgetCover(this, file);
            } catch (Exception e) {
                error = e.toString();
            }
            final String er = error;
            ui.post(() -> {
                Toast.makeText(this, er == null ? getString(R.string.cover_changed) : getString(R.string.error_generic, er), Toast.LENGTH_SHORT).show();
                if (er == null) finish();
            });
        }).start();
    }

    private class GameAdapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View v, ViewGroup parent) {
            Cell c = v instanceof Cell ? (Cell) v : new Cell();
            c.showMessage(items.get(pos));
            return c;
        }
    }

    private class Cell extends LinearLayout {
        final ImageView img;
        final TextView label;
        String current;

        Cell() {
            super(CoverActivity.this);
            setOrientation(VERTICAL);
            int p = Ui.dp(getContext(), 6);
            setPadding(p, p, p, p);
            setBackground(Ui.focusableBg(getContext(), Ui.SURFACE, 12));
            FrameLayout q = new FrameLayout(getContext()) {
                @Override
                protected void onMeasure(int w, int h) { super.onMeasure(w, w); }
            };
            img = new ImageView(getContext());
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            img.setBackgroundColor(Ui.SURFACE2);
            q.addView(img, new FrameLayout.LayoutParams(-1, -1));
            addView(q, new LayoutParams(-1, -2));
            label = Ui.textView(getContext(), "", 11, Ui.TEXT2);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.START);
            label.setGravity(Gravity.CENTER);
            addView(label);
        }

        void showMessage(final String item) {
            current = item;
            img.setImageDrawable(null);
            label.setText(PHOTO.equals(item) ? getString(R.string.screenshot) : item);
            executor.execute(() -> {
                final Bitmap b = Library.thumbnail(bytes(item), 240);
                ui.post(() -> { if (item.equals(current)) img.setImageBitmap(b); });
            });
        }
    }
}
