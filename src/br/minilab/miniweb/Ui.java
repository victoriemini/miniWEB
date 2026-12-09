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

/** Cores, medidas e peças de interface feitas em código (sem XML e sem AndroidX). */
final class Ui {
    static final int FUNDO = Color.rgb(21, 19, 31);
    static final int SUPERFICIE = Color.rgb(32, 29, 48);
    static final int SUPERFICIE2 = Color.rgb(44, 40, 64);
    static final int DESTAQUE = Color.rgb(255, 102, 121);
    static final int TEXTO = Color.WHITE;
    static final int TEXTO2 = Color.rgb(184, 179, 201);

    private Ui() { }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /** Fundo arredondado com borda de destaque quando tem foco (navegação pelo controle). */
    static Drawable fundoFocavel(Context c, int cor, float raio) {
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(cor);
        normal.setCornerRadius(dp(c, raio));
        GradientDrawable foco = new GradientDrawable();
        foco.setColor(cor);
        foco.setCornerRadius(dp(c, raio));
        foco.setStroke(dp(c, 3), cor == DESTAQUE ? TEXTO : DESTAQUE);   // botão coral ganha borda branca
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, foco);
        s.addState(new int[]{android.R.attr.state_selected}, foco);
        s.addState(new int[]{}, normal);
        return new RippleDrawable(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), s, null);
    }

    static TextView texto(Context c, String s, float sp, int cor) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(cor);
        return t;
    }

    static TextView titulo(Context c, String s) {
        TextView t = texto(c, s, 22, TEXTO);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView secao(Context c, String s) {
        TextView t = texto(c, s.toUpperCase(), 13, DESTAQUE);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLetterSpacing(0.08f);
        t.setPadding(dp(c, 4), dp(c, 20), 0, dp(c, 6));
        return t;
    }

    static Button botao(Context c, String s, boolean principal) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(principal ? Color.BLACK : TEXTO);
        b.setBackground(fundoFocavel(c, principal ? DESTAQUE : SUPERFICIE2, 12));
        b.setPadding(dp(c, 18), dp(c, 10), dp(c, 18), dp(c, 10));
        return b;
    }

    /** Botão quadrado com um ícone em texto (glifo). */
    static Button icone(Context c, String glifo, String descricao) {
        Button b = new Button(c);
        b.setText(glifo);
        b.setTextSize(20);
        b.setTextColor(TEXTO);
        b.setContentDescription(descricao);
        b.setBackground(fundoFocavel(c, SUPERFICIE2, 12));
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48)));
        return b;
    }

    /** Linha de configuração: título, subtítulo e um botão opcional à direita. */
    static LinearLayout linha(Context c, String tit, String sub, View direita, View.OnClickListener clique) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(dp(c, 16), dp(c, 12), dp(c, 12), dp(c, 12));
        l.setBackground(fundoFocavel(c, SUPERFICIE, 12));
        LinearLayout textos = new LinearLayout(c);
        textos.setOrientation(LinearLayout.VERTICAL);
        textos.addView(texto(c, tit, 16, TEXTO));
        if (sub != null && !sub.isEmpty()) textos.addView(texto(c, sub, 13, TEXTO2));
        l.addView(textos, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (direita != null) l.addView(direita);
        if (clique != null) {
            l.setFocusable(true);
            l.setClickable(true);
            l.setOnClickListener(clique);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(c, 6);
        l.setLayoutParams(lp);
        return l;
    }

    /** Botão grande de categoria (estilo das configurações de emuladores): ícone, título e descrição. */
    static LinearLayout categoria(Context c, int icone, String tit, String sub, View.OnClickListener clique) {
        LinearLayout l = linha(c, tit, sub, null, clique);
        l.setPadding(dp(c, 12), dp(c, 16), dp(c, 16), dp(c, 16));
        android.widget.ImageView ic = new android.widget.ImageView(c);
        ic.setImageResource(icone);
        ic.setImageTintList(ColorStateList.valueOf(DESTAQUE));
        ic.setPadding(dp(c, 12), dp(c, 12), dp(c, 12), dp(c, 12));
        l.addView(ic, 0, new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48)));
        ((TextView) ((LinearLayout) l.getChildAt(1)).getChildAt(0)).setTypeface(Typeface.DEFAULT_BOLD);
        return l;
    }

    static AlertDialog.Builder dialogo(Activity a) {
        return new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }
}
