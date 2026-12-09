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

/** Página do jogo: capa, Jogar, favorito, configurações, capa, lixeira, compatibilidade, "Sobre" e informações. */
public class JogoActivity extends Base {
    private Biblioteca.Jogo jogo;
    private LinearLayout col;
    private Button jogar, estrela;
    private ImageView capaFundo, capaFrente;
    private Biblioteca.Info info;
    private boolean sobreAberto = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String caminho = getIntent().getStringExtra("path");
        File f = caminho == null ? null : new File(caminho);
        if (f == null || !f.isFile()) {
            Toast.makeText(this, "Arquivo do jogo não encontrado.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        jogo = new Biblioteca.Jogo(this, f, getIntent().getBooleanExtra("avulso", false));
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(Ui.FUNDO);
        s.setFillViewport(true);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        s.addView(col);
        setContentView(s);
        montar();
        jogar.requestFocus();
        new Thread(() -> {
            final Biblioteca.Info i = Biblioteca.info(f);
            final Bitmap bm = Biblioteca.capa(this, jogo, 512);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                info = i;
                if (bm != null) {
                    capaFundo.setImageBitmap(bm);
                    capaFrente.setImageBitmap(bm);
                }
                montarDetalhes();
            });
        }).start();
    }

    @Override
    View focoPadrao() { return jogar; }

    @Override
    protected void onResume() {
        super.onResume();
        if (col != null && info != null) montarDetalhes();   // tempo de jogo, configurações e save podem ter mudado
    }

    private LinearLayout detalhes;

    private void montar() {
        // banner: a capa ampliada e escurecida atrás; a capa nítida e o título na frente
        FrameLayout banner = new FrameLayout(this);
        banner.setBackgroundColor(Ui.SUPERFICIE2);
        capaFundo = new ImageView(this);
        capaFundo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        capaFundo.setAlpha(0.3f);
        banner.addView(capaFundo, new FrameLayout.LayoutParams(-1, -1));
        View degrade = new View(this);
        degrade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.TRANSPARENT, Ui.FUNDO}));
        banner.addView(degrade, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout frente = new LinearLayout(this);
        frente.setGravity(Gravity.BOTTOM);
        int p = Ui.dp(this, 16);
        frente.setPadding(p, Ui.dp(this, 40), p, p);
        FrameLayout quadro = new FrameLayout(this);
        TextView letra = Ui.texto(this, jogo.titulo.isEmpty() ? "?" : jogo.titulo.substring(0, 1).toUpperCase(), 40, Ui.DESTAQUE);
        letra.setTypeface(Typeface.DEFAULT_BOLD);
        letra.setGravity(Gravity.CENTER);
        quadro.addView(letra, new FrameLayout.LayoutParams(-1, -1));
        capaFrente = new ImageView(this);
        capaFrente.setScaleType(ImageView.ScaleType.CENTER_CROP);
        quadro.addView(capaFrente, new FrameLayout.LayoutParams(-1, -1));
        GradientDrawable fq = new GradientDrawable();
        fq.setColor(Ui.SUPERFICIE);
        fq.setCornerRadius(Ui.dp(this, 16));
        quadro.setBackground(fq);
        quadro.setClipToOutline(true);
        frente.addView(quadro, new LinearLayout.LayoutParams(Ui.dp(this, 120), Ui.dp(this, 120)));
        LinearLayout textos = new LinearLayout(this);
        textos.setOrientation(LinearLayout.VERTICAL);
        textos.setPadding(Ui.dp(this, 16), 0, 0, Ui.dp(this, 4));
        TextView tit = Ui.titulo(this, jogo.titulo);
        tit.setTextSize(24);
        tit.setMaxLines(3);
        tit.setEllipsize(TextUtils.TruncateAt.END);
        textos.addView(tit);
        if (!jogo.etiquetas.isEmpty()) textos.addView(Ui.texto(this, jogo.etiquetas, 14, Ui.TEXTO2));
        frente.addView(textos, new LinearLayout.LayoutParams(0, -2, 1));
        banner.addView(frente, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        col.addView(banner, new LinearLayout.LayoutParams(-1, Ui.dp(this, 230)));

        // ações: Jogar (principal), favorito, configurações, capa, lixeira
        LinearLayout acoes = new LinearLayout(this);
        acoes.setGravity(Gravity.CENTER_VERTICAL);
        acoes.setPadding(p, Ui.dp(this, 4), p, 0);
        jogar = Ui.botao(this, "▶  Jogar", true);
        jogar.setTextSize(18);
        jogar.setOnClickListener(v -> jogar());
        acoes.addView(jogar, new LinearLayout.LayoutParams(0, Ui.dp(this, 56), 1));
        estrela = Ui.icone(this, "", "Favorito");
        estrela.setOnClickListener(v -> {
            Prefs.setFavorito(this, jogo.chave, !Prefs.favorito(this, jogo.chave));
            atualizarEstrela();
        });
        atualizarEstrela();
        Button eng = Ui.icone(this, "⚙", "Configurações do jogo");
        eng.setOnClickListener(v -> abrirTela(JogoConfigActivity.class));
        Button cap = Ui.icone(this, "🖼", "Escolher capa");
        cap.setOnClickListener(v -> abrirTela(CapaActivity.class));
        Button lixo = Ui.icone(this, "🗑", "Apagar");
        lixo.setOnClickListener(v -> lixeira());
        for (Button bt : new Button[]{estrela, eng, cap, lixo}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56));
            lp.leftMargin = Ui.dp(this, 8);
            acoes.addView(bt, lp);
        }
        col.addView(acoes);

        detalhes = new LinearLayout(this);
        detalhes.setOrientation(LinearLayout.VERTICAL);
        detalhes.setPadding(p, 0, p, p * 2);
        col.addView(detalhes);
    }

    private void atualizarEstrela() {
        boolean fav = Prefs.favorito(this, jogo.chave);
        estrela.setText(fav ? "★" : "☆");
        estrela.setTextColor(fav ? Ui.DESTAQUE : Ui.TEXTO);
        estrela.setContentDescription(fav ? "Tirar dos favoritos" : "Favoritar");
    }

    /** Compatibilidade, "Sobre" e informações (dependem do arquivo lido em segundo plano). */
    private void montarDetalhes() {
        View focado = getCurrentFocus();
        boolean focoNosDetalhes = focado != null && dentro(focado, detalhes);
        detalhes.removeAllViews();
        Controles.ConfigJogo cfg = Controles.lerConfig(this, jogo.chave);

        detalhes.addView(Ui.secao(this, "Compatibilidade"));
        LinearLayout chips = new LinearLayout(this);
        String tipo = jogo.flash() || "Flash".equals(info.motor) ? "Flash (Ruffle)"
                : "HTML5" + (info.motor != null ? " · " + info.motor : "");
        chips.addView(chip(tipo));
        boolean cursor = cfg.cursor != null ? cfg.cursor : info.cfg.has("cursor") ? info.cfg.optBoolean("cursor")
                : jogo.flash() || "Flash".equals(info.motor);
        boolean gamepad = cfg.gamepad != null ? cfg.gamepad : info.cfg.optBoolean("gamepad", true);
        if (cursor) chips.addView(chip("Cursor no analógico"));
        String perfil = cfg.perfil == null ? Controles.perfilPadrao(this) : cfg.perfil;
        if (perfil != null && !perfil.isEmpty()) chips.addView(chip("Teclado: " + perfil));
        else if (info.cfg.has("teclado") || jogo.flash()) chips.addView(chip("Teclado pelo controle"));
        if (!jogo.flash() && gamepad) chips.addView(chip("Controle (Gamepad)"));
        String or = cfg.orientacao != null ? cfg.orientacao : info.cfg.optString("orientacao", "");
        if (!or.isEmpty() && !or.equals("livre")) chips.addView(chip(or.equals("retrato") ? "Retrato" : "Paisagem"));
        HorizontalScrollView rolar = new HorizontalScrollView(this);
        rolar.setHorizontalScrollBarEnabled(false);
        rolar.setFocusable(false);
        rolar.addView(chips);
        detalhes.addView(rolar);

        String sobre = info.cfg.optString("descricao", info.cfg.optString("description", "")).trim();
        if (!sobre.isEmpty()) {
            detalhes.addView(Ui.secao(this, "Sobre"));
            final TextView t = Ui.texto(this, sobre, 15, Ui.TEXTO);
            t.setLineSpacing(0, 1.15f);
            LinearLayout caixa = Ui.linha(this, sobreAberto ? "Recolher ▴" : "Expandir ▾", null, null, null);
            caixa.setOrientation(LinearLayout.VERTICAL);
            caixa.addView(t, 0);
            t.setPadding(0, 0, 0, Ui.dp(this, 6));
            t.setMaxLines(sobreAberto ? Integer.MAX_VALUE : 4);
            t.setEllipsize(sobreAberto ? null : TextUtils.TruncateAt.END);
            caixa.setFocusable(true);
            caixa.setClickable(true);
            caixa.setOnClickListener(v -> {
                sobreAberto = !sobreAberto;
                montarDetalhes();
            });
            detalhes.addView(caixa);
        }

        detalhes.addView(Ui.secao(this, "Informações"));
        List<String[]> l = new ArrayList<>();
        String autor = info.cfg.optString("autor", info.cfg.optString("developer", ""));
        if (!autor.isEmpty()) l.add(new String[]{"Desenvolvedor", autor});
        long tempo = Prefs.tempoJogado(this, jogo.chave);
        l.add(new String[]{"Tempo de jogo", tempo < 60_000 ? (tempo == 0 ? "Nunca jogado" : "Menos de 1 min") : duracao(tempo)});
        long ult = Prefs.jogadoEm(this, jogo.chave);
        DateFormat df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, new Locale("pt", "BR"));
        if (ult > 0) l.add(new String[]{"Último acesso", df.format(new Date(ult))});
        l.add(new String[]{"Tamanho", tamanho(jogo.arquivo.length()) + (info.arquivos > 1 ? " · " + info.arquivos + " arquivos" : "")});
        l.add(new String[]{"Modificado em", df.format(new Date(jogo.arquivo.lastModified()))});
        File sv = Prefs.arquivoSave(this, jogo.arquivo.getPath(), jogo.nome, jogo.chave);
        l.add(new String[]{"Save", sv.isFile() ? tamanho(sv.length()) + " · " + sv.getPath() : "Ainda não existe"});
        l.add(new String[]{"Arquivo", jogo.arquivo.getPath()});
        l.add(new String[]{"Identidade", jogo.chave});
        LinearLayout tabela = new LinearLayout(this);
        tabela.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable ft = new GradientDrawable();
        ft.setColor(Ui.SUPERFICIE);
        ft.setCornerRadius(Ui.dp(this, 12));
        tabela.setBackground(ft);
        int p = Ui.dp(this, 14);
        tabela.setPadding(p, Ui.dp(this, 6), p, Ui.dp(this, 6));
        for (String[] par : l) {
            LinearLayout linha = new LinearLayout(this);
            linha.setPadding(0, Ui.dp(this, 7), 0, Ui.dp(this, 7));
            TextView k = Ui.texto(this, par[0], 14, Ui.TEXTO2);
            linha.addView(k, new LinearLayout.LayoutParams(Ui.dp(this, 130), -2));
            TextView v = Ui.texto(this, par[1], 14, Ui.TEXTO);
            linha.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
            tabela.addView(linha);
        }
        detalhes.addView(tabela);
        if (focoNosDetalhes) {
            View alvo = detalhes.findFocus();
            if (alvo == null) jogar.requestFocus();
        }
    }

    private static boolean dentro(View v, View pai) {
        for (View x = v; x != null; x = x.getParent() instanceof View ? (View) x.getParent() : null) if (x == pai) return true;
        return false;
    }

    private TextView chip(String s) {
        TextView t = Ui.texto(this, s, 13, Ui.TEXTO);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Ui.SUPERFICIE2);
        g.setCornerRadius(Ui.dp(this, 16));
        t.setBackground(g);
        t.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = Ui.dp(this, 8);
        t.setLayoutParams(lp);
        return t;
    }

    static String duracao(long ms) {
        long min = ms / 60_000;
        if (min < 60) return min + " min";
        long h = min / 60;
        return h + " h" + (min % 60 > 0 ? " " + (min % 60) + " min" : "");
    }

    static String tamanho(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return Math.round(b / 1024.0) + " KB";
        return String.format(new Locale("pt", "BR"), "%.1f MB", b / (1024.0 * 1024));
    }

    private void jogar() {
        Prefs.marcarJogado(this, jogo.chave);
        Intent i = new Intent(this, PlayerActivity.class);
        i.putExtra("path", jogo.arquivo.getPath());
        i.putExtra("daBiblioteca", true);
        startActivity(i);
    }

    private void abrirTela(Class<?> tela) {
        Intent i = new Intent(this, tela);
        i.putExtra("nome", jogo.nome);
        i.putExtra("chave", jogo.chave);
        i.putExtra("path", jogo.arquivo.getPath());
        startActivity(i);
    }

    private void lixeira() {
        List<String> op = new ArrayList<>();
        op.add("Apagar save");
        if (jogo.avulso) op.add("Remover da biblioteca");
        Ui.dialogo(this).setTitle(jogo.titulo).setItems(op.toArray(new String[0]), (d, w) -> {
            if (op.get(w).equals("Apagar save")) apagarSave(this, jogo, () -> { if (info != null) montarDetalhes(); });
            else {
                List<String> av = Prefs.jogosAvulsos(this);
                av.remove(jogo.arquivo.getPath());
                Prefs.setJogosAvulsos(this, av);
                Toast.makeText(this, "Removido da biblioteca (o arquivo continua no aparelho).", Toast.LENGTH_LONG).show();
                finish();
            }
        }).show();
    }

    /** Confirma e apaga o arquivo de save e os dados guardados no app (usado também pela biblioteca). */
    static void apagarSave(Base a, Biblioteca.Jogo j, Runnable depois) {
        final File f = Prefs.arquivoSave(a, j.arquivo.getPath(), j.nome, j.chave);
        Ui.dialogo(a).setTitle("Apagar save?")
                .setMessage("Apaga o arquivo de save e os dados do jogo guardados no app. Não dá para desfazer.\n\n" + f.getPath())
                .setPositiveButton("Apagar", (d, w) -> {
                    f.delete();
                    Prefs.sp(a).edit().putBoolean("limpar:" + j.chave, true).apply();
                    Toast.makeText(a, "Save apagado.", Toast.LENGTH_SHORT).show();
                    if (depois != null) depois.run();
                })
                .setNegativeButton("Cancelar", null).show();
    }
}
