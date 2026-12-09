package br.minilab.miniweb;

import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.List;

/** Assistente da primeira abertura: acesso aos arquivos, pasta de dados, pastas de jogos e saves. */
public class AssistenteActivity extends Base {
    private static final int PASSOS = 6;
    private int passo = 0;
    private LinearLayout corpo;
    private Button voltar, proximo;
    private TextView indicador;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        raiz.setBackgroundColor(Ui.FUNDO);
        int p = Ui.dp(this, 24);
        raiz.setPadding(p, p, p, p);

        indicador = Ui.texto(this, "", 13, Ui.TEXTO2);
        raiz.addView(indicador);

        ScrollView rolagem = new ScrollView(this);
        rolagem.setFocusable(false);
        corpo = new LinearLayout(this);
        corpo.setOrientation(LinearLayout.VERTICAL);
        corpo.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        rolagem.addView(corpo);
        raiz.addView(rolagem, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout barra = new LinearLayout(this);
        barra.setGravity(Gravity.END);
        voltar = Ui.botao(this, "Voltar", false);
        proximo = Ui.botao(this, "Próximo", true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = Ui.dp(this, 12);
        barra.addView(voltar);
        barra.addView(proximo, lp);
        raiz.addView(barra);
        setContentView(raiz);

        voltar.setOnClickListener(v -> { if (passo > 0) { passo--; mostrar(); } });
        proximo.setOnClickListener(v -> {
            if (passo < PASSOS - 1) { passo++; mostrar(); }
            else concluir();
        });
        if (b != null) passo = b.getInt("passo", 0);
        mostrar();
    }

    @Override
    protected void onSaveInstanceState(Bundle o) {
        super.onSaveInstanceState(o);
        o.putInt("passo", passo);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (corpo != null) mostrar();   // atualiza o estado da permissão ao voltar das configurações
    }

    private void concluir() {
        Prefs.setAssistenteFeito(this, true);
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
        finish();
    }

    private void mostrar() {
        corpo.removeAllViews();
        principal = null;
        indicador.setText("Passo " + (passo + 1) + " de " + PASSOS);
        voltar.setVisibility(passo == 0 ? View.INVISIBLE : View.VISIBLE);
        proximo.setText(passo == PASSOS - 1 ? "Começar" : "Próximo");
        switch (passo) {
            case 0: boasVindas(); break;
            case 1: permissao(); break;
            case 2: pastaDados(); break;
            case 3: pastasJogos(); break;
            case 4: saves(); break;
            default: pronto(); break;
        }
        proximo.requestFocus();
    }

    private View principal;

    @Override View focoPadrao() { return principal != null ? principal : proximo; }

    private void add(View v) { corpo.addView(v); }

    private TextView paragrafo(String s) {
        TextView t = Ui.texto(this, s, 16, Ui.TEXTO2);
        t.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private void boasVindas() {
        add(Ui.titulo(this, "Bem-vindo ao miniWEB"));
        add(paragrafo("Player de jogos web (HTML5) offline. Cada jogo é um arquivo .web — um .zip com o index.html do jogo."));
        add(paragrafo("Vamos configurar em poucos passos: acesso aos arquivos, pasta de dados, pastas de jogos e onde guardar os saves. Dá para mudar tudo depois em Configurações."));
    }

    private void permissao() {
        add(Ui.titulo(this, "Acesso aos arquivos"));
        add(paragrafo("Para listar os jogos das suas pastas, guardar saves onde você quiser e abrir jogos pelo Cocoon/ES-DE, o miniWEB precisa de \"acesso a todos os arquivos\"."));
        add(paragrafo("Os jogos continuam isolados: eles não leem seus arquivos nem acessam a internet."));
        boolean ok = Prefs.podeLerArquivos();
        TextView st = Ui.texto(this, ok ? "✓ Acesso permitido" : "✗ Acesso ainda não permitido", 16,
                ok ? Ui.DESTAQUE : Ui.TEXTO);
        st.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        add(st);
        if (!ok) {
            Button b = Ui.botao(this, "Permitir acesso", true);
            b.setOnClickListener(v -> pedirAcessoArquivos());
            add(b);
        } else if (Backup.existe()) {
            // reinstalação (ex.: troca da chave de assinatura): volta tudo como estava e pula o resto
            add(paragrafo("Achei um backup do miniWEB em " + Backup.pasta().getPath()
                    + ". Restaurar traz de volta as pastas de jogos, perfis, ajustes por jogo, capas escolhidas e saves da pasta de dados."));
            Button r = Ui.botao(this, "Restaurar backup e terminar", true);
            r.setOnClickListener(v -> new Thread(() -> {
                String erro = null;
                try {
                    Backup.importar(this);
                } catch (Exception e) {
                    erro = e.getMessage();
                }
                final String er = erro;
                runOnUiThread(() -> {
                    if (er == null) concluir();
                    else Ui.dialogo(this).setTitle("Backup").setMessage("Não consegui restaurar: " + er)
                            .setPositiveButton("OK", null).show();
                });
            }).start());
            add(r);
            principal = r;
            r.post(r::requestFocus);
        }
    }

    private void pastaDados() {
        add(Ui.titulo(this, "Pasta de dados"));
        add(paragrafo("Onde o miniWEB guarda saves, perfis de controle e configurações por jogo."));
        final String atual = Prefs.pastaDadosEscolhida(this);
        RadioGroup g = new RadioGroup(this);
        RadioButton padrao = radio("Padrão (Android/data — apagada se desinstalar)");
        RadioButton pers = radio("Personalizada (recomendado)" + (atual.isEmpty() ? "" : "\n" + atual));
        g.addView(padrao);
        g.addView(pers);
        (atual.isEmpty() ? padrao : pers).setChecked(true);
        add(g);
        padrao.setOnClickListener(v -> { Prefs.setPastaDados(this, ""); mostrar(); });
        pers.setOnClickListener(v -> escolherPasta(c -> { Prefs.setPastaDados(this, c); mostrar(); }));
        if (atual.isEmpty() && Prefs.podeLerArquivos()) {
            File sugestao = new File(Environment.getExternalStorageDirectory(), "Games/emulators/miniWEB");
            if (sugestao.getParentFile() != null && sugestao.getParentFile().isDirectory()) {
                Button b = Ui.botao(this, "Usar " + sugestao.getPath(), false);
                b.setOnClickListener(v -> { sugestao.mkdirs(); Prefs.setPastaDados(this, sugestao.getPath()); mostrar(); });
                add(espaco());
                add(b);
            }
        }
    }

    private void pastasJogos() {
        add(Ui.titulo(this, "Pastas de jogos"));
        add(paragrafo("Escolha as pastas onde ficam seus arquivos .web."));
        final CheckBox sub = new CheckBox(this);
        sub.setText("Procurar também nas subpastas");
        sub.setTextColor(Ui.TEXTO);
        sub.setChecked(Prefs.sp(this).getBoolean("assistSub", true));
        sub.setOnCheckedChangeListener((v, c) -> Prefs.sp(this).edit().putBoolean("assistSub", c).apply());
        List<Prefs.Pasta> ps = Prefs.pastas(this);
        for (Prefs.Pasta p : ps) {
            add(Ui.linha(this, p.caminho, p.subpastas ? "Com subpastas" : "Só esta pasta", null, null));
        }
        if (ps.isEmpty()) add(paragrafo("Nenhuma pasta ainda."));
        add(sub);
        Button addB = Ui.botao(this, "+ Adicionar pasta de jogos", true);
        addB.setOnClickListener(v -> escolherPasta(c -> { Prefs.adicionarPasta(this, c, sub.isChecked()); mostrar(); }));
        add(addB);
        if (Prefs.podeLerArquivos()) {
            File sugestao = new File(Environment.getExternalStorageDirectory(), "Games/roms/web");
            boolean ja = false;
            for (Prefs.Pasta p : ps) if (p.caminho.equals(sugestao.getPath())) ja = true;
            if (sugestao.isDirectory() && !ja) {
                Button b = Ui.botao(this, "Usar " + sugestao.getPath(), false);
                b.setOnClickListener(v -> { Prefs.adicionarPasta(this, sugestao.getPath(), sub.isChecked()); mostrar(); });
                add(espaco());
                add(b);
            }
        }
    }

    private void saves() {
        add(Ui.titulo(this, "Saves"));
        add(paragrafo("O miniWEB copia o save de cada jogo para um arquivo .sav.json ao sair e o restaura ao abrir. Assim o save vai para o Syncthing e sobrevive se o app for reinstalado. (Savestate não existe em jogo web.)"));
        String m = Prefs.modoSave(this);
        RadioGroup g = new RadioGroup(this);
        RadioButton a = radio("Na pasta de dados (saves/)");
        RadioButton b = radio("Ao lado do jogo");
        String pp = Prefs.pastaSavePersonalizada(this);
        RadioButton c = radio("Personalizada" + (pp.isEmpty() ? "" : "\n" + pp));
        g.addView(a);
        g.addView(b);
        g.addView(c);
        (Prefs.SAVE_AO_LADO.equals(m) ? b : Prefs.SAVE_PERSONALIZADA.equals(m) ? c : a).setChecked(true);
        add(g);
        a.setOnClickListener(v -> { Prefs.setModoSave(this, Prefs.SAVE_DADOS); mostrar(); });
        b.setOnClickListener(v -> { Prefs.setModoSave(this, Prefs.SAVE_AO_LADO); mostrar(); });
        c.setOnClickListener(v -> escolherPasta(cam -> {
            Prefs.setPastaSavePersonalizada(this, cam);
            Prefs.setModoSave(this, Prefs.SAVE_PERSONALIZADA);
            mostrar();
        }));
    }

    private void pronto() {
        add(Ui.titulo(this, "Tudo pronto!"));
        add(paragrafo("Dados: " + Prefs.pastaDados(this).getPath()));
        add(paragrafo("Pastas de jogos: " + Prefs.pastas(this).size()));
        add(paragrafo("Saves: " + Prefs.descricaoSave(this)));
        add(paragrafo("Na biblioteca: + adiciona pasta ou jogo, segure um jogo para as configurações dele. No jogo: Voltar duas vezes, ou Select+Start por 1 segundo, para sair."));
    }

    private RadioButton radio(String s) {
        RadioButton r = new RadioButton(this);
        r.setText(s);
        r.setTextColor(Ui.TEXTO);
        r.setTextSize(16);
        r.setPadding(Ui.dp(this, 8), Ui.dp(this, 10), 0, Ui.dp(this, 10));
        return r;
    }

    private View espaco() {
        View v = new View(this);
        v.setLayoutParams(new ViewGroup.LayoutParams(1, Ui.dp(this, 8)));
        return v;
    }
}
