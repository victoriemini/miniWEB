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
 * Escolher a capa de um jogo: a foto da tela (tirada pelo player) ou uma das imagens de dentro do .web.
 * A escolhida é gravada em <dados>/capas/<chave do jogo>.png.
 */
public class CapaActivity extends Base {
    private static final String FOTO = "\u0000foto";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService fila = Executors.newFixedThreadPool(2);
    private final List<String> itens = new ArrayList<>();
    private File arquivo;
    private String nome, chave;
    private BaseAdapter adaptador;
    private TextView estado;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        nome = getIntent().getStringExtra("nome");
        chave = getIntent().getStringExtra("chave");
        arquivo = new File(getIntent().getStringExtra("path"));
        int p = Ui.dp(this, 16);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(Ui.FUNDO);
        col.setPadding(p, p, p, 0);
        col.addView(Ui.titulo(this, "Escolher capa"));
        col.addView(Ui.texto(this, nome, 14, Ui.TEXTO2));

        LinearLayout barra = new LinearLayout(this);
        barra.setPadding(0, p / 2, 0, p / 2);
        Button remover = Ui.botao(this, "Usar a automática", false);
        Button novaFoto = Ui.botao(this, "Nova foto da tela", false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = p / 2;
        barra.addView(remover);
        barra.addView(novaFoto, lp);
        col.addView(barra);
        estado = Ui.texto(this, "Procurando imagens…", 13, Ui.TEXTO2);
        col.addView(estado);

        GridView grade = new GridView(this);
        grade.setNumColumns(GridView.AUTO_FIT);
        grade.setColumnWidth(Ui.dp(this, 120));
        grade.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grade.setHorizontalSpacing(Ui.dp(this, 8));
        grade.setVerticalSpacing(Ui.dp(this, 8));
        grade.setPadding(0, p / 2, 0, p);
        grade.setClipToPadding(false);
        grade.setSelector(android.R.color.transparent);
        grade.setDrawSelectorOnTop(false);
        adaptador = new Adaptador();
        grade.setAdapter(adaptador);
        grade.setOnItemClickListener((pai, v, pos, id) -> escolher(itens.get(pos)));
        col.addView(grade, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(col);

        remover.setOnClickListener(v -> {
            Biblioteca.capaEscolhida(this, chave).delete();
            Biblioteca.esquecerCapa(this, arquivo);
            Toast.makeText(this, "Voltou para a capa automática.", Toast.LENGTH_SHORT).show();
            finish();
        });
        novaFoto.setOnClickListener(v -> {
            Biblioteca.fotoDaTela(this, chave).delete();
            Biblioteca.esquecerCapa(this, arquivo);
            Toast.makeText(this, "Uma foto nova será tirada uns segundos depois de abrir o jogo.", Toast.LENGTH_LONG).show();
            finish();
        });

        new Thread(() -> {
            final List<String> l = new ArrayList<>();
            if (Biblioteca.fotoDaTela(this, chave).isFile()) l.add(FOTO);
            l.addAll(Biblioteca.imagensDoZip(arquivo, 48, 120));
            ui.post(() -> {
                itens.clear();
                itens.addAll(l);
                adaptador.notifyDataSetChanged();
                estado.setText(l.isEmpty() ? "Nenhuma imagem encontrada no jogo. Jogue uma vez para o app tirar uma foto da tela."
                        : "Toque numa imagem. A foto da tela (se houver) vem primeiro; depois as imagens do jogo, da maior para a menor.");
            });
        }).start();
    }

    @Override
    protected void onDestroy() {
        fila.shutdownNow();
        super.onDestroy();
    }

    private byte[] bytes(String item) {
        if (FOTO.equals(item)) {
            try {
                return Biblioteca.ler(new java.io.FileInputStream(Biblioteca.fotoDaTela(this, chave)));
            } catch (Exception e) {
                return null;
            }
        }
        return Biblioteca.lerDoZip(arquivo, item);
    }

    private void escolher(final String item) {
        new Thread(() -> {
            String erro = null;
            try {
                Bitmap b = Biblioteca.miniatura(bytes(item), 1024);
                if (b == null) throw new Exception("imagem inválida");
                Biblioteca.gravarPng(b, Biblioteca.capaEscolhida(this, chave), 512);
                Biblioteca.esquecerCapa(this, arquivo);
            } catch (Exception e) {
                erro = e.toString();
            }
            final String er = erro;
            ui.post(() -> {
                Toast.makeText(this, er == null ? "Capa trocada." : "Erro: " + er, Toast.LENGTH_SHORT).show();
                if (er == null) finish();
            });
        }).start();
    }

    private class Adaptador extends BaseAdapter {
        @Override public int getCount() { return itens.size(); }
        @Override public Object getItem(int i) { return itens.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View v, ViewGroup pai) {
            Celula c = v instanceof Celula ? (Celula) v : new Celula();
            c.mostrar(itens.get(pos));
            return c;
        }
    }

    private class Celula extends LinearLayout {
        final ImageView img;
        final TextView rotulo;
        String atual;

        Celula() {
            super(CapaActivity.this);
            setOrientation(VERTICAL);
            int p = Ui.dp(getContext(), 6);
            setPadding(p, p, p, p);
            setBackground(Ui.fundoFocavel(getContext(), Ui.SUPERFICIE, 12));
            FrameLayout q = new FrameLayout(getContext()) {
                @Override
                protected void onMeasure(int w, int h) { super.onMeasure(w, w); }
            };
            img = new ImageView(getContext());
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            img.setBackgroundColor(Ui.SUPERFICIE2);
            q.addView(img, new FrameLayout.LayoutParams(-1, -1));
            addView(q, new LayoutParams(-1, -2));
            rotulo = Ui.texto(getContext(), "", 11, Ui.TEXTO2);
            rotulo.setSingleLine(true);
            rotulo.setEllipsize(android.text.TextUtils.TruncateAt.START);
            rotulo.setGravity(Gravity.CENTER);
            addView(rotulo);
        }

        void mostrar(final String item) {
            atual = item;
            img.setImageDrawable(null);
            rotulo.setText(FOTO.equals(item) ? "Foto da tela" : item);
            fila.execute(() -> {
                final Bitmap b = Biblioteca.miniatura(bytes(item), 240);
                ui.post(() -> { if (item.equals(atual)) img.setImageBitmap(b); });
            });
        }
    }
}
