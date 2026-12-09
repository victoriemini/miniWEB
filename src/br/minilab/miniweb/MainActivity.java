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
 * Biblioteca: barra do topo (menu lateral, busca, filtro, +), abas (Descobrir, Todos, Favoritos, Flash, HTML5),
 * grade de jogos e a página de cada jogo.
 */
public class MainActivity extends Base {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService fila = Executors.newFixedThreadPool(2);
    private final LruCache<String, Bitmap> capas = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private static boolean abriuAntes = false;

    /** Abas: chave, nome. As lojas (Flashpoint, itch.io) entram aqui quando existirem. */
    private static final String[][] ABAS = {{"descobrir", "Descobrir"}, {"todos", "Todos"}, {"favoritos", "Favoritos"},
            {"flash", "Flash"}, {"html5", "HTML5"}};

    private List<Biblioteca.Jogo> todos = new ArrayList<>();
    private final List<Biblioteca.Jogo> visiveis = new ArrayList<>();
    private GridView grade;
    private ScrollView descobrir;
    private LinearLayout linhasDescobrir;
    private TextView vazio, titulo;
    private LinearLayout aviso, barraAbas;
    private EditText busca;
    private Button lupa, fecharBusca;
    private final List<TextView> botoesAbas = new ArrayList<>();
    private String aba;
    private Adaptador adaptador;
    private int carga = 0;
    private boolean primeiraCarga = true;
    private TextView dicas;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Prefs.assistenteFeito(this)) {
            startActivity(new Intent(this, AssistenteActivity.class));
            finish();
            return;
        }
        aba = Prefs.sp(this).getString("aba", "descobrir");
        FrameLayout tela = new FrameLayout(this);
        tela.setBackgroundColor(Ui.FUNDO);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 12);
        col.setPadding(p, p, p, 0);

        // barra do topo: menu, título (ou busca), lupa, filtro, +
        LinearLayout barra = new LinearLayout(this);
        barra.setGravity(Gravity.CENTER_VERTICAL);
        Button menu = Ui.icone(this, "☰", "Menu");
        barra.addView(menu, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        titulo = Ui.texto(this, "miniWEB", 22, Ui.DESTAQUE);
        titulo.setTypeface(Typeface.DEFAULT_BOLD);
        titulo.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 10), 0);
        barra.addView(titulo, new LinearLayout.LayoutParams(0, -2, 1));
        busca = new EditText(this);
        busca.setHint("Buscar jogos");
        busca.setSingleLine(true);
        busca.setTextColor(Ui.TEXTO);
        busca.setHintTextColor(Ui.TEXTO2);
        busca.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        busca.setBackground(Ui.fundoFocavel(this, Ui.SUPERFICIE, 12));
        busca.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        busca.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpb = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1);
        lpb.leftMargin = Ui.dp(this, 8);
        barra.addView(busca, lpb);
        fecharBusca = Ui.icone(this, "✕", "Fechar busca");
        lupa = Ui.icone(this, "🔍", "Buscar");
        Button filtro = Ui.icone(this, "⇅", "Ordenar e exibir");
        Button mais = Ui.icone(this, "+", "Adicionar");
        mais.setTextSize(26);
        fecharBusca.setVisibility(View.GONE);
        for (Button bt : new Button[]{fecharBusca, lupa, filtro, mais}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
            lp.leftMargin = Ui.dp(this, 8);
            barra.addView(bt, lp);
        }
        col.addView(barra);

        // abas roláveis
        HorizontalScrollView rolarAbas = new HorizontalScrollView(this);
        rolarAbas.setHorizontalScrollBarEnabled(false);
        rolarAbas.setFocusable(false);
        barraAbas = new LinearLayout(this);
        barraAbas.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 2));
        for (String[] a : ABAS) {
            TextView t = Ui.texto(this, a[1], 15, Ui.TEXTO2);
            t.setTag(a[0]);
            t.setGravity(Gravity.CENTER);
            t.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
            t.setBackground(Ui.fundoFocavel(this, Ui.FUNDO, 18));
            t.setFocusable(true);
            t.setClickable(true);
            t.setOnClickListener(v -> escolherAba((String) v.getTag()));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = Ui.dp(this, 6);
            barraAbas.addView(t, lp);
            botoesAbas.add(t);
        }
        rolarAbas.addView(barraAbas);
        col.addView(rolarAbas);

        // aviso de permissão
        aviso = new LinearLayout(this);
        aviso.setOrientation(LinearLayout.VERTICAL);
        aviso.setPadding(0, Ui.dp(this, 10), 0, 0);
        Button permitir = Ui.botao(this, "Permitir acesso aos arquivos para listar os jogos", true);
        permitir.setOnClickListener(v -> pedirAcessoArquivos());
        aviso.addView(permitir);
        col.addView(aviso);

        FrameLayout conteudo = new FrameLayout(this);
        grade = new GridView(this);
        grade.setVerticalSpacing(Ui.dp(this, 10));
        grade.setHorizontalSpacing(Ui.dp(this, 10));
        grade.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 80));
        grade.setClipToPadding(false);
        grade.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grade.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grade.setDrawSelectorOnTop(false);
        grade.setFocusable(true);
        adaptador = new Adaptador();
        grade.setAdapter(adaptador);
        grade.setOnItemClickListener((pai, v, pos, id) -> abrirPagina(visiveis.get(pos)));
        grade.setOnItemLongClickListener((pai, v, pos, id) -> { menuJogo(visiveis.get(pos)); return true; });
        conteudo.addView(grade, new FrameLayout.LayoutParams(-1, -1));
        descobrir = new ScrollView(this);
        descobrir.setFocusable(false);
        descobrir.setClipToPadding(false);
        descobrir.setPadding(0, 0, 0, Ui.dp(this, 80));
        linhasDescobrir = new LinearLayout(this);
        linhasDescobrir.setOrientation(LinearLayout.VERTICAL);
        descobrir.addView(linhasDescobrir);
        conteudo.addView(descobrir, new FrameLayout.LayoutParams(-1, -1));
        vazio = Ui.texto(this, "", 16, Ui.TEXTO2);
        vazio.setGravity(Gravity.CENTER);
        vazio.setPadding(Ui.dp(this, 32), 0, Ui.dp(this, 32), 0);
        conteudo.addView(vazio, new FrameLayout.LayoutParams(-1, -1));
        col.addView(conteudo, new LinearLayout.LayoutParams(-1, 0, 1));
        tela.addView(col, new FrameLayout.LayoutParams(-1, -1));

        dicas = Ui.texto(this, "", 13, Ui.TEXTO2);
        dicas.setText(dicasDoControle());
        dicas.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8));
        android.graphics.drawable.GradientDrawable fd = new android.graphics.drawable.GradientDrawable();
        fd.setColor(Ui.SUPERFICIE);
        fd.setCornerRadius(Ui.dp(this, 20));
        dicas.setBackground(fd);
        FrameLayout.LayoutParams lpd = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lpd.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 20));
        tela.addView(dicas, lpd);

        setContentView(tela);
        if (!abriuAntes) abertura(tela);
        abriuAntes = true;

        menu.setOnClickListener(v -> abrirMenuLateral());
        lupa.setOnClickListener(v -> abrirBusca());
        fecharBusca.setOnClickListener(v -> fecharBusca());
        filtro.setOnClickListener(v -> escolherFiltro());
        mais.setOnClickListener(v -> adicionar());
        busca.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { filtrar(); }
            public void afterTextChanged(Editable e) { }
        });
        aplicarExibicao();
        marcarAba();
    }

    // ---------------------------------------------------------------- abas e busca

    private void escolherAba(String a) {
        if (a.equals("descobrir") && busca.getVisibility() == View.VISIBLE) fecharBusca();
        aba = a;
        Prefs.sp(this).edit().putString("aba", a).apply();
        marcarAba();
        filtrar();
    }

    private void marcarAba() {
        for (TextView t : botoesAbas) {
            boolean sel = t.getTag().equals(aba);
            t.setTextColor(sel ? Color.BLACK : Ui.TEXTO2);
            t.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            t.setBackground(Ui.fundoFocavel(this, sel ? Ui.DESTAQUE : Ui.FUNDO, 18));
        }
    }

    private void contarAbas() {
        for (TextView t : botoesAbas) {
            String k = (String) t.getTag();
            String nome = "";
            for (String[] a : ABAS) if (a[0].equals(k)) nome = a[1];
            if (k.equals("descobrir")) { t.setText(nome); continue; }
            int n = 0;
            for (Biblioteca.Jogo j : todos) if (naAba(j, k)) n++;
            t.setText(nome + " (" + n + ")");
        }
    }

    private boolean naAba(Biblioteca.Jogo j, String k) {
        switch (k) {
            case "favoritos": return Prefs.favorito(this, j.chave);
            case "flash": return j.flash();
            case "html5": return !j.flash();
            default: return true;
        }
    }

    private void abrirBusca() {
        titulo.setVisibility(View.GONE);
        lupa.setVisibility(View.GONE);
        busca.setVisibility(View.VISIBLE);
        fecharBusca.setVisibility(View.VISIBLE);
        if (!aba.equals("todos")) { aba = "todos"; marcarAba(); }   // a busca vale para a biblioteca inteira
        busca.requestFocus();
        ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(busca, 0);
        filtrar();
    }

    private void fecharBusca() {
        busca.setText("");
        ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(busca.getWindowToken(), 0);
        busca.setVisibility(View.GONE);
        fecharBusca.setVisibility(View.GONE);
        titulo.setVisibility(View.VISIBLE);
        lupa.setVisibility(View.VISIBLE);
        lupa.requestFocus();
    }

    @Override
    public void onBackPressed() {
        if (busca != null && busca.getVisibility() == View.VISIBLE) fecharBusca();
        else super.onBackPressed();
    }

    // ---------------------------------------------------------------- menu lateral

    private void abrirMenuLateral() {
        final android.app.Dialog d = new android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(Ui.SUPERFICIE);
        int p = Ui.dp(this, 16);
        l.setPadding(p, Ui.dp(this, 24), p, p);
        LinearLayout cab = new LinearLayout(this);
        cab.setGravity(Gravity.CENTER_VERTICAL);
        cab.setPadding(Ui.dp(this, 4), 0, 0, Ui.dp(this, 16));
        ImageView ic = new ImageView(this);
        ic.setImageResource(R.mipmap.miniweb_coral);
        cab.addView(ic, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        LinearLayout nomes = new LinearLayout(this);
        nomes.setOrientation(LinearLayout.VERTICAL);
        nomes.setPadding(Ui.dp(this, 12), 0, 0, 0);
        TextView n = Ui.titulo(this, "miniWEB");
        nomes.addView(n);
        String versao = "";
        try { versao = "Versão " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception ignorado) { }
        nomes.addView(Ui.texto(this, versao, 13, Ui.TEXTO2));
        cab.addView(nomes);
        l.addView(cab);
        String[][] itens = {{"Configurações", ""}, {"Pastas de jogos", "pastas"}, {"Controles", "controles"},
                {"Saves e armazenamento", "saves"}, {"Baixar jogo por URL", "url"}, {"Ajuda", "ajuda"}, {"Sobre", "sobre"}};
        View primeiro = null;
        for (String[] it : itens) {
            LinearLayout linha = Ui.linha(this, it[0], null, null, v -> {
                d.dismiss();
                if (it[1].equals("url")) startActivity(new Intent(this, BaixarActivity.class));
                else if (it[1].equals("ajuda")) ajuda();
                else {
                    Intent i = new Intent(this, ConfigActivity.class);
                    if (!it[1].isEmpty()) i.putExtra("pagina", it[1]);
                    startActivity(i);
                }
            });
            l.addView(linha);
            if (primeiro == null) primeiro = linha;
        }
        ScrollView s = new ScrollView(this);
        s.setFocusable(false);
        s.addView(l);
        s.setBackgroundColor(Ui.SUPERFICIE);
        d.setContentView(s);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setLayout(Math.min(Ui.dp(this, 320), getResources().getDisplayMetrics().widthPixels * 85 / 100), -1);
            w.setGravity(Gravity.START);
            w.setDimAmount(0.6f);
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        s.setTranslationX(-Ui.dp(this, 320));
        s.animate().translationX(0).setDuration(180).start();
        d.setCanceledOnTouchOutside(true);
        d.show();
        final View f = primeiro;
        if (f != null) f.post(f::requestFocus);
    }

    private void ajuda() {
        Ui.dialogo(this).setTitle("Ajuda")
                .setMessage("Na biblioteca:\n"
                        + "• A: abre a página do jogo (lá, A de novo joga)\n"
                        + "• Y: opções rápidas do jogo (favoritar, capa, configurações)\n"
                        + "• X: buscar   • Select: ordenar e exibir\n"
                        + "• L1/R1: troca de aba   • Start: configurações\n\n"
                        + "Durante o jogo:\n"
                        + "• Voltar: menu de pausa (continuar, salvar, capa, recarregar, sair)\n"
                        + "• Select+Start por 1 s: sai salvando\n"
                        + "• Jogos Flash: o analógico move o cursor; A ou R2 clica\n\n"
                        + "Jogos: arquivos .web (um .zip com o index.html) ou .swf (Flash).")
                .setPositiveButton("OK", null).show();
    }

    /** Animação curta de abertura (logo crescendo e sumindo). */
    private void abertura(FrameLayout tela) {
        final FrameLayout capa = new FrameLayout(this);
        capa.setBackgroundColor(Ui.FUNDO);
        capa.setClickable(true);
        LinearLayout centro = new LinearLayout(this);
        centro.setOrientation(LinearLayout.VERTICAL);
        centro.setGravity(Gravity.CENTER);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.miniweb_coral);
        centro.addView(logo, new LinearLayout.LayoutParams(Ui.dp(this, 120), Ui.dp(this, 120)));
        TextView nome = Ui.texto(this, "miniWEB", 28, Ui.TEXTO);
        nome.setTypeface(Typeface.DEFAULT_BOLD);
        nome.setGravity(Gravity.CENTER);
        centro.addView(nome);
        capa.addView(centro, new FrameLayout.LayoutParams(-1, -1));
        tela.addView(capa, new FrameLayout.LayoutParams(-1, -1));
        logo.setScaleX(0.6f);
        logo.setScaleY(0.6f);
        logo.setAlpha(0f);
        nome.setAlpha(0f);
        logo.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(450).start();
        nome.animate().alpha(1f).setStartDelay(200).setDuration(350).start();
        capa.animate().alpha(0f).setStartDelay(1000).setDuration(300)
                .withEndAction(() -> tela.removeView(capa)).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (grade == null) return;
        aviso.setVisibility(Prefs.podeLerArquivos() ? View.GONE : View.VISIBLE);
        dicas.setVisibility(temControle() ? View.VISIBLE : View.GONE);
        capas.evictAll();   // a capa pode ter mudado (Escolher capa, foto da tela)
        carregar();
    }

    @Override
    protected void onDestroy() {
        fila.shutdownNow();
        super.onDestroy();
    }

    private void carregar() {
        final int esta = ++carga;
        new Thread(() -> {
            List<Biblioteca.Jogo> l = Biblioteca.varrer(this);
            Biblioteca.ordenar(this, l);
            ui.post(() -> {
                if (esta != carga) return;
                todos = l;
                contarAbas();
                filtrar();
                View f = getCurrentFocus();
                if (f == null || primeiraCarga) focarConteudo();   // abre já num jogo, não no menu
                primeiraCarga = false;
            });
        }).start();
    }

    private void focarConteudo() {
        if (aba.equals("descobrir") && linhasDescobrir.getChildCount() > 0) {
            View v = linhasDescobrir.findViewWithTag("card");
            if (v != null && v.requestFocus()) return;
        }
        if (!visiveis.isEmpty() && grade.getVisibility() == View.VISIBLE && grade.requestFocus()) return;
        for (TextView t : botoesAbas) if (t.getTag().equals(aba)) t.requestFocus();
    }

    private void filtrar() {
        boolean desc = aba.equals("descobrir") && busca.getVisibility() != View.VISIBLE;
        String q = Biblioteca.normalizar(busca.getText().toString().trim());
        visiveis.clear();
        for (Biblioteca.Jogo j : todos) if (naAba(j, aba) && (q.isEmpty() || j.chaveBusca.contains(q))) visiveis.add(j);
        adaptador.notifyDataSetChanged();
        grade.setVisibility(desc ? View.GONE : View.VISIBLE);
        descobrir.setVisibility(desc ? View.VISIBLE : View.GONE);
        if (desc) montarDescobrir();
        if (todos.isEmpty()) {
            vazio.setText(Prefs.pastas(this).isEmpty() && Prefs.jogosAvulsos(this).isEmpty()
                    ? "Nenhum jogo ainda.\nUse o + no alto para adicionar uma pasta de jogos ou um arquivo .web ou .swf."
                    : "Nenhum arquivo .web ou .swf nas pastas escolhidas.");
            vazio.setVisibility(View.VISIBLE);
        } else if (!desc && visiveis.isEmpty()) {
            vazio.setText(!q.isEmpty() ? "Nada encontrado." : aba.equals("favoritos")
                    ? "Nenhum favorito ainda.\nNa página do jogo, toque na estrela (ou Y → Favoritar)." : "Nenhum jogo nesta aba.");
            vazio.setVisibility(View.VISIBLE);
        } else {
            vazio.setVisibility(View.GONE);
        }
    }

    // ---------------------------------------------------------------- Descobrir

    /** Fileiras: continuar jogando, favoritos, mais jogados, adicionados recentemente, Flash. */
    private void montarDescobrir() {
        View f = getCurrentFocus();
        Object focado = f != null && "card".equals(f.getTag()) ? f.getTag(R.id.miniweb_jogo) : null;
        linhasDescobrir.removeAllViews();
        if (todos.isEmpty()) return;
        List<Biblioteca.Jogo> recentes = new ArrayList<>(), favs = new ArrayList<>(), jogados = new ArrayList<>(),
                novos = new ArrayList<>(todos), flash = new ArrayList<>();
        for (Biblioteca.Jogo j : todos) {
            if (Prefs.jogadoEm(this, j.chave) > 0) recentes.add(j);
            if (Prefs.favorito(this, j.chave)) favs.add(j);
            if (Prefs.tempoJogado(this, j.chave) >= 60_000) jogados.add(j);
            if (j.flash()) flash.add(j);
        }
        java.util.Collections.sort(recentes, (x, y) -> Long.compare(Prefs.jogadoEm(this, y.chave), Prefs.jogadoEm(this, x.chave)));
        java.util.Collections.sort(jogados, (x, y) -> Long.compare(Prefs.tempoJogado(this, y.chave), Prefs.tempoJogado(this, x.chave)));
        java.util.Collections.sort(novos, (x, y) -> Long.compare(y.arquivo.lastModified(), x.arquivo.lastModified()));
        fileira("Continuar jogando", recentes, focado);
        fileira("Favoritos", favs, focado);
        fileira("Mais jogados", jogados, focado);
        fileira("Adicionados recentemente", novos, focado);
        if (flash.size() < todos.size()) fileira("Jogos Flash", flash, focado);
    }

    private void fileira(String nome, List<Biblioteca.Jogo> l, Object focado) {
        if (l.isEmpty()) return;
        linhasDescobrir.addView(Ui.secao(this, nome));
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        h.setFocusable(false);
        h.setClipToPadding(false);
        LinearLayout fila = new LinearLayout(this);
        int max = Math.min(l.size(), 15);
        for (int i = 0; i < max; i++) {
            final Biblioteca.Jogo j = l.get(i);
            Celula c = new Celula(false);
            c.titulo.setText(j.titulo);
            c.mostrarCapa(j);
            c.raiz.setTag("card");
            c.raiz.setTag(R.id.miniweb_jogo, j);
            c.raiz.setFocusable(true);
            c.raiz.setClickable(true);
            c.raiz.setOnClickListener(v -> abrirPagina(j));
            c.raiz.setOnLongClickListener(v -> { menuJogo(j); return true; });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 140), -2);
            lp.rightMargin = Ui.dp(this, 10);
            fila.addView(c.raiz, lp);
            if (focado != null && focado instanceof Biblioteca.Jogo && ((Biblioteca.Jogo) focado).chave.equals(j.chave)
                    && linhasDescobrir.findFocus() == null) c.raiz.post(c.raiz::requestFocus);
        }
        h.addView(fila);
        linhasDescobrir.addView(h);
    }

    private void abrirPagina(Biblioteca.Jogo j) {
        Intent i = new Intent(this, JogoActivity.class);
        i.putExtra("path", j.arquivo.getPath());
        i.putExtra("avulso", j.avulso);
        startActivity(i);
    }

    private void jogar(Biblioteca.Jogo j) {
        Prefs.marcarJogado(this, j.chave);
        Intent i = new Intent(this, PlayerActivity.class);
        i.putExtra("path", j.arquivo.getPath());
        i.putExtra("daBiblioteca", true);
        startActivity(i);
    }

    // ---------------------------------------------------------------- controle

    /** Há um controle (ou os botões de um portátil) ligado? */
    private static boolean temControle() {
        for (int id : android.view.InputDevice.getDeviceIds()) {
            android.view.InputDevice d = android.view.InputDevice.getDevice(id);
            if (d == null || d.isVirtual()) continue;
            int s = d.getSources();
            if ((s & android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD
                    || (s & android.view.InputDevice.SOURCE_JOYSTICK) == android.view.InputDevice.SOURCE_JOYSTICK) return true;
        }
        return false;
    }

    private CharSequence dicasDoControle() {
        String[][] d = {{"A", "Abrir"}, {"Y", "Opções"}, {"X", "Buscar"}, {"L/R", "Abas"}, {"Start", "Configurações"}};
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        for (String[] par : d) {
            if (sb.length() > 0) sb.append("    ");
            int i = sb.length();
            sb.append(par[0]);
            sb.setSpan(new android.text.style.ForegroundColorSpan(Ui.DESTAQUE), i, sb.length(), 0);
            sb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), i, sb.length(), 0);
            sb.append(" ").append(par[1]);
        }
        return sb;
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        int k = e.getKeyCode();
        boolean atalho = k == android.view.KeyEvent.KEYCODE_BUTTON_Y || k == android.view.KeyEvent.KEYCODE_BUTTON_X
                || k == android.view.KeyEvent.KEYCODE_BUTTON_START || k == android.view.KeyEvent.KEYCODE_BUTTON_SELECT
                || k == android.view.KeyEvent.KEYCODE_BUTTON_L1 || k == android.view.KeyEvent.KEYCODE_BUTTON_R1;
        if (!atalho || grade == null) return super.dispatchKeyEvent(e);
        if (e.getAction() != android.view.KeyEvent.ACTION_UP) return true;
        switch (k) {
            case android.view.KeyEvent.KEYCODE_BUTTON_Y: {
                Biblioteca.Jogo j = jogoFocado();
                if (j != null) menuJogo(j);
                break;
            }
            case android.view.KeyEvent.KEYCODE_BUTTON_X:
                abrirBusca();
                break;
            case android.view.KeyEvent.KEYCODE_BUTTON_START:
                startActivity(new Intent(this, ConfigActivity.class));
                break;
            case android.view.KeyEvent.KEYCODE_BUTTON_SELECT:
                escolherFiltro();
                break;
            default: {
                // L1/R1: aba anterior/seguinte
                int atual = 0;
                for (int i = 0; i < ABAS.length; i++) if (ABAS[i][0].equals(aba)) atual = i;
                int alvo = (atual + (k == android.view.KeyEvent.KEYCODE_BUTTON_L1 ? ABAS.length - 1 : 1)) % ABAS.length;
                escolherAba(ABAS[alvo][0]);
                focarConteudo();
            }
        }
        return true;
    }

    /** O jogo sob o foco: cartão do Descobrir ou item da grade. */
    private Biblioteca.Jogo jogoFocado() {
        View f = getCurrentFocus();
        if (f != null && f.getTag(R.id.miniweb_jogo) instanceof Biblioteca.Jogo) return (Biblioteca.Jogo) f.getTag(R.id.miniweb_jogo);
        if (f == grade) {
            int pos = grade.getSelectedItemPosition();
            if (pos >= 0 && pos < visiveis.size()) return visiveis.get(pos);
        }
        return null;
    }

    // ---------------------------------------------------------------- menus

    private void escolherFiltro() {
        String[] nomesOrdem = {"Nome (A–Z)", "Nome (Z–A)", "Jogados recentemente", "Adicionados recentemente"};
        String[] chavesOrdem = {"az", "za", "recentes", "novos"};
        String[] nomesModo = {"Grade grande", "Grade pequena", "Lista"};
        String[] chavesModo = {"grande", "pequena", "lista"};
        int io = Math.max(0, java.util.Arrays.asList(chavesOrdem).indexOf(Prefs.ordem(this)));
        int im = Math.max(0, java.util.Arrays.asList(chavesModo).indexOf(Prefs.modoGrade(this)));
        String[] op = {"Ordenar: " + nomesOrdem[io], "Exibição: " + nomesModo[im]};
        Ui.dialogo(this).setTitle("Ordenar e exibir").setItems(op, (d, w) -> {
            if (w == 0) escolherOrdem(); else escolherExibicao();
        }).show();
    }

    private void escolherExibicao() {
        final String[] chaves = {"grande", "pequena", "lista"};
        String[] nomes = {"Grade grande", "Grade pequena", "Lista"};
        int atual = java.util.Arrays.asList(chaves).indexOf(Prefs.modoGrade(this));
        Ui.dialogo(this).setTitle("Modo de exibição").setSingleChoiceItems(nomes, atual, (d, w) -> {
            Prefs.setModoGrade(this, chaves[w]);
            aplicarExibicao();
            d.dismiss();
        }).show();
    }

    private void escolherOrdem() {
        final String[] chaves = {"az", "za", "recentes", "novos"};
        String[] nomes = {"Nome (A–Z)", "Nome (Z–A)", "Jogados recentemente", "Adicionados recentemente"};
        int atual = java.util.Arrays.asList(chaves).indexOf(Prefs.ordem(this));
        Ui.dialogo(this).setTitle("Ordenar por").setSingleChoiceItems(nomes, atual, (d, w) -> {
            Prefs.setOrdem(this, chaves[w]);
            Biblioteca.ordenar(this, todos);
            filtrar();
            d.dismiss();
        }).show();
    }

    private void adicionar() {
        String[] op = {"Adicionar pasta de jogos", "Adicionar jogo (.web ou .swf)", "Adicionar por URL (baixar)"};
        Ui.dialogo(this).setTitle("Adicionar").setItems(op, (d, w) -> {
            if (w == 0) {
                escolherPasta(c -> Ui.dialogo(this).setTitle("Procurar nas subpastas?")
                        .setMessage(c)
                        .setPositiveButton("Sim", (x, y) -> { Prefs.adicionarPasta(this, c, true); carregar(); })
                        .setNegativeButton("Não", (x, y) -> { Prefs.adicionarPasta(this, c, false); carregar(); })
                        .show());
            } else if (w == 2) {
                startActivity(new Intent(this, BaixarActivity.class));
            } else {
                escolherJogo(c -> {
                    List<String> l = Prefs.jogosAvulsos(this);
                    if (!l.contains(c)) l.add(c);
                    Prefs.setJogosAvulsos(this, l);
                    carregar();
                });
            }
        }).show();
    }

    private void menuJogo(final Biblioteca.Jogo j) {
        List<String> op = new ArrayList<>();
        op.add("Jogar");
        op.add("Página do jogo");
        op.add(Prefs.favorito(this, j.chave) ? "Tirar dos favoritos" : "Favoritar");
        op.add("Configurações do jogo");
        op.add("Escolher capa");
        op.add("Apagar save");
        if (j.avulso) op.add("Remover da biblioteca");
        Ui.dialogo(this).setTitle(j.titulo).setItems(op.toArray(new String[0]), (d, w) -> {
            String e = op.get(w);
            if (e.equals("Jogar")) jogar(j);
            else if (e.equals("Página do jogo")) abrirPagina(j);
            else if (e.equals("Favoritar") || e.equals("Tirar dos favoritos")) {
                Prefs.setFavorito(this, j.chave, e.equals("Favoritar"));
                contarAbas();
                filtrar();
            }
            else if (e.equals("Configurações do jogo")) {
                Intent i = new Intent(this, JogoConfigActivity.class);
                i.putExtra("nome", j.nome);
                i.putExtra("chave", j.chave);
                i.putExtra("path", j.arquivo.getPath());
                startActivity(i);
            } else if (e.equals("Escolher capa")) {
                Intent i = new Intent(this, CapaActivity.class);
                i.putExtra("nome", j.nome);
                i.putExtra("chave", j.chave);
                i.putExtra("path", j.arquivo.getPath());
                startActivity(i);
            } else if (e.equals("Apagar save")) JogoActivity.apagarSave(this, j, null);
            else if (e.equals("Remover da biblioteca")) {
                List<String> l = Prefs.jogosAvulsos(this);
                l.remove(j.arquivo.getPath());
                Prefs.setJogosAvulsos(this, l);
                carregar();
            }
        }).show();
    }

    // ---------------------------------------------------------------- grade

    private void aplicarExibicao() {
        String m = Prefs.modoGrade(this);
        if (m.equals("lista")) {
            grade.setNumColumns(1);
        } else {
            grade.setNumColumns(GridView.AUTO_FIT);
            grade.setColumnWidth(Ui.dp(this, m.equals("pequena") ? 104 : 150));
        }
        adaptador.notifyDataSetChanged();
    }

    private class Adaptador extends BaseAdapter {
        public int getCount() { return visiveis.size(); }
        public Object getItem(int i) { return visiveis.get(i); }
        public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View reuso, ViewGroup pai) {
            boolean lista = Prefs.modoGrade(MainActivity.this).equals("lista");
            Celula c = reuso != null && reuso.getTag() instanceof Celula && ((Celula) reuso.getTag()).lista == lista
                    ? (Celula) reuso.getTag() : new Celula(lista);
            Biblioteca.Jogo j = visiveis.get(pos);
            if (!j.titulo.contentEquals(c.titulo.getText())) c.titulo.setText(j.titulo);
            c.mostrarCapa(j);
            return c.raiz;
        }
    }

    private class Celula {
        final boolean lista;
        final LinearLayout raiz;
        final ImageView img;
        final TextView letra, titulo;
        String chave;

        Celula(boolean lista) {
            this.lista = lista;
            raiz = new LinearLayout(MainActivity.this);
            raiz.setOrientation(lista ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            raiz.setGravity(lista ? Gravity.CENTER_VERTICAL : Gravity.CENTER_HORIZONTAL);
            int p = Ui.dp(MainActivity.this, 8);
            raiz.setPadding(p, p, p, p);
            raiz.setBackground(Ui.fundoFocavel(MainActivity.this, Ui.SUPERFICIE, 14));
            FrameLayout quadro = new FrameLayout(MainActivity.this);
            img = new ImageView(MainActivity.this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setClipToOutline(true);
            letra = Ui.texto(MainActivity.this, "", lista ? 22 : 34, Ui.DESTAQUE);
            letra.setGravity(Gravity.CENTER);
            letra.setTypeface(Typeface.DEFAULT_BOLD);
            letra.setBackgroundColor(Ui.SUPERFICIE2);
            quadro.addView(letra, new FrameLayout.LayoutParams(-1, -1));
            quadro.addView(img, new FrameLayout.LayoutParams(-1, -1));
            LinearLayout textos = new LinearLayout(MainActivity.this);
            textos.setOrientation(LinearLayout.VERTICAL);
            // uma linha só; título comprido corre para a esquerda e volta (letreiro)
            titulo = new Letreiro(MainActivity.this);
            titulo.setTextSize(lista ? 16 : 14);
            titulo.setTextColor(Ui.TEXTO);
            if (!lista) titulo.setGravity(Gravity.CENTER_HORIZONTAL);
            textos.addView(titulo, new LinearLayout.LayoutParams(-1, -2));
            if (lista) {
                int t = Ui.dp(MainActivity.this, 64);
                raiz.addView(quadro, new LinearLayout.LayoutParams(t, t));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                lp.leftMargin = Ui.dp(MainActivity.this, 12);
                raiz.addView(textos, lp);
            } else {
                raiz.addView(new Quadrado(quadro), new LinearLayout.LayoutParams(-1, -2));
                textos.setPadding(0, Ui.dp(MainActivity.this, 6), 0, 0);
                raiz.addView(textos, new LinearLayout.LayoutParams(-1, -2));
            }
            raiz.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
            raiz.setTag(this);
        }

        void mostrarCapa(final Biblioteca.Jogo j) {
            final String k = j.arquivo.getPath();
            chave = k;
            letra.setText(j.titulo.isEmpty() ? "?" : j.titulo.substring(0, 1).toUpperCase());
            Bitmap b = capas.get(k);
            img.setImageBitmap(b);
            if (b != null) return;
            fila.execute(() -> {
                Bitmap bm = Biblioteca.capa(MainActivity.this, j, 320);
                if (bm == null) return;
                capas.put(k, bm);
                ui.post(() -> { if (k.equals(chave)) img.setImageBitmap(bm); });
            });
        }
    }

    /** Texto de uma linha que rola sozinho quando não cabe (sem precisar de foco). */
    private static class Letreiro extends TextView {
        Letreiro(android.content.Context c) {
            super(c);
            setSingleLine(true);
            setHorizontallyScrolling(true);
            setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
            setMarqueeRepeatLimit(-1);
            setHorizontalFadingEdgeEnabled(true);
            setFocusable(false);
        }

        // o letreiro do Android só anda em texto focado ou selecionado; este finge estar sempre focado
        @Override public boolean isFocused() { return true; }
        @Override protected void onFocusChanged(boolean f, int d, android.graphics.Rect r) { if (f) super.onFocusChanged(f, d, r); }
        @Override public void onWindowFocusChanged(boolean f) { if (f) super.onWindowFocusChanged(f); }
    }

    /** Moldura quadrada (largura = altura) para as capas da grade. */
    private static class Quadrado extends FrameLayout {
        Quadrado(View filho) {
            super(filho.getContext());
            addView(filho, new LayoutParams(-1, -1));
        }

        @Override
        protected void onMeasure(int w, int h) {
            super.onMeasure(w, w);
        }
    }
}
