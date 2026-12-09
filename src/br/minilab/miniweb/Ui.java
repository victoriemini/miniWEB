package br.minilab.miniweb;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Colors, sizes and UI pieces built in code (no XML and no AndroidX). */
final class Ui {
    static final int BACKGROUND = Color.rgb(21, 19, 31);
    static final int SURFACE = Color.rgb(32, 29, 48);
    static final int SURFACE2 = Color.rgb(44, 40, 64);
    static final int ACCENT = Color.rgb(255, 102, 121);
    static final int TEXT = Color.WHITE;
    static final int TEXT2 = Color.rgb(184, 179, 201);

    private Ui() { }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /** Rounded background with an accent border when focused (gamepad navigation). */
    static Drawable focusableBg(Context c, int color, float radius) {
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(color);
        normal.setCornerRadius(dp(c, radius));
        GradientDrawable hasFocus = new GradientDrawable();
        hasFocus.setColor(color);
        hasFocus.setCornerRadius(dp(c, radius));
        hasFocus.setStroke(dp(c, 3), color == ACCENT ? TEXT : ACCENT);   // the coral button gets a white border
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, hasFocus);
        s.addState(new int[]{android.R.attr.state_selected}, hasFocus);
        s.addState(new int[]{}, normal);
        return new RippleDrawable(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), s, null);
    }

    static TextView textView(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    static TextView titleView(Context c, String s) {
        TextView t = textView(c, s, 22, TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView sectionView(Context c, String s) {
        TextView t = textView(c, s.toUpperCase(), 13, ACCENT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLetterSpacing(0.08f);
        t.setPadding(dp(c, 4), dp(c, 20), 0, dp(c, 6));
        return t;
    }

    static Button button(Context c, String s, boolean primary) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(primary ? Color.BLACK : TEXT);
        b.setBackground(focusableBg(c, primary ? ACCENT : SURFACE2, 12));
        b.setPadding(dp(c, 18), dp(c, 10), dp(c, 18), dp(c, 10));
        return b;
    }

    /** Square button with a text icon (glyph). */
    static Button iconButton(Context c, String glyph, String description) {
        Button b = new Button(c);
        b.setText(glyph);
        b.setTextSize(20);
        b.setTextColor(TEXT);
        b.setContentDescription(description);
        b.setBackground(focusableBg(c, SURFACE2, 12));
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48)));
        return b;
    }

    /** Settings row: title, subtitle and an optional view on the right. */
    static LinearLayout row(Context c, String titleView, String sub, View rightView, View.OnClickListener clickListener) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(dp(c, 16), dp(c, 12), dp(c, 12), dp(c, 12));
        l.setBackground(focusableBg(c, SURFACE, 12));
        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(textView(c, titleView, 16, TEXT));
        if (sub != null && !sub.isEmpty()) texts.addView(textView(c, sub, 13, TEXT2));
        l.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (rightView != null) l.addView(rightView);
        if (clickListener != null) {
            l.setFocusable(true);
            l.setClickable(true);
            l.setOnClickListener(clickListener);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(c, 6);
        l.setLayoutParams(lp);
        return l;
    }

    /** Large category button (emulator-settings style): icon, title and description. */
    static LinearLayout categoryRow(Context c, int iconRes, String titleView, String sub, View.OnClickListener clickListener) {
        LinearLayout l = row(c, titleView, sub, null, clickListener);
        l.setPadding(dp(c, 12), dp(c, 16), dp(c, 16), dp(c, 16));
        android.widget.ImageView ic = new android.widget.ImageView(c);
        ic.setImageResource(iconRes);
        ic.setImageTintList(ColorStateList.valueOf(ACCENT));
        ic.setPadding(dp(c, 12), dp(c, 12), dp(c, 12), dp(c, 12));
        l.addView(ic, 0, new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48)));
        ((TextView) ((LinearLayout) l.getChildAt(1)).getChildAt(0)).setTypeface(Typeface.DEFAULT_BOLD);
        return l;
    }

    static AlertDialog.Builder dialog(Activity a) {
        return new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }
}
