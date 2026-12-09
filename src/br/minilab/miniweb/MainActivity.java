package br.minilab.miniweb;

import android.content.Intent;
import android.graphics.Bitmap;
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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Biblioteca: grade de jogos, busca, modo de exibição, ordenação, + e configurações. */
public class MainActivity extends Base {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService fila = Executors.newFixedThreadPool(2);
    private final LruCache<String, Bitmap> capas = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private static boolean abriuAntes = false;

    private List<Biblioteca.Jogo> todos = new ArrayList<>();
    private final List<Biblioteca.Jogo> visiveis = new ArrayList<>();
    private GridView grade;
    private TextView vazio;
    private LinearLayout aviso;
    private EditText busca;
    private Adaptador adaptador;
    private int carga = 0;
    private TextView dicas;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Prefs.assistenteFeito(this)) {
            startActivity(new Intent(this, AssistenteActivity.class));
            finish();
            return;
        }
        FrameLayout tela = new FrameLayout(this);
        tela.setBackgroundColor(Ui.FUNDO);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 12);
        col.setPadding(p, p, p, 0);

        // barra de cima: título, busca, exibição, ordenação, configurações
        LinearLayout barra = new LinearLayout(this);
        barra.setGravity(Gravity.CENTER_VERTICAL);
        TextView tit = Ui.texto(this, "miniWEB", 20, Ui.DESTAQUE);
        tit.setTypeface(Typeface.DEFAULT_BOLD);
        tit.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 10), 0);
        barra.addView(tit);
        busca = new EditText(this);
        busca.setHint("Buscar");
        busca.setSingleLine(true);
        busca.setTextColor(Ui.TEXTO);
        busca.setHintTextColor(Ui.TEXTO2);
        busca.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        busca.setBackground(Ui.fundoFocavel(this, Ui.SUPERFICIE, 12));
        busca.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        barra.addView(busca, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1));
        Button olho = Ui.icone(this, "👁", "Modo de exibição");
        Button funil = Ui.icone(this, "⇅", "Ordenar");
        Button engrenagem = Ui.icone(this, "⚙", "Configurações");
        for (Button bt : new Button[]{olho, funil, engrenagem}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
            lp.leftMargin = Ui.dp(this, 8);
            barra.addView(bt, lp);
        }
        col.addView(barra);

        // aviso de permissão
        aviso = new LinearLayout(this);
        aviso.setOrientation(LinearLayout.VERTICAL);
        aviso.setPadding(0, Ui.dp(this, 10), 0, 0);
        Button permitir = Ui.botao(this, "Permitir acesso aos arquivos para listar os jogos", true);
        permitir.setOnClickListener(v -> pedirAcessoArquivos());
        aviso.addView(permitir);
        col.addView(aviso);

        grade = new GridView(this);
        grade.setVerticalSpacing(Ui.dp(this, 10));
        grade.setHorizontalSpacing(Ui.dp(this, 10));
        grade.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 90));
        grade.setClipToPadding(false);
        grade.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grade.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grade.setDrawSelectorOnTop(false);
        grade.setFocusable(true);
        adaptador = new Adaptador();
        grade.setAdapter(adaptador);
        grade.setOnItemClickListener((pai, v, pos, id) -> jogar(visiveis.get(pos)));
        grade.setOnItemLongClickListener((pai, v, pos, id) -> { menuJogo(visiveis.get(pos)); return true; });
        col.addView(grade, new LinearLayout.LayoutParams(-1, 0, 1));
        tela.addView(col, new FrameLayout.LayoutParams(-1, -1));

        vazio = Ui.texto(this, "", 16, Ui.TEXTO2);
        vazio.setGravity(Gravity.CENTER);
        vazio.setPadding(Ui.dp(this, 32), 0, Ui.dp(this, 32), 0);
        tela.addView(vazio, new FrameLayout.LayoutParams(-1, -1));

        Button mais = Ui.botao(this, "+", true);
        mais.setTextSize(28);
        mais.setContentDescription("Adicionar");
        mais.setBackground(redondo());
        FrameLayout.LayoutParams lpm = new FrameLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 64),
                Gravity.BOTTOM | Gravity.END);
        lpm.setMargins(0, 0, Ui.dp(this, 20), Ui.dp(this, 20));
        tela.addView(mais, lpm);

        dicas = Ui.texto(this, "", 13, Ui.TEXTO2);
        dicas.setText(dicasDoControle());
        dicas.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8));
        android.graphics.drawable.GradientDrawable fd = new android.graphics.drawable.GradientDrawable();
        fd.setColor(Ui.SUPERFICIE);
        fd.setCornerRadius(Ui.dp(this, 20));
        dicas.setBackground(fd);
        FrameLayout.LayoutParams lpd = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        lpd.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 96), Ui.dp(this, 32));
        tela.addView(dicas, lpd);

        setContentView(tela);
        grade.requestFocus();   // começa nos jogos, não na busca (que abriria o teclado)
        if (!abriuAntes) abertura(tela);
        abriuAntes = true;

        olho.setOnClickListener(v -> escolherExibicao());
        funil.setOnClickListener(v -> escolherOrdem());
        engrenagem.setOnClickListener(v -> startActivity(new Intent(this, ConfigActivity.class)));
        mais.setOnClickListener(v -> adicionar());
        busca.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { filtrar(); }
            public void afterTextChanged(Editable e) { }
        });
        aplicarExibicao();
    }

    private android.graphics.drawable.Drawable redondo() {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(Ui.DESTAQUE);
        android.graphics.drawable.GradientDrawable f = new android.graphics.drawable.GradientDrawable();
        f.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        f.setColor(Ui.DESTAQUE);
        f.setStroke(Ui.dp(this, 4), Ui.TEXTO);
        android.graphics.drawable.StateListDrawable s = new android.graphics.drawable.StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, f);
        s.addState(new int[]{}, g);
        return s;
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
                filtrar();
                View f = getCurrentFocus();
                if (!visiveis.isEmpty() && (f == null || (f == busca && busca.length() == 0))) grade.requestFocus();
            });
        }).start();
    }

    private void filtrar() {
        String q = Biblioteca.normalizar(busca.getText().toString().trim());
        visiveis.clear();
        for (Biblioteca.Jogo j : todos) if (q.isEmpty() || j.chaveBusca.contains(q)) visiveis.add(j);
        adaptador.notifyDataSetChanged();
        if (todos.isEmpty()) {
            vazio.setText(Prefs.pastas(this).isEmpty() && Prefs.jogosAvulsos(this).isEmpty()
                    ? "Nenhum jogo ainda.\nToque em + para adicionar uma pasta de jogos ou um arquivo .web ou .swf."
                    : "Nenhum arquivo .web ou .swf nas pastas escolhidas.");
            vazio.setVisibility(View.VISIBLE);
        } else if (visiveis.isEmpty()) {
            vazio.setText("Nada encontrado.");
            vazio.setVisibility(View.VISIBLE);
        } else {
            vazio.setVisibility(View.GONE);
        }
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
        String[][] d = {{"A", "Jogar"}, {"Y", "Opções"}, {"X", "Buscar"}, {"L/R", "Página"}, {"Start", "Configurações"}};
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
        int pos = grade.getSelectedItemPosition();
        if (pos < 0) pos = grade.getFirstVisiblePosition();
        switch (k) {
            case android.view.KeyEvent.KEYCODE_BUTTON_Y:
                if (pos >= 0 && pos < visiveis.size()) menuJogo(visiveis.get(pos));
                break;
            case android.view.KeyEvent.KEYCODE_BUTTON_X:
                busca.requestFocus();
                ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                        .showSoftInput(busca, 0);
                break;
            case android.view.KeyEvent.KEYCODE_BUTTON_START:
                startActivity(new Intent(this, ConfigActivity.class));
                break;
            case android.view.KeyEvent.KEYCODE_BUTTON_SELECT:
                escolherOrdem();
                break;
            default: {
                // L1/R1: uma tela de jogos para trás/frente
                if (visiveis.isEmpty()) break;
                int salto = Math.max(grade.getNumColumns(), grade.getLastVisiblePosition() - grade.getFirstVisiblePosition() + 1);
                int alvo = k == android.view.KeyEvent.KEYCODE_BUTTON_L1 ? pos - salto : pos + salto;
                alvo = Math.max(0, Math.min(visiveis.size() - 1, alvo));
                grade.requestFocus();
                grade.setSelection(alvo);
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- menus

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
        op.add("Configurações do jogo");
        op.add("Escolher capa");
        op.add("Apagar save");
        if (j.avulso) op.add("Remover da biblioteca");
        Ui.dialogo(this).setTitle(j.titulo).setItems(op.toArray(new String[0]), (d, w) -> {
            String e = op.get(w);
            if (e.equals("Jogar")) jogar(j);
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
            } else if (e.equals("Apagar save")) apagarSave(j);
            else if (e.equals("Remover da biblioteca")) {
                List<String> l = Prefs.jogosAvulsos(this);
                l.remove(j.arquivo.getPath());
                Prefs.setJogosAvulsos(this, l);
                carregar();
            }
        }).show();
    }

    private void apagarSave(Biblioteca.Jogo j) {
        final File f = Prefs.arquivoSave(this, j.arquivo.getPath(), j.nome, j.chave);
        Ui.dialogo(this).setTitle("Apagar save?")
                .setMessage("Apaga o arquivo de save e os dados do jogo guardados no app. Não dá para desfazer.\n\n" + f.getPath())
                .setPositiveButton("Apagar", (d, w) -> {
                    f.delete();
                    Prefs.sp(this).edit().putBoolean("limpar:" + j.chave, true).apply();
                    Toast.makeText(this, "Save apagado.", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancelar", null).show();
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
