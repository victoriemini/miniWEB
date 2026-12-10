package br.minilab.miniweb;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;

/** Base of the app screens: dark theme, folder/file picker and the file access request. */
abstract class BaseActivity extends Activity {
    interface PathCallback { void receive(String path); }

    private static final int REQ_FOLDER = 101, REQ_FILE = 102;
    private PathCallback callback;

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Prefs.withLanguage(base));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        DebugLog.init(this);   // crash reports for every screen
        getWindow().setStatusBarColor(Ui.BACKGROUND);
        getWindow().setNavigationBarColor(Ui.BACKGROUND);
    }

    /** Where focus goes when the gamepad is used and nothing is focused (e.g. the main button of the screen). */
    android.view.View defaultFocus() { return null; }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        int k = e.getKeyCode();
        android.view.View current = getCurrentFocus();
        // no focus, or focus on a container (e.g. ScrollView) that does nothing with A
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN
                && (current == null || (!current.isClickable() && !(current instanceof android.widget.AbsListView)))
                && (k == android.view.KeyEvent.KEYCODE_BUTTON_A || k == android.view.KeyEvent.KEYCODE_DPAD_CENTER
                || k == android.view.KeyEvent.KEYCODE_ENTER)) {
            android.view.View target = defaultFocus();
            if (target == null || !target.isShown() || !target.requestFocus()) getWindow().getDecorView().requestFocus();
        }
        return super.dispatchKeyEvent(e);
    }

    void pickFolder(PathCallback r) {
        callback = r;
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_FOLDER);
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.err_no_folder_picker), Toast.LENGTH_LONG).show();
        }
    }

    void pickGameFile(PathCallback r) {
        callback = r;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try {
            startActivityForResult(i, REQ_FILE);
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.err_no_file_picker), Toast.LENGTH_LONG).show();
        }
    }

    void requestFileAccess() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Exception ignored) { }
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null || callback == null) return;
        String path = req == REQ_FOLDER ? Prefs.pathFromTree(data.getData())
                : Prefs.pathFromDocument(data.getData());
        if (path == null) {
            Toast.makeText(this, getString(R.string.err_pick_storage),
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (req == REQ_FILE && !Library.isGame(path)) {
            Toast.makeText(this, getString(R.string.err_pick_game_file), Toast.LENGTH_LONG).show();
            return;
        }
        PathCallback r = callback;
        callback = null;
        r.receive(path);
    }
}
