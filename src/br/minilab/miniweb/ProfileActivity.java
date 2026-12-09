package br.minilab.miniweb;

import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import org.json.JSONObject;

/** Editor of a controller profile: for each button, the key it presses in the game. */
public class ProfileActivity extends BaseActivity {
    private String original;
    private EditText name;
    private JSONObject keyboard;
    private LinearLayout lines;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        original = getIntent().getStringExtra("name");
        keyboard = original != null ? Controls.readProfile(this, original) : new JSONObject();

        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(Ui.BACKGROUND);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 16);
        col.setPadding(p, p, p, p * 2);
        s.addView(col);

        col.addView(Ui.titleView(this, getString(original == null ? R.string.profile_new : R.string.profile_edit)));
        col.addView(Ui.textView(this, getString(R.string.profile_name), 14, Ui.TEXT2));
        name = new EditText(this);
        name.setSingleLine(true);
        name.setInputType(InputType.TYPE_CLASS_TEXT);
        name.setTextColor(Ui.TEXT);
        name.setText(original != null ? original : getString(R.string.profile_default_name));
        name.setBackground(Ui.focusableBg(this, Ui.SURFACE, 12));
        name.setPadding(p, p / 2, p, p / 2);
        col.addView(name);
        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(0, p, 0, 0);
        Button suggest = Ui.button(this, getString(R.string.profile_suggestion), false);
        Button save = Ui.button(this, getString(R.string.save), true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = p;
        bar.addView(suggest);
        bar.addView(save, lp);
        col.addView(bar);
        col.addView(Ui.sectionView(this, getString(R.string.profile_button_to_key)));
        lines = new LinearLayout(this);
        lines.setOrientation(LinearLayout.VERTICAL);
        col.addView(lines);

        setContentView(s);

        suggest.setOnClickListener(v -> {
            try {
                keyboard = new JSONObject().put("DPAD_UP", "ArrowUp").put("DPAD_DOWN", "ArrowDown")
                        .put("DPAD_LEFT", "ArrowLeft").put("DPAD_RIGHT", "ArrowRight").put("A", "Z")
                        .put("B", "X").put("X", "C").put("Y", "V").put("START", "Enter").put("SELECT", "Escape");
            } catch (Exception ignored) { }
            render();
        });
        save.setOnClickListener(v -> save());
        render();
    }

    private void render() {
        lines.removeAllViews();
        for (final String bt : Controls.BUTTONS) {
            String t = keyboard.optString(bt, "");
            lines.addView(Ui.row(this, Controls.buttonLabel(this, bt), Controls.keyLabel(this, t), null, v -> chooseKey(bt)));
        }
    }

    private void chooseKey(final String bt) {
        String[] names = new String[Controls.KEYS.length];
        for (int i = 0; i < names.length; i++) names[i] = Controls.keyLabel(this, Controls.KEYS[i]);
        int current = java.util.Arrays.asList(Controls.KEYS).indexOf(keyboard.optString(bt, ""));
        Ui.dialog(this).setTitle(Controls.buttonLabel(this, bt)).setSingleChoiceItems(names, current, (d, w) -> {
            try {
                if (Controls.KEYS[w].isEmpty()) keyboard.remove(bt);
                else keyboard.put(bt, Controls.KEYS[w]);
            } catch (Exception ignored) { }
            d.dismiss();
            render();
        }).show();
    }

    private void save() {
        String n = Controls.safeFileName(name.getText().toString());
        if (n.isEmpty()) {
            Toast.makeText(this, getString(R.string.profile_needs_name), Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            if (original != null && !original.equals(n)) {
                Controls.deleteProfile(this, original);
                if (original.equals(Controls.defaultProfile(this))) Controls.setDefaultProfile(this, n);
            }
            Controls.writeProfile(this, n, keyboard);
            Toast.makeText(this, getString(R.string.profile_saved), Toast.LENGTH_SHORT).show();
            finish();
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.error_saving, String.valueOf(e)), Toast.LENGTH_LONG).show();
        }
    }
}
